// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import (
	"encoding/json"
	"fmt"
	"io"
	"net/netip"
	"sort"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
)

// flow is one relayed connection (TCP) or UDP association.
type flow struct {
	proto    string
	src, dst netip.AddrPort
	name     string // site name, from TLS (how="sni") or DNS
	how      string
	app      string
	start    time.Time
	up, down atomic.Int64
	kill     func()
}

type flowTable struct {
	mu sync.Mutex
	m  map[*flow]struct{}
}

func newFlowTable() *flowTable { return &flowTable{m: map[*flow]struct{}{}} }

func (t *flowTable) add(f *flow) {
	t.mu.Lock()
	t.m[f] = struct{}{}
	t.mu.Unlock()
}

func (t *flowTable) remove(f *flow) {
	t.mu.Lock()
	delete(t.m, f)
	t.mu.Unlock()
}

func (t *flowTable) len() int {
	t.mu.Lock()
	defer t.mu.Unlock()
	return len(t.m)
}

// closeMatching cuts every flow that match selects and returns how many.
func (t *flowTable) closeMatching(match func(*flow) bool) int {
	t.mu.Lock()
	var hit []*flow
	for f := range t.m {
		if match(f) {
			hit = append(hit, f)
		}
	}
	t.mu.Unlock()
	for _, f := range hit {
		if f.kill != nil {
			f.kill()
		}
	}
	return len(hit)
}

func (t *flowTable) top(n int) []*flow {
	t.mu.Lock()
	all := make([]*flow, 0, len(t.m))
	for f := range t.m {
		all = append(all, f)
	}
	t.mu.Unlock()
	sort.Slice(all, func(i, j int) bool {
		return all[i].up.Load()+all[i].down.Load() > all[j].up.Load()+all[j].down.Load()
	})
	if len(all) > n {
		all = all[:n]
	}
	return all
}

type countWriter struct {
	w     io.Writer
	flow  *atomic.Int64
	total *atomic.Int64
}

func (c countWriter) Write(p []byte) (int, error) {
	n, err := c.w.Write(p)
	c.flow.Add(int64(n))
	c.total.Add(int64(n))
	return n, err
}

type stats struct {
	pktTailscale, pktFilter atomic.Int64
	flowsTotal              atomic.Int64
	blocked, blockedDNS     atomic.Int64
	blockedQUIC, killed     atomic.Int64
	dnsQueries, dialErrors  atomic.Int64
	bytesUp, bytesDown      atomic.Int64

	blockedEncDNS  atomic.Int64 // lookups of encrypted DNS services
	blockedEncConn atomic.Int64 // connections to them (443 by name or IP, 853)
	canary         atomic.Int64 // Firefox canary lookups answered
	echStripped    atomic.Int64 // DNS answers with ECH keys removed

	blockedQUICUnknown atomic.Int64 // QUIC to addresses our DNS didn't give out
	blockedECH         atomic.Int64 // connections hiding the site name with ECH
}

// eventLog keeps the last few notable events for the status screen.
type eventLog struct {
	mu   sync.Mutex
	evs  []string
	last map[string]time.Time // for addOnce
}

// addOnce adds an event unless the same key was logged in the last 30s.
func (l *eventLog) addOnce(key, format string, args ...any) {
	l.mu.Lock()
	if l.last == nil || len(l.last) > 1000 {
		l.last = map[string]time.Time{}
	}
	if t, ok := l.last[key]; ok && time.Since(t) < 30*time.Second {
		l.mu.Unlock()
		return
	}
	l.last[key] = time.Now()
	l.mu.Unlock()
	l.add(format, args...)
}

func (l *eventLog) add(format string, args ...any) {
	s := time.Now().Format("15:04:05 ") + fmt.Sprintf(format, args...)
	l.mu.Lock()
	l.evs = append(l.evs, s)
	if len(l.evs) > 40 {
		l.evs = l.evs[len(l.evs)-40:]
	}
	l.mu.Unlock()
}

func (l *eventLog) list() []string {
	l.mu.Lock()
	defer l.mu.Unlock()
	out := make([]string, len(l.evs))
	for i, s := range l.evs {
		out[len(l.evs)-1-i] = s // newest first
	}
	return out
}

// Status is the filter's state, for the prototype's status screen and reports.
type Status struct {
	Session         bool     `json:"session"`
	YouTubeMusicWeb bool     `json:"youtubeMusicWeb"`
	UptimeSec       int64    `json:"uptimeSec"`
	CPUSec          float64  `json:"cpuSec"` // whole app process, user+system
	MaxRSSMB        float64  `json:"maxRssMB"`
	PacketsTailnet  int64    `json:"packetsTailnet"`
	PacketsFilter   int64    `json:"packetsFilter"`
	FlowsActive     int      `json:"flowsActive"`
	FlowsTotal      int64    `json:"flowsTotal"`
	Blocked         int64    `json:"blockedConnections"`
	BlockedDNS      int64    `json:"blockedDNS"`
	BlockedQUIC     int64    `json:"blockedQUIC"`
	BlockedQUICUnk  int64    `json:"blockedQUICUnknownAddress"`
	CutAtSessionEnd int64    `json:"cutAtSessionEnd"`
	DNSQueries      int64    `json:"dnsQueries"`
	BlockedEncDNS   int64    `json:"blockedEncryptedDNSLookups"`
	BlockedEncConn  int64    `json:"blockedEncryptedDNSConnections"`
	FirefoxCanary   int64    `json:"firefoxCanary"`
	ECHStripped     int64    `json:"echStripped"`
	BlockedECH      int64    `json:"blockedECH"`
	DialErrors      int64    `json:"dialErrors"`
	MBUp            float64  `json:"mbUp"`
	MBDown          float64  `json:"mbDown"`
	ViaTailscale    []string `json:"viaTailscaleRoutes"`
	TopFlows        []string `json:"topFlows"`
	Events          []string `json:"events"`
}

// Status returns the current state as JSON.
func (e *Engine) Status() string {
	var ru syscall.Rusage
	syscall.Getrusage(syscall.RUSAGE_SELF, &ru)
	cpu := float64(ru.Utime.Sec+ru.Stime.Sec) + float64(ru.Utime.Usec+ru.Stime.Usec)/1e6
	st := Status{
		Session:         e.session.Load(),
		YouTubeMusicWeb: YouTubeMusicWeb(),
		UptimeSec:       int64(time.Since(e.start).Seconds()),
		CPUSec:          cpu,
		MaxRSSMB:        float64(ru.Maxrss) / 1024,
		PacketsTailnet:  e.stats.pktTailscale.Load(),
		PacketsFilter:   e.stats.pktFilter.Load(),
		FlowsActive:     e.flows.len(),
		FlowsTotal:      e.stats.flowsTotal.Load(),
		Blocked:         e.stats.blocked.Load(),
		BlockedDNS:      e.stats.blockedDNS.Load(),
		BlockedQUIC:     e.stats.blockedQUIC.Load(),
		BlockedQUICUnk:  e.stats.blockedQUICUnknown.Load(),
		CutAtSessionEnd: e.stats.killed.Load(),
		DNSQueries:      e.stats.dnsQueries.Load(),
		BlockedEncDNS:   e.stats.blockedEncDNS.Load(),
		BlockedEncConn:  e.stats.blockedEncConn.Load(),
		FirefoxCanary:   e.stats.canary.Load(),
		ECHStripped:     e.stats.echStripped.Load(),
		BlockedECH:      e.stats.blockedECH.Load(),
		DialErrors:      e.stats.dialErrors.Load(),
		MBUp:            float64(e.stats.bytesUp.Load()) / 1e6,
		MBDown:          float64(e.stats.bytesDown.Load()) / 1e6,
		Events:          e.events.list(),
	}
	for _, p := range e.routes.Load().viaTS {
		st.ViaTailscale = append(st.ViaTailscale, p.String())
	}
	for _, f := range e.flows.top(8) {
		st.TopFlows = append(st.TopFlows, fmt.Sprintf("%s %s %s app=%s %.1fMB",
			f.proto, f.name, f.dst, f.app, float64(f.up.Load()+f.down.Load())/1e6))
	}
	b, _ := json.MarshalIndent(st, "", "  ")
	return string(b)
}
