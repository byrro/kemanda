// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package main

import (
	"encoding/binary"
	"fmt"
	"io"
	"net"
	"strings"
	"time"

	"golang.org/x/net/dns/dnsmessage"
)

// lookup sends one DNS query to -dns over UDP or TCP and prints the answer:
// the result code, addresses, and for HTTPS records whether ECH keys are
// present.
//
//	ktest -dns 100.100.100.100 dns use-application-dns.net A
//	ktest -dns 100.100.100.100 dns crypto.cloudflare.com HTTPS
//	ktest -dns 100.100.100.100 dns -tcp www.youtube.com A
func lookup(args []string) {
	network := "udp"
	if len(args) > 0 && args[0] == "-tcp" {
		network, args = "tcp", args[1:]
	}
	if len(args) < 1 {
		fmt.Println("usage: ktest [-dns ip] dns [-tcp] NAME [A|AAAA|HTTPS]")
		return
	}
	name, typ := args[0], dnsmessage.TypeA
	if len(args) > 1 {
		switch strings.ToUpper(args[1]) {
		case "AAAA":
			typ = dnsmessage.TypeAAAA
		case "HTTPS":
			typ = dnsmessage.TypeHTTPS
		}
	}
	if !strings.HasSuffix(name, ".") {
		name += "."
	}
	b := dnsmessage.NewBuilder(nil, dnsmessage.Header{ID: 0x4b4d, RecursionDesired: true})
	b.StartQuestions()
	b.Question(dnsmessage.Question{Name: dnsmessage.MustNewName(name), Type: typ, Class: dnsmessage.ClassINET})
	q, _ := b.Finish()

	c, err := net.DialTimeout(network, net.JoinHostPort(*dnsServer, "53"), 5*time.Second)
	if err != nil {
		fmt.Printf("FAIL %s %s/%s: %v\n", name, network, typ, err)
		return
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(5 * time.Second))
	var resp []byte
	if network == "tcp" {
		msg := binary.BigEndian.AppendUint16(nil, uint16(len(q)))
		if _, err = c.Write(append(msg, q...)); err == nil {
			var l [2]byte
			if _, err = io.ReadFull(c, l[:]); err == nil {
				resp = make([]byte, binary.BigEndian.Uint16(l[:]))
				_, err = io.ReadFull(c, resp)
			}
		}
	} else if _, err = c.Write(q); err == nil {
		buf := make([]byte, 65535)
		var n int
		n, err = c.Read(buf)
		resp = buf[:n]
	}
	if err != nil {
		fmt.Printf("FAIL %s %s/%s: %v\n", name, network, typ, err)
		return
	}
	var m dnsmessage.Message
	if err := m.Unpack(resp); err != nil {
		fmt.Printf("FAIL %s: bad answer: %v\n", name, err)
		return
	}
	fmt.Printf("%s %s over %s: %s, %d answers\n", strings.TrimSuffix(name, "."), typ, network, m.RCode, len(m.Answers))
	for _, a := range m.Answers {
		switch r := a.Body.(type) {
		case *dnsmessage.AResource:
			fmt.Printf("  A %v\n", net.IP(r.A[:]))
		case *dnsmessage.AAAAResource:
			fmt.Printf("  AAAA %v\n", net.IP(r.AAAA[:]))
		case *dnsmessage.HTTPSResource:
			var keys []string
			for _, p := range r.Params {
				keys = append(keys, p.Key.String())
			}
			_, ech := r.GetParam(dnsmessage.SVCParamECH)
			fmt.Printf("  HTTPS priority=%d params=%v ech=%v\n", r.Priority, keys, ech)
		default:
			fmt.Printf("  %v\n", a.Header.Type)
		}
	}
}
