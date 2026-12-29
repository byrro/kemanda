// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import (
	"context"
	"encoding/binary"
	"io"
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"

	"golang.org/x/net/dns/dnsmessage"
	"gvisor.dev/gvisor/pkg/tcpip/adapters/gonet"
)

const (
	dnsUpstreamTimeout = 4 * time.Second
	dnsIdle            = 8 * time.Second
	maxCachedIPs       = 50000
)

// serveDNS answers DNS queries the phone sends over UDP, to any resolver
// (100.100.100.100 when MagicDNS is on, or the network's own).
func (e *Engine) serveDNS(c *gonet.UDPConn, src, dst netip.AddrPort) {
	defer c.Close()
	buf := make([]byte, 65535)
	var wg sync.WaitGroup
	defer wg.Wait()
	for {
		c.SetReadDeadline(time.Now().Add(dnsIdle))
		n, err := c.Read(buf)
		if err != nil {
			return
		}
		q := append([]byte(nil), buf[:n]...)
		wg.Add(1)
		go func() {
			defer wg.Done()
			if resp := e.answerDNS(q, src, dst, "udp"); resp != nil {
				c.Write(resp)
			}
		}()
	}
}

func (e *Engine) answerDNS(q []byte, src, dst netip.AddrPort, network string) []byte {
	e.stats.dnsQueries.Add(1)
	var p dnsmessage.Parser
	h, err := p.Start(q)
	if err != nil {
		return nil
	}
	qs, err := p.AllQuestions()
	if err == nil && len(qs) > 0 {
		name := strings.TrimSuffix(strings.ToLower(qs[0].Name.String()), ".")
		switch {
		case name == firefoxCanary:
			e.stats.canary.Add(1)
			e.events.addOnce("canary", "told Firefox to keep its encrypted DNS off")
			return dnsReply(h, qs, dnsmessage.RCodeNameError)
		case isEncryptedDNS(name):
			e.stats.blockedEncDNS.Add(1)
			e.events.addOnce("encdns:"+name, "blocked encrypted DNS lookup %s", name)
			return dnsReply(h, qs, dnsmessage.RCodeNameError)
		case !e.session.Load() && siteName(name):
			// Look up the app only for site names, to check exemptions.
			// Distraction apps' own lookups are answered; their connections
			// are refused instead.
			app := e.dnsApp(src, dst, network)
			if app != "" && app == e.cfg.SelfApp {
				// Tailscale's resolver forwarding a lookup an app made. That
				// lookup was already checked here, under the app's name.
				e.events.addOnce("self:"+name, "allowed DNS %s forwarded by Kemanda %s %s->%s", name, network, src, dst)
				break
			}
			if siteBlocked(name, app) {
				e.stats.blockedDNS.Add(1)
				e.events.addOnce("dns:"+name+app, "blocked DNS %s app=%s %s %s->%s", name, app, network, src, dst)
				return dnsReply(h, qs, dnsmessage.RCodeNameError)
			}
			e.events.addOnce("exempt:"+name+app, "allowed DNS %s for exempt app=%s %s %s->%s", name, app, network, src, dst)
		}
	}
	resp, err := e.upstreamDNS(q, src, dst, network)
	if err != nil {
		if len(qs) > 0 {
			return dnsReply(h, qs, dnsmessage.RCodeServerFailure)
		}
		return nil
	}
	if out, ok := stripECH(resp); ok {
		e.stats.echStripped.Add(1)
		if len(qs) > 0 {
			e.events.addOnce("ech:"+qs[0].Name.String(), "removed ECH keys for %s", strings.TrimSuffix(qs[0].Name.String(), "."))
		}
		resp = out
	}
	e.dns.record(resp)
	return resp
}

// dnsApp looks up the app that sent a DNS query. Android's resolver hands its
// sockets to the asking app, so this names the app, not the resolver.
func (e *Engine) dnsApp(src, dst netip.AddrPort, network string) string {
	if network == "tcp" {
		return e.appFor(6, src, dst)
	}
	return e.appFor(17, src, dst)
}

// upstreamDNS asks Tailscale's resolver for queries to 100.100.100.100, and
// the original resolver otherwise. network is "udp" or "tcp".
func (e *Engine) upstreamDNS(q []byte, src, dst netip.AddrPort, network string) ([]byte, error) {
	ctx, cancel := context.WithTimeout(e.ctx, dnsUpstreamTimeout)
	defer cancel()
	if (dst.Addr() == quad100 || dst.Addr() == quad100v6) && e.cfg.DNS != nil {
		return e.cfg.DNS.Query(ctx, q, network, src)
	}
	if network == "tcp" {
		return e.upstreamDNSTCP(ctx, q, dst)
	}
	c, err := e.dial(ctx, "udp", dst)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(dnsUpstreamTimeout))
	if _, err := c.Write(q); err != nil {
		return nil, err
	}
	buf := make([]byte, 65535)
	n, err := c.Read(buf)
	if err != nil {
		return nil, err
	}
	return buf[:n], nil
}

// serveDNSTCP answers DNS over TCP port 53 (used for long answers, or by
// apps that prefer it), through the same filter as UDP.
func (e *Engine) serveDNSTCP(c net.Conn, src, dst netip.AddrPort) {
	defer c.Close()
	for {
		c.SetReadDeadline(time.Now().Add(dnsIdle))
		q, err := readDNSTCP(c)
		if err != nil {
			return
		}
		resp := e.answerDNS(q, src, dst, "tcp")
		if resp == nil {
			return
		}
		if err := writeDNSTCP(c, resp); err != nil {
			return
		}
	}
}

func (e *Engine) upstreamDNSTCP(ctx context.Context, q []byte, dst netip.AddrPort) ([]byte, error) {
	c, err := e.dial(ctx, "tcp", dst)
	if err != nil {
		return nil, err
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(dnsUpstreamTimeout))
	if err := writeDNSTCP(c, q); err != nil {
		return nil, err
	}
	return readDNSTCP(c)
}

// DNS over TCP prefixes each message with its length (RFC 1035 4.2.2).
func readDNSTCP(r io.Reader) ([]byte, error) {
	var l [2]byte
	if _, err := io.ReadFull(r, l[:]); err != nil {
		return nil, err
	}
	b := make([]byte, binary.BigEndian.Uint16(l[:]))
	if _, err := io.ReadFull(r, b); err != nil {
		return nil, err
	}
	return b, nil
}

func writeDNSTCP(w io.Writer, m []byte) error {
	b := make([]byte, 2+len(m))
	binary.BigEndian.PutUint16(b, uint16(len(m)))
	copy(b[2:], m)
	_, err := w.Write(b)
	return err
}

func dnsReply(h dnsmessage.Header, qs []dnsmessage.Question, rcode dnsmessage.RCode) []byte {
	h.Response = true
	h.RecursionAvailable = true
	h.Authoritative = false
	h.RCode = rcode
	b := dnsmessage.NewBuilder(nil, h)
	b.EnableCompression()
	b.StartQuestions()
	for _, q := range qs {
		b.Question(q)
	}
	out, err := b.Finish()
	if err != nil {
		return nil
	}
	return out
}

// dnsCache remembers which names recently resolved to each IP, so the filter
// can name connections that carry no site name (QUIC, plain TCP).
type dnsCache struct {
	mu sync.Mutex
	m  map[netip.Addr]*ipNames
}

type ipNames struct {
	names [4]string // most recent first
}

func newDNSCache() *dnsCache { return &dnsCache{m: map[netip.Addr]*ipNames{}} }

func (c *dnsCache) record(resp []byte) {
	var p dnsmessage.Parser
	if _, err := p.Start(resp); err != nil {
		return
	}
	qs, err := p.AllQuestions()
	if err != nil || len(qs) == 0 {
		return
	}
	qname := strings.TrimSuffix(strings.ToLower(qs[0].Name.String()), ".")
	for {
		h, err := p.AnswerHeader()
		if err != nil {
			return
		}
		switch h.Type {
		case dnsmessage.TypeA:
			r, err := p.AResource()
			if err != nil {
				return
			}
			c.add(netip.AddrFrom4(r.A), qname)
		case dnsmessage.TypeAAAA:
			r, err := p.AAAAResource()
			if err != nil {
				return
			}
			c.add(netip.AddrFrom16(r.AAAA), qname)
		default:
			if err := p.SkipAnswer(); err != nil {
				return
			}
		}
	}
}

func (c *dnsCache) add(ip netip.Addr, name string) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if len(c.m) > maxCachedIPs {
		c.m = map[netip.Addr]*ipNames{} // best effort: start over
	}
	e := c.m[ip]
	if e == nil {
		e = &ipNames{}
		c.m[ip] = e
	}
	if e.names[0] == name {
		return
	}
	// Move name to the front, dropping the oldest or a duplicate.
	prev := name
	for i := range e.names {
		prev, e.names[i] = e.names[i], prev
		if prev == name || prev == "" {
			break
		}
	}
}

// known reports whether any recent DNS answer contained ip.
func (c *dnsCache) known(ip netip.Addr) bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.m[ip] != nil
}

func (c *dnsCache) latest(ip netip.Addr) string {
	c.mu.Lock()
	defer c.mu.Unlock()
	if e := c.m[ip]; e != nil {
		return e.names[0]
	}
	return ""
}

func (c *dnsCache) names(ip netip.Addr) []string {
	c.mu.Lock()
	defer c.mu.Unlock()
	e := c.m[ip]
	if e == nil {
		return nil
	}
	var out []string
	for _, n := range e.names {
		if n != "" {
			out = append(out, n)
		}
	}
	return out
}
