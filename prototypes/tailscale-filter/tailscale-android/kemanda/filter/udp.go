// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import (
	"context"
	"io"
	"net/netip"
	"sync"
	"sync/atomic"
	"time"

	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
	"gvisor.dev/gvisor/pkg/waiter"
)

const udpIdle = 2 * time.Minute

// handleUDP runs for each packet that doesn't belong to a known UDP flow.
// Returning false makes the stack answer "port unreachable", which tells
// browsers to give up on QUIC quickly and use TCP.
func (e *Engine) handleUDP(r *udp.ForwarderRequest) bool {
	id := r.ID()
	src := addrPort(id.RemoteAddress, id.RemotePort)
	dst := addrPort(id.LocalAddress, id.LocalPort)
	app := ""
	if dst.Port() != 53 {
		app = e.appFor(17, src, dst)
	}

	switch dst.Port() {
	case 853: // DNS over QUIC would hide lookups.
		e.noteEncDNS("udp", src, dst, "DNS over QUIC")
		return false
	case 443: // QUIC: no site name visible, so decide by IP.
		if isResolverIP(dst.Addr()) || e.ipEncDNS(dst.Addr()) {
			// DNS over HTTP/3 (Android's Private DNS uses it for Google and
			// Cloudflare).
			e.noteEncDNS("udp", src, dst, "DNS over HTTP/3")
			return false
		}
		if !e.session.Load() && e.ipBlocked(dst.Addr(), app) {
			e.stats.blockedQUIC.Add(1)
			return false
		}
		if !e.dns.known(dst.Addr()) {
			// Our DNS never gave out this address, so the app looked it up
			// some other way (encrypted DNS we don't know, a cached or
			// hardcoded address). QUIC would hide the site name; refusing it
			// sends the app to TCP, where the name is checked.
			e.stats.blockedQUICUnknown.Add(1)
			e.events.addOnce("quic-unknown", "refused QUIC to addresses our DNS didn't give out (e.g. %s)", dst.Addr())
			return false
		}
	}

	if !e.session.Load() && distractionApp(app) {
		// A distraction's own app: refused whatever the server.
		e.stats.blockedQUIC.Add(1)
		return false
	}

	var wq waiter.Queue
	ep, err := r.CreateEndpoint(&wq)
	if err != nil {
		return true
	}
	c := gonet.NewUDPConn(&wq, ep)
	if dst.Port() == 53 {
		go e.serveDNS(c, src, dst)
	} else {
		go e.relayUDP(c, src, dst, app)
	}
	return true
}

// relayUDP forwards one UDP association between the app and the internet.
func (e *Engine) relayUDP(c *gonet.UDPConn, src, dst netip.AddrPort, app string) {
	ctx, cancel := context.WithTimeout(e.ctx, dialTimeout)
	up, err := e.dial(ctx, "udp", dst)
	cancel()
	if err != nil {
		c.Close()
		e.stats.dialErrors.Add(1)
		return
	}
	f := &flow{proto: "udp", src: src, dst: dst, start: time.Now(), name: e.dns.latest(dst.Addr())}
	f.app = app
	var once sync.Once
	closeAll := func() { once.Do(func() { c.Close(); up.Close() }) }
	f.kill = closeAll
	e.flows.add(f)
	e.stats.flowsTotal.Add(1)
	defer e.flows.remove(f)

	timer := time.AfterFunc(udpIdle, closeAll)
	defer timer.Stop()
	extend := func() { timer.Reset(udpIdle) }
	done := make(chan struct{}, 2)
	go copyPackets(up, c, &f.up, &e.stats.bytesUp, extend, done)
	go copyPackets(c, up, &f.down, &e.stats.bytesDown, extend, done)
	<-done
	closeAll()
}

var udpBufPool = sync.Pool{New: func() any { b := make([]byte, 65535); return &b }}

func copyPackets(dst io.Writer, src io.Reader, flowCount, total *atomic.Int64, extend func(), done chan<- struct{}) {
	defer func() { done <- struct{}{} }()
	bp := udpBufPool.Get().(*[]byte)
	defer udpBufPool.Put(bp)
	buf := *bp
	for {
		n, err := src.Read(buf)
		if err != nil {
			return
		}
		if _, err := dst.Write(buf[:n]); err != nil {
			return
		}
		flowCount.Add(int64(n))
		total.Add(int64(n))
		extend()
	}
}
