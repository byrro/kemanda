// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import (
	"os"

	"github.com/tailscale/wireguard-go/tun"
	"tailscale.com/net/packet"
	"tailscale.com/types/ipproto"
)

// splitTUN wraps one Android VPN descriptor. Tailscale reads through it; each
// packet the phone sends is either returned to Tailscale (tailnet traffic) or
// handed to the filter's own stack (everything else). Both write replies back
// to the same descriptor.
type splitTUN struct {
	e   *Engine
	dev tun.Device
}

var _ tun.Device = (*splitTUN)(nil)

// toTailscale reports whether a packet from the phone belongs to Tailscale.
func (e *Engine) toTailscale(p *packet.Parsed) bool {
	dst := p.Dst.Addr()
	if dst == quad100 || dst == quad100v6 {
		// DNS to 100.100.100.100 (UDP or TCP) goes through our DNS filter,
		// which then asks Tailscale's resolver. Other services on that address
		// stay Tailscale's.
		return !((p.IPProto == ipproto.UDP || p.IPProto == ipproto.TCP) && p.Dst.Port() == 53)
	}
	if cgnat.Contains(dst) || tsULA.Contains(dst) {
		return true
	}
	if !dst.IsGlobalUnicast() {
		// Multicast, link-local, broadcast: let Tailscale drop or route them.
		return true
	}
	for _, r := range e.routes.Load().tailnet {
		if r.Contains(dst) {
			return true
		}
	}
	switch p.IPProto {
	case ipproto.TCP, ipproto.UDP, ipproto.Fragment:
		return false
	}
	// ICMP and the rest: Tailscale sends them via the exit node, or drops them.
	return true
}

func (t *splitTUN) Read(slab []byte, packets []tun.ReadPacket) (int, error) {
	var p packet.Parsed
	for {
		n, err := t.dev.Read(slab, packets)
		k := 0
		for i := 0; i < n; i++ {
			rp := packets[i]
			b := slab[rp.Offset : rp.Offset+rp.Size]
			p.Decode(b)
			if p.IPVersion == 0 || t.e.toTailscale(&p) {
				packets[k] = rp
				k++
				t.e.stats.pktTailscale.Add(1)
				continue
			}
			t.e.stats.pktFilter.Add(1)
			t.e.injectInbound(b, p.IPVersion)
		}
		if k > 0 || err != nil {
			return k, err
		}
	}
}

// write sends a packet from the filter's stack to the phone.
func (t *splitTUN) write(buf []byte, offset int) {
	t.dev.Write([][]byte{buf}, offset)
}

func (t *splitTUN) Write(bufs [][]byte, offset int) (int, error) {
	return t.dev.Write(bufs, offset)
}

func (t *splitTUN) Close() error {
	t.e.out.CompareAndSwap(t, nil)
	return t.dev.Close()
}

func (t *splitTUN) File() *os.File           { return t.dev.File() }
func (t *splitTUN) MTU() (int, error)        { return t.dev.MTU() }
func (t *splitTUN) Name() (string, error)    { return t.dev.Name() }
func (t *splitTUN) Events() <-chan tun.Event { return t.dev.Events() }
func (t *splitTUN) BatchSize() int           { return t.dev.BatchSize() }
