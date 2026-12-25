// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import (
	"context"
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
			if resp := e.answerDNS(q, src, dst); resp != nil {
				c.Write(resp)
			}
		}()
	}
}

func (e *Engine) answerDNS(q []byte, src, dst netip.AddrPort) []byte {
	e.stats.dnsQueries.Add(1)
	var p dnsmessage.Parser
	h, err := p.Start(q)
	if err != nil {
		return nil
	}
	qs, err := p.AllQuestions()
	if err == nil && len(qs) > 0 {
		name := qs[0].Name.String()
		if e.blocked(name) {
			e.stats.blockedDNS.Add(1)
			e.events.addOnce("dns:"+name, "blocked DNS %s", strings.TrimSuffix(name, "."))
			return dnsReply(h, qs, dnsmessage.RCodeNameError)
		}
	}
	resp, err := e.upstreamDNS(q, src, dst)
	if err != nil {
		if len(qs) > 0 {
			return dnsReply(h, qs, dnsmessage.RCodeServerFailure)
		}
		return nil
	}
	e.dns.record(resp)
	return resp
}

// upstreamDNS asks Tailscale's resolver for queries to 100.100.100.100, and
// the original resolver otherwise.
func (e *Engine) upstreamDNS(q []byte, src, dst netip.AddrPort) ([]byte, error) {
	ctx, cancel := context.WithTimeout(e.ctx, dnsUpstreamTimeout)
	defer cancel()
	if (dst.Addr() == quad100 || dst.Addr() == quad100v6) && e.cfg.DNS != nil {
		return e.cfg.DNS.Query(ctx, q, "udp", src)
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
