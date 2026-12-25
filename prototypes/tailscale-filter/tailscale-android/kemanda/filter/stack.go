// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
//
// Stack setup follows tailscale.com/wgengine/netstack (BSD-3-Clause).

package filter

import (
	"fmt"
	"sync"

	"gvisor.dev/gvisor/pkg/buffer"
	"gvisor.dev/gvisor/pkg/tcpip"
	"gvisor.dev/gvisor/pkg/tcpip/header"
	"gvisor.dev/gvisor/pkg/tcpip/link/channel"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv4"
	"gvisor.dev/gvisor/pkg/tcpip/network/ipv6"
	"gvisor.dev/gvisor/pkg/tcpip/stack"
	"gvisor.dev/gvisor/pkg/tcpip/transport/tcp"
	"gvisor.dev/gvisor/pkg/tcpip/transport/udp"
)

const (
	nicID = 1
	// mtu matches the Android VPN interface Tailscale sets up.
	mtu = 1280
	// outOffset is headroom before each packet written to the descriptor.
	outOffset = 16
)

var outBufPool = sync.Pool{New: func() any { b := make([]byte, outOffset+mtu+64); return &b }}

func (e *Engine) startStack() error {
	s := stack.New(stack.Options{
		NetworkProtocols:   []stack.NetworkProtocolFactory{ipv4.NewProtocol, ipv6.NewProtocol},
		TransportProtocols: []stack.TransportProtocolFactory{tcp.NewProtocol, udp.NewProtocol},
	})
	sack := tcpip.TCPSACKEnabled(true)
	s.SetTransportProtocolOption(tcp.ProtocolNumber, &sack)
	cubic := tcpip.CongestionControlOption("cubic")
	s.SetTransportProtocolOption(tcp.ProtocolNumber, &cubic)
	recovery := tcpip.TCPRecovery(0) // RACK off, as in Tailscale
	s.SetTransportProtocolOption(tcp.ProtocolNumber, &recovery)
	rx := tcpip.TCPReceiveBufferSizeRangeOption{Min: tcp.MinBufferSize, Default: tcp.DefaultSendBufferSize, Max: 8 << 20}
	s.SetTransportProtocolOption(tcp.ProtocolNumber, &rx)
	tx := tcpip.TCPSendBufferSizeRangeOption{Min: tcp.MinBufferSize, Default: tcp.DefaultReceiveBufferSize, Max: 6 << 20}
	s.SetTransportProtocolOption(tcp.ProtocolNumber, &tx)

	ep := channel.New(1024, mtu, "")
	if err := s.CreateNIC(nicID, ep); err != nil {
		return fmt.Errorf("CreateNIC: %v", err)
	}
	// Accept packets for any destination and answer as that destination.
	s.SetPromiscuousMode(nicID, true)
	s.SetSpoofing(nicID, true)
	v4, _ := tcpip.NewSubnet(tcpip.AddrFromSlice(make([]byte, 4)), tcpip.MaskFromBytes(make([]byte, 4)))
	v6, _ := tcpip.NewSubnet(tcpip.AddrFromSlice(make([]byte, 16)), tcpip.MaskFromBytes(make([]byte, 16)))
	s.SetRouteTable([]tcpip.Route{{Destination: v4, NIC: nicID}, {Destination: v6, NIC: nicID}})

	tcpFwd := tcp.NewForwarder(s, 0, 1024, e.handleTCP)
	udpFwd := udp.NewForwarder(s, e.handleUDP)
	s.SetTransportProtocolHandler(tcp.ProtocolNumber, tcpFwd.HandlePacket)
	s.SetTransportProtocolHandler(udp.ProtocolNumber, udpFwd.HandlePacket)

	e.stack = s
	e.linkEP = ep
	go e.pumpOut()
	return nil
}

// injectInbound hands a packet from the phone to the filter's stack.
func (e *Engine) injectInbound(b []byte, ipVersion uint8) {
	pkt := stack.NewPacketBuffer(stack.PacketBufferOptions{
		Payload: buffer.MakeWithData(append([]byte(nil), b...)),
	})
	proto := header.IPv4ProtocolNumber
	if ipVersion == 6 {
		proto = header.IPv6ProtocolNumber
	}
	e.linkEP.InjectInbound(proto, pkt)
	pkt.DecRef()
}

// pumpOut writes packets from the filter's stack back to the phone.
func (e *Engine) pumpOut() {
	for {
		pkt := e.linkEP.ReadContext(e.ctx)
		if pkt == nil {
			return
		}
		bp := outBufPool.Get().(*[]byte)
		buf := (*bp)[:outOffset]
		for _, s := range pkt.AsSlices() {
			buf = append(buf, s...)
		}
		pkt.DecRef()
		if t := e.out.Load(); t != nil {
			t.write(buf, outOffset)
		}
		if cap(buf) == cap(*bp) {
			outBufPool.Put(bp)
		}
	}
}
