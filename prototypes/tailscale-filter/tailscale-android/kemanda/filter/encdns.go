// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import (
	"net/netip"
	"strings"

	"golang.org/x/net/dns/dnsmessage"
)

// Encrypted DNS (DNS over HTTPS, TLS or QUIC) would let browsers look up
// blocked sites without asking our DNS filter. We block the well-known
// services so browsers fall back to the phone's DNS, which is ours. This is
// best effort: it covers the browsers' built-in providers and the popular
// public ones, not every resolver on the internet.
//
// Sources, checked 2026-12-26 (hostnames and addresses are facts taken from
// these; nothing is copied from GPL or unlicensed lists):
//   - Chromium net/dns/public/doh_provider_entry.cc (BSD-3): Chrome, Edge,
//     Brave and Samsung Internet's "secure DNS" providers.
//   - Firefox DohSettingsProvider.kt and the doh-providers Remote Settings
//     collection (MPL-2.0); Brave's extra fallbacks (brave-core, MPL-2.0).
//   - AOSP packages/modules/DnsResolver PrivateDnsConfiguration.h (Apache-2.0):
//     Android's Private DNS providers that use DNS over HTTP/3.
//   - Providers' own setup pages (AdGuard, NextDNS, Mullvad, Control D...).

// encryptedDNSDomains are blocked at all times, with every subdomain. Each
// one only serves DNS, so blocking it costs the user nothing else.
var encryptedDNSDomains = []string{
	// Google
	"dns.google", "dns.google.com", "8888.google",
	// Cloudflare (mozilla., chrome., brave., family., security. ...)
	"cloudflare-dns.com", "one.one.one.one", "cloudflare-gateway.com",
	// Quad9 (dns., dns9-12., doh-brave. ...)
	"quad9.net",
	// NextDNS (chromium., firefox. and per-user IDs)
	"dns.nextdns.io", "dns1.nextdns.io", "dns2.nextdns.io",
	// AdGuard
	"adguard-dns.com", "dns.adguard.com", "dns-family.adguard.com", "dns-unfiltered.adguard.com",
	// OpenDNS
	"doh.opendns.com", "doh.familyshield.opendns.com", "doh.sandbox.opendns.com", "dns.opendns.com",
	// CleanBrowsing
	"doh.cleanbrowsing.org", "adult-filter-dns.cleanbrowsing.org",
	"family-filter-dns.cleanbrowsing.org", "security-filter-dns.cleanbrowsing.org",
	// Mullvad, Control D, DNS.SB, Wikimedia, DNS4EU, CIRA, dns0.eu
	"dns.mullvad.net", "freedns.controld.com", "dns.controld.com", "dns.sb",
	"wikimedia-dns.org", "joindns4.eu", "canadianshield.cira.ca", "dns0.eu",
	// Internet providers in Chromium's list
	"doh.xfinity.com", "dot.xfinity.com", "doh-discovery.xfinity.com",
	"doh.cox.net", "dot.cox.net", "dns.shaw.ca", "doh-01.spectrum.com", "doh-02.spectrum.com",
	"doh.quickline.ch", "dot.quickline.ch", "odvr.nic.cz", "dns.levonet.sk", "public.dns.iij.jp",
	// Others with many users
	"dns.alidns.com", "doh.pub", "dot.pub", "doh.360.cn", "dns.twnic.tw", "doh.libredns.gr",
	"doh.applied-privacy.net", "dns.surfshark.com", "dot.dns.yandex.net", "dns.switch.ch",
}

// encryptedDNSPrefixes are the anycast addresses of public resolvers. Plain DNS
// (port 53) to them still works, because the filter answers it; ports 443 and
// 853 are refused, since a connection there can only be encrypted DNS or the
// provider's own web page. This catches IP-only settings such as
// https://1.1.1.1/dns-query and Android's DNS over HTTP/3, where no site name
// is visible.
var encryptedDNSPrefixes = mustPrefixes(
	// Google, with DNS64
	"8.8.8.8/32", "8.8.4.4/32", "2001:4860:4860::/48",
	// Cloudflare resolver and cloudflare-dns.com
	"1.1.1.0/24", "1.0.0.0/24", "2606:4700:4700::/48",
	"104.16.248.249/32", "104.16.249.249/32", "2606:4700::6810:f8f9/128", "2606:4700::6810:f9f9/128",
	"162.159.36.1/32", "162.159.46.1/32",
	// Quad9
	"9.9.9.0/24", "149.112.112.0/24", "2620:fe::/48",
	// AdGuard
	"94.140.14.0/24", "94.140.15.0/24", "2a10:50c0::/32",
	// OpenDNS
	"208.67.222.0/24", "208.67.220.0/24", "2620:119:35::/48", "2620:119:53::/48",
	// CleanBrowsing
	"185.228.168.0/24", "185.228.169.0/24", "2a0d:2a00:1::/48", "2a0d:2a00:2::/48",
	// NextDNS (anycast; the hostnames above are the main block)
	"45.90.28.0/24", "45.90.30.0/24", "2a07:a8c0::/29",
	// Mullvad, Control D, DNS.SB, DNS4EU (hardcoded in Chromium), Levonet (same)
	"194.242.2.0/24", "2a07:e340::/120", "76.76.2.0/24", "76.76.10.0/24",
	"185.222.222.222/32", "45.11.45.11/32",
	"86.54.11.0/24", "2a13:1001::86:54:11:0/120", "109.236.119.2/32", "109.236.120.2/32",
)

// firefoxCanary is the name Firefox looks up before turning on its own
// encrypted DNS by default. "Not found" tells it the network filters DNS, so
// it stays off. Firefox ignores this when the user turns encrypted DNS on by
// hand; then the blocks above make it fall back, or fail if set to "Max".
const firefoxCanary = "use-application-dns.net"

func mustPrefixes(ss ...string) []netip.Prefix {
	out := make([]netip.Prefix, len(ss))
	for i, s := range ss {
		out[i] = netip.MustParsePrefix(s)
	}
	return out
}

// echPublicNames are the site names that Encrypted Client Hello shows in
// place of the real one. Cloudflare, by far the largest ECH host, uses one
// name for all its sites. Our DNS never gives out ECH keys, so a connection
// using one of these names means the app got keys from DNS we don't see, and
// the real site is hidden: refuse it.
var echPublicNames = []string{"cloudflare-ech.com"}

// isECHPublicName reports whether name is an ECH stand-in name.
func isECHPublicName(name string) bool {
	name = strings.TrimSuffix(strings.ToLower(name), ".")
	for _, d := range echPublicNames {
		if name == d {
			return true
		}
	}
	return false
}

// isEncryptedDNS reports whether name belongs to a known encrypted DNS service.
func isEncryptedDNS(name string) bool {
	if name == "" {
		return false
	}
	name = strings.TrimSuffix(strings.ToLower(name), ".")
	for _, d := range encryptedDNSDomains {
		if name == d || strings.HasSuffix(name, "."+d) {
			return true
		}
	}
	return false
}

// nat64 is the well-known NAT64 prefix. IPv6-only mobile networks (like the
// owner's) reach IPv4 addresses through it.
var nat64 = netip.MustParsePrefix("64:ff9b::/96")

// isResolverIP reports whether ip is a known public resolver's address.
func isResolverIP(ip netip.Addr) bool {
	ip = ip.Unmap()
	if nat64.Contains(ip) {
		b := ip.As16()
		ip = netip.AddrFrom4([4]byte(b[12:]))
	}
	for _, p := range encryptedDNSPrefixes {
		if p.Contains(ip) {
			return true
		}
	}
	return false
}

// encryptedDNSPort reports whether port carries encrypted DNS to a resolver:
// 443 (DNS over HTTPS, over TCP or HTTP/3) and 853 (DNS over TLS or QUIC).
func encryptedDNSPort(port uint16) bool { return port == 443 || port == 853 }

// stripECH removes the Encrypted Client Hello keys from HTTPS and SVCB records
// in a DNS answer. Without them, browsers send the site name in the open,
// where the filter can read it. It returns resp unchanged if there's nothing
// to strip or the answer can't be parsed.
func stripECH(resp []byte) ([]byte, bool) {
	if !mayHaveSVCB(resp) {
		return resp, false
	}
	var m dnsmessage.Message
	if err := m.Unpack(resp); err != nil {
		return resp, false
	}
	changed := false
	strip := func(rs []dnsmessage.Resource) {
		for _, r := range rs {
			switch b := r.Body.(type) {
			case *dnsmessage.HTTPSResource:
				changed = b.DeleteParam(dnsmessage.SVCParamECH) || changed
			case *dnsmessage.SVCBResource:
				changed = b.DeleteParam(dnsmessage.SVCParamECH) || changed
			}
		}
	}
	strip(m.Answers)
	strip(m.Additionals)
	if !changed {
		return resp, false
	}
	out, err := m.Pack()
	if err != nil {
		return resp, false
	}
	return out, true
}

// mayHaveSVCB is a cheap check that a DNS answer was for an HTTPS or SVCB
// query, so most answers skip the full parse.
func mayHaveSVCB(resp []byte) bool {
	var p dnsmessage.Parser
	if _, err := p.Start(resp); err != nil {
		return false
	}
	q, err := p.Question()
	if err != nil {
		return false
	}
	return q.Type == dnsmessage.TypeHTTPS || q.Type == dnsmessage.TypeSVCB
}
