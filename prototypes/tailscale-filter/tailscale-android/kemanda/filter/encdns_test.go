// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import (
	"net/netip"
	"testing"

	"golang.org/x/net/dns/dnsmessage"
)

func TestIsEncryptedDNS(t *testing.T) {
	for name, want := range map[string]bool{
		"dns.google":                  true,
		"mozilla.cloudflare-dns.com.": true,
		"chromium.dns.nextdns.io":     true,
		"DNS11.Quad9.net":             true,
		"doh-brave.quad9.net":         true,
		"google.com":                  false,
		"cloudflare.com":              false,
		"notdns.google":               false,
		"":                            false,
	} {
		if got := isEncryptedDNS(name); got != want {
			t.Errorf("isEncryptedDNS(%q) = %v, want %v", name, got, want)
		}
	}
}

func TestIsECHPublicName(t *testing.T) {
	if !isECHPublicName("Cloudflare-ECH.com.") || isECHPublicName("cloudflare.com") || isECHPublicName("") {
		t.Error("isECHPublicName")
	}
}

func TestIsResolverIP(t *testing.T) {
	for ip, want := range map[string]bool{
		"1.1.1.1":               true,
		"8.8.4.4":               true,
		"9.9.9.9":               true,
		"94.140.14.14":          true, // AdGuard
		"45.90.28.0":            true, // NextDNS
		"2001:4860:4860::8888":  true,
		"::ffff:9.9.9.9":        true,
		"2606:4700::6810:f8f9":  true, // cloudflare-dns.com
		"2a07:e340::2":          true, // Mullvad
		"2a13:1001::86:54:11:1": true, // DNS4EU
		"162.159.36.1":          true,
		"162.159.36.2":          false,
		"2a07:e340::1:2":        false,
		"142.250.79.46":         false, // google.com
		"104.16.132.229":        false, // a Cloudflare-hosted site
		"2606:4700::6810:84e5":  false,
		"100.100.100.100":       false,
		"64:ff9b::808:808":      true, // NAT64 form of 8.8.8.8
		"64:ff9b::8efa:4f2e":    false,
	} {
		if got := isResolverIP(netip.MustParseAddr(ip)); got != want {
			t.Errorf("isResolverIP(%s) = %v, want %v", ip, got, want)
		}
	}
}

func httpsAnswer(t *testing.T, withECH bool) []byte {
	t.Helper()
	name := dnsmessage.MustNewName("example.com.")
	b := dnsmessage.NewBuilder(nil, dnsmessage.Header{Response: true, RecursionAvailable: true})
	b.StartQuestions()
	b.Question(dnsmessage.Question{Name: name, Type: dnsmessage.TypeHTTPS, Class: dnsmessage.ClassINET})
	b.StartAnswers()
	r := dnsmessage.HTTPSResource{SVCBResource: dnsmessage.SVCBResource{Priority: 1, Target: dnsmessage.MustNewName(".")}}
	r.SetParam(dnsmessage.SVCParamALPN, []byte("\x02h2\x02h3"))
	if withECH {
		r.SetParam(dnsmessage.SVCParamECH, []byte("ech-config-bytes"))
	}
	r.SetParam(dnsmessage.SVCParamIPv4Hint, []byte{93, 184, 215, 14})
	if err := b.HTTPSResource(dnsmessage.ResourceHeader{Name: name, Class: dnsmessage.ClassINET, TTL: 300}, r); err != nil {
		t.Fatal(err)
	}
	out, err := b.Finish()
	if err != nil {
		t.Fatal(err)
	}
	return out
}

func TestStripECH(t *testing.T) {
	out, ok := stripECH(httpsAnswer(t, true))
	if !ok {
		t.Fatal("ECH not stripped")
	}
	var m dnsmessage.Message
	if err := m.Unpack(out); err != nil {
		t.Fatal(err)
	}
	h := m.Answers[0].Body.(*dnsmessage.HTTPSResource)
	if _, has := h.GetParam(dnsmessage.SVCParamECH); has {
		t.Error("ech param still present")
	}
	if v, has := h.GetParam(dnsmessage.SVCParamALPN); !has || string(v) != "\x02h2\x02h3" {
		t.Error("alpn param lost")
	}
	if _, has := h.GetParam(dnsmessage.SVCParamIPv4Hint); !has {
		t.Error("ipv4hint lost")
	}

	plain := httpsAnswer(t, false)
	if out, ok := stripECH(plain); ok || string(out) != string(plain) {
		t.Error("answer without ECH was changed")
	}
	if _, ok := stripECH([]byte{1, 2, 3}); ok {
		t.Error("garbage reported as stripped")
	}
}
