// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import (
	"bytes"
	"context"
	"crypto/tls"
	"errors"
	"io"
	"net"
	"net/netip"
	"sync"
	"time"

	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/waiter"
)

const (
	dialTimeout  = 10 * time.Second
	helloTimeout = 3 * time.Second
)

func addrPort(a tcpip.Address, port uint16) netip.AddrPort {
	ip, _ := netip.AddrFromSlice(a.AsSlice())
	return netip.AddrPortFrom(ip.Unmap(), port)
}

// handleTCP runs for each new TCP connection from the phone (in its own
// goroutine, started by gVisor's forwarder).
func (e *Engine) handleTCP(r *tcp.ForwarderRequest) {
	id := r.ID()
	src := addrPort(id.RemoteAddress, id.RemotePort) // the app
	dst := addrPort(id.LocalAddress, id.LocalPort)   // the site

	if dst.Port() == 853 {
		// DNS over TLS would hide lookups from the filter; refusing it makes
		// Android fall back to plain DNS.
		e.noteEncDNS("tcp", src, dst, "DNS over TLS")
		r.Complete(true)
		return
	}
	if dst.Port() == 443 && isResolverIP(dst.Addr()) {
		// DNS over HTTPS to a public resolver's address, maybe set by IP so
		// no site name will show.
		e.noteEncDNS("tcp", src, dst, "DNS over HTTPS")
		r.Complete(true)
		return
	}
	if dst.Port() == 53 {
		// Plain DNS over TCP: answer it through the DNS filter.
		if _, client := e.acceptTCP(r); client != nil {
			e.serveDNSTCP(client, src, dst)
		}
		return
	}

	f := &flow{proto: "tcp", src: src, dst: dst, start: time.Now()}
	f.name = e.dns.latest(dst.Addr())
	f.app = e.appFor(6, src, dst) // the app's socket is waiting for us, so this works
	tlsPort := dst.Port() == 443

	if !tlsPort {
		// No site name will be visible: decide by the DNS answer for this IP.
		if e.refused(f.name, f.app) {
			e.noteBlocked(f, "tcp/dns")
			r.Complete(true)
			return
		}
		ctx, cancel := context.WithTimeout(e.ctx, dialTimeout)
		up, err := e.dial(ctx, "tcp", dst)
		cancel()
		if err != nil {
			r.Complete(true)
			e.stats.dialErrors.Add(1)
			return
		}
		ep, client := e.acceptTCP(r)
		if client == nil {
			up.Close()
			return
		}
		e.runTCP(f, ep, client, up, nil)
		return
	}

	// TLS: connect to the site first, so an unreachable address (say, IPv6
	// on a network without it) fails the app's connect and the app tries
	// another address. Then accept, read the hello with the site name, and
	// decide. The site sees no data from blocked connections.
	ctx, cancel := context.WithTimeout(e.ctx, dialTimeout)
	up, err := e.dial(ctx, "tcp", dst)
	cancel()
	if err != nil {
		r.Complete(true)
		e.stats.dialErrors.Add(1)
		return
	}
	ep, client := e.acceptTCP(r)
	if client == nil {
		up.Close()
		return
	}
	client.SetReadDeadline(time.Now().Add(helloTimeout))
	sni, hello := readClientHello(client)
	client.SetReadDeadline(time.Time{})
	if sni != "" {
		f.name = sni
		f.how = "sni"
	}
	if isEncryptedDNS(sni) || (sni == "" && e.ipEncDNS(dst.Addr())) {
		e.noteEncDNS("tcp", src, dst, "DNS over HTTPS "+sni)
		ep.Abort()
		up.Close()
		return
	}
	if isECHPublicName(sni) {
		e.stats.blockedECH.Add(1)
		e.events.addOnce("ech-hidden", "refused a hidden site name (ECH via %s) %s app=%s", sni, dst, e.appFor(6, src, dst))
		ep.Abort()
		up.Close()
		return
	}
	if e.refused(f.name, f.app) || (sni == "" && !e.session.Load() && e.ipBlocked(dst.Addr(), f.app)) {
		e.noteBlocked(f, "tcp/"+orDNS(f.how)) // before the reset, while the app's socket exists
		ep.Abort()
		up.Close()
		return
	}
	e.runTCP(f, ep, client, up, hello)
}

func orDNS(how string) string {
	if how == "" {
		return "dns"
	}
	return how
}

// noteEncDNS counts a refused encrypted DNS connection.
func (e *Engine) noteEncDNS(proto string, src, dst netip.AddrPort, what string) {
	e.stats.blockedEncConn.Add(1)
	p := 6
	if proto == "udp" {
		p = 17
	}
	app := e.appFor(p, src, dst)
	e.events.addOnce("encconn:"+dst.String()+app, "blocked %s %s/%s app=%s", what, proto, dst, app)
}

func (e *Engine) noteBlocked(f *flow, how string) {
	e.stats.blocked.Add(1)
	e.events.addOnce("tcp:"+f.name+f.app, "blocked %s %s (%s) app=%s", f.name, f.dst, how, f.app)
}

// acceptTCP completes the handshake with the app.
func (e *Engine) acceptTCP(r *tcp.ForwarderRequest) (tcpip.Endpoint, *gonet.TCPConn) {
	var wq waiter.Queue
	ep, err := r.CreateEndpoint(&wq)
	if err != nil {
		r.Complete(true)
		return nil, nil
	}
	r.Complete(false)
	ep.SocketOptions().SetKeepAlive(true)
	return ep, gonet.NewTCPConn(&wq, ep)
}

// runTCP relays an allowed connection until either side closes, or until the
// session ends and the flow is cut.
func (e *Engine) runTCP(f *flow, ep tcpip.Endpoint, client *gonet.TCPConn, up net.Conn, hello []byte) {
	f.kill = func() {
		ep.Abort() // RST to the app
		up.Close()
	}
	e.flows.add(f)
	e.stats.flowsTotal.Add(1)
	defer func() {
		e.flows.remove(f)
		client.Close()
		up.Close()
	}()
	if len(hello) > 0 {
		if _, err := up.Write(hello); err != nil {
			return
		}
		f.up.Add(int64(len(hello)))
		e.stats.bytesUp.Add(int64(len(hello)))
	}
	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		n, _ := io.Copy(countWriter{up, &f.up, &e.stats.bytesUp}, client)
		_ = n
		closeWrite(up)
	}()
	go func() {
		defer wg.Done()
		io.Copy(countWriter{client, &f.down, &e.stats.bytesDown}, up)
		client.CloseWrite()
	}()
	wg.Wait()
}

func closeWrite(c net.Conn) {
	if cw, ok := c.(interface{ CloseWrite() error }); ok {
		cw.CloseWrite()
		return
	}
	c.Close()
}

// readClientHello reads the TLS ClientHello from c and returns the site name
// and the raw bytes read, which must be replayed to the server.
func readClientHello(c net.Conn) (sni string, raw []byte) {
	var buf bytes.Buffer
	rec := &recordingConn{r: io.TeeReader(c, &buf)}
	errDone := errors.New("done")
	srv := tls.Server(rec, &tls.Config{
		GetConfigForClient: func(h *tls.ClientHelloInfo) (*tls.Config, error) {
			sni = h.ServerName
			return nil, errDone
		},
	})
	srv.Handshake()
	return sni, buf.Bytes()
}

// recordingConn is a read-only net.Conn for parsing the ClientHello.
type recordingConn struct {
	r io.Reader
}

func (c *recordingConn) Read(p []byte) (int, error)         { return c.r.Read(p) }
func (c *recordingConn) Write(p []byte) (int, error)        { return 0, io.ErrClosedPipe }
func (c *recordingConn) Close() error                       { return nil }
func (c *recordingConn) LocalAddr() net.Addr                { return nil }
func (c *recordingConn) RemoteAddr() net.Addr               { return nil }
func (c *recordingConn) SetDeadline(t time.Time) error      { return nil }
func (c *recordingConn) SetReadDeadline(t time.Time) error  { return nil }
func (c *recordingConn) SetWriteDeadline(t time.Time) error { return nil }
