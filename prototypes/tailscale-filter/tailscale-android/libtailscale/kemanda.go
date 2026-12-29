// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package libtailscale

import (
	"net/netip"
	"sync/atomic"

	"github.com/tailscale/tailscale-android/kemanda/filter"
	"tailscale.com/net/dns"
	"tailscale.com/net/netmon"
	"tailscale.com/types/logger"
	"tailscale.com/wgengine/netstack"
	"tailscale.com/wgengine/router"
)

// kemandaFilter is the running filter, once the backend has started.
var kemandaFilter atomic.Pointer[filter.Engine]

// pendingSession holds a session toggle made before the filter started.
var pendingSession atomic.Bool

func newKemandaFilter(logf logger.Logf, netMon *netmon.Monitor, dnsMgr *dns.Manager, ns *netstack.Impl, appCtx AppContext) (*filter.Engine, error) {
	f, err := filter.New(filter.Config{
		Logf:     logf,
		NetMon:   netMon,
		DNS:      dnsMgr,
		Netstack: ns,
		AppLookup: func(proto int, src, dst netip.AddrPort) string {
			return appCtx.GetConnectionOwner(int32(proto), src.Addr().String(), int32(src.Port()), dst.Addr().String(), int32(dst.Port()))
		},
	})
	if err != nil {
		return nil, err
	}
	f.SetSession(pendingSession.Load())
	kemandaFilter.Store(f)
	return f, nil
}

// fallbackRouterConfig is the VPN setup while Tailscale is off or logged out,
// so the filter keeps running.
func fallbackRouterConfig() *router.Config {
	return &router.Config{
		LocalAddrs: []netip.Prefix{
			netip.MustParsePrefix("10.233.233.2/32"),
			netip.MustParsePrefix("fd00:6b6d:6e64::2/128"),
		},
	}
}

// allTraffic is what Kemanda's VPN routes: everything.
var allTraffic = []netip.Prefix{
	netip.MustParsePrefix("0.0.0.0/0"),
	netip.MustParsePrefix("::/0"),
}

// SetFilterSession turns the prototype's YouTube session on or off. Turning it
// off cuts open YouTube connections.
func SetFilterSession(on bool) {
	pendingSession.Store(on)
	if f := kemandaFilter.Load(); f != nil {
		f.SetSession(on)
	}
}

// FilterSession reports whether a YouTube session is active.
func FilterSession() bool {
	if f := kemandaFilter.Load(); f != nil {
		return f.Session()
	}
	return pendingSession.Load()
}

// FilterStatus returns the filter's counters and recent events as JSON.
func FilterStatus() string {
	if f := kemandaFilter.Load(); f != nil {
		return f.Status()
	}
	return `{"error": "filter not started"}`
}

// SetFilterYouTubeMusicWeb chooses whether YouTube Music also works in
// browsers, or in its app only.
func SetFilterYouTubeMusicWeb(on bool) { filter.SetYouTubeMusicWeb(on) }

// FilterYouTubeMusicWeb reports that choice.
func FilterYouTubeMusicWeb() bool { return filter.YouTubeMusicWeb() }
