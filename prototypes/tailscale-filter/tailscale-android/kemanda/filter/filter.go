// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

// Package filter is Kemanda's prototype site filter. It sits between the
// Android VPN descriptor and Tailscale: tailnet packets go to Tailscale
// unchanged, and everything else is handled by a separate gVisor stack that
// checks the site, then forwards allowed connections to the internet (or
// through Tailscale when an exit node is on).
//
// The rule is hardcoded for the prototype: YouTube is blocked unless a
// session is active.
package filter

import (
	"context"
	"net"
	"net/netip"
	"strings"
	"sync/atomic"
	"time"

	"github.com/tailscale/wireguard-go/tun"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"tailscale.com/net/dns"
	"tailscale.com/net/netmon"
	"tailscale.com/net/netns"
	"tailscale.com/net/tsaddr"
	"tailscale.com/types/logger"
	"tailscale.com/wgengine/netstack"
)

// AppLookup returns the package name of the app that owns a connection, or ""
// if unknown. proto is 6 (TCP) or 17 (UDP).
type AppLookup func(proto int, src, dst netip.AddrPort) string

// Config holds what the filter needs from the rest of the app.
type Config struct {
	Logf      logger.Logf
	NetMon    *netmon.Monitor
	DNS       *dns.Manager   // Tailscale's resolver, answers 100.100.100.100
	Netstack  *netstack.Impl // Tailscale's network stack, for exit nodes
	AppLookup AppLookup
}

// blockedDomains is the prototype's hardcoded distraction: YouTube.
var blockedDomains = []string{
	"youtube.com",
	"youtu.be",
	"youtube-nocookie.com",
	"youtubekids.com",
	"googlevideo.com",
	"ytimg.com",
	"youtubei.googleapis.com",
	"youtube.googleapis.com",
	"yt3.ggpht.com",
}

var (
	quad100   = tsaddr.TailscaleServiceIP()
	quad100v6 = tsaddr.TailscaleServiceIPv6()
	cgnat     = tsaddr.CGNATRange()
	tsULA     = tsaddr.TailscaleULARange()
)

// routeState is derived from Tailscale's router config.
type routeState struct {
	tailnet []netip.Prefix // private subnet routes: packets go to Tailscale as-is
	viaTS   []netip.Prefix // exit node and public routes: we dial through Tailscale
	local   []netip.Prefix // LAN routes excluded from the exit node
}

// Engine is the filter.
type Engine struct {
	cfg    Config
	logf   logger.Logf
	dialer netns.Dialer
	ctx    context.Context
	cancel context.CancelFunc

	stack  *stack.Stack
	linkEP *channel.Endpoint

	out     atomic.Pointer[splitTUN] // current Android VPN descriptor
	routes  atomic.Pointer[routeState]
	session atomic.Bool

	dns    *dnsCache
	flows  *flowTable
	stats  stats
	events eventLog
	start  time.Time
}

// New creates the filter and starts its network stack.
func New(cfg Config) (*Engine, error) {
	e := &Engine{
		cfg:    cfg,
		logf:   logger.WithPrefix(cfg.Logf, "kemanda: "),
		dialer: netns.NewDialer(cfg.Logf, cfg.NetMon),
		dns:    newDNSCache(),
		flows:  newFlowTable(),
		start:  time.Now(),
	}
	e.ctx, e.cancel = context.WithCancel(context.Background())
	e.routes.Store(&routeState{})
	if err := e.startStack(); err != nil {
		return nil, err
	}
	return e, nil
}

// Wrap puts the filter in front of a freshly established Android VPN
// descriptor. The returned device is what Tailscale reads from and writes to.
func (e *Engine) Wrap(dev tun.Device) tun.Device {
	t := &splitTUN{e: e, dev: dev}
	e.out.Store(t)
	return t
}

// SetRoutes updates the filter from Tailscale's router config.
func (e *Engine) SetRoutes(routes, localRoutes []netip.Prefix) {
	rs := &routeState{local: append([]netip.Prefix(nil), localRoutes...)}
	for _, r := range routes {
		a := r.Addr()
		switch {
		case cgnat.Overlaps(r) && r.Bits() >= cgnat.Bits(), tsULA.Overlaps(r) && r.Bits() >= tsULA.Bits():
			// Tailscale's own ranges; matched directly.
		case r.Bits() > 0 && (a.IsPrivate() || a.IsLinkLocalUnicast()) && privateBits(r):
			rs.tailnet = append(rs.tailnet, r)
		default:
			// Exit node (0.0.0.0/0, ::/0) or a public subnet route.
			rs.viaTS = append(rs.viaTS, r)
		}
	}
	e.routes.Store(rs)
	e.logf("routes: tailnet=%v viaTailscale=%v local=%v", rs.tailnet, rs.viaTS, rs.local)
}

// privateBits reports whether the whole prefix sits inside a private range,
// not just its first address.
func privateBits(p netip.Prefix) bool {
	if p.Addr().Is4() {
		return p.Bits() >= 8
	}
	return p.Bits() >= 7
}

// SetSession turns the YouTube session on or off. Turning it off cuts every
// open connection to a blocked site.
func (e *Engine) SetSession(on bool) {
	was := e.session.Swap(on)
	if was == on {
		return
	}
	if on {
		e.events.add("session started")
		return
	}
	n := e.flows.closeMatching(func(f *flow) bool { return isBlockedName(f.name) || e.ipBlocked(f.dst.Addr()) })
	e.stats.killed.Add(int64(n))
	e.events.add("session ended: cut %d connections", n)
}

// Session reports whether a session is active.
func (e *Engine) Session() bool { return e.session.Load() }

// isBlockedName reports whether name belongs to the hardcoded distraction.
func isBlockedName(name string) bool {
	if name == "" {
		return false
	}
	name = strings.TrimSuffix(strings.ToLower(name), ".")
	for _, d := range blockedDomains {
		if name == d || strings.HasSuffix(name, "."+d) {
			return true
		}
	}
	return false
}

// blocked reports whether a connection to name should be refused right now.
func (e *Engine) blocked(name string) bool {
	return !e.session.Load() && isBlockedName(name)
}

// ipBlocked reports whether any recent DNS answer tied ip to a blocked name.
// It's used where no site name is visible (QUIC, plain TCP), so it errs on the
// side of blocking: for QUIC that only forces a fallback to TCP, where the
// TLS site name decides.
func (e *Engine) ipBlocked(ip netip.Addr) bool {
	for _, n := range e.dns.names(ip) {
		if isBlockedName(n) {
			return true
		}
	}
	return false
}

// ipEncDNS reports whether a recent DNS answer tied ip to an encrypted DNS
// service (for example, a name resolved before the block list changed).
func (e *Engine) ipEncDNS(ip netip.Addr) bool {
	for _, n := range e.dns.names(ip) {
		if isEncryptedDNS(n) {
			return true
		}
	}
	return false
}

// viaTailscale reports whether traffic to ip must be dialed through Tailscale
// (exit node or public subnet route).
func (e *Engine) viaTailscale(ip netip.Addr) bool {
	rs := e.routes.Load()
	for _, p := range rs.local {
		if p.Contains(ip) {
			return false
		}
	}
	for _, p := range rs.viaTS {
		if p.Contains(ip) {
			return true
		}
	}
	return false
}

// dial opens the internet side of a connection: through Tailscale when an
// exit node or public route covers dst, otherwise a socket protected from the
// VPN and bound to the physical network.
func (e *Engine) dial(ctx context.Context, network string, dst netip.AddrPort) (net.Conn, error) {
	if e.cfg.Netstack != nil && e.viaTailscale(dst.Addr()) {
		if network == "udp" {
			c, err := e.cfg.Netstack.DialContextUDP(ctx, dst)
			if err != nil {
				return nil, err
			}
			return c, nil
		}
		c, err := e.cfg.Netstack.DialContextTCP(ctx, dst)
		if err != nil {
			return nil, err
		}
		return c, nil
	}
	return e.dialer.DialContext(ctx, network, dst.String())
}

// appFor looks up the app that owns a connection, best effort.
func (e *Engine) appFor(proto int, src, dst netip.AddrPort) string {
	if e.cfg.AppLookup == nil {
		return ""
	}
	return e.cfg.AppLookup(proto, src, dst)
}
