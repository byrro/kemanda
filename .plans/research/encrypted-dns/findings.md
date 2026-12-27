# Findings: encrypted DNS and Encrypted Client Hello

Tested on 2026-12-26 on the Android 17 emulator (x86_64), with the prototype signed in to the throwaway Headscale tailnet (not the owner's). Confirmed on 2026-12-27 on the owner's Galaxy S24 FE, also covering Samsung Internet and Edge (see [Phone results](#phone-results-2026-12-27)). YouTube session off throughout. The prototype changes are in [`prototypes/tailscale-filter/`](../../../prototypes/tailscale-filter/README.md#encrypted-dns-2026-12-26).

## Short answer

- **Nothing gets through.** In every browser's default setup (Chrome, Firefox, Brave, Samsung Internet, Edge), YouTube stays blocked and other sites load.
- **Forcing a provider fails closed.** If the user picks a provider in Chrome or Brave, picks Firefox's "Max Protection", or sets Android's Private DNS to a provider, nothing loads. Firefox's "Increased Protection" falls back cleanly.
- **The browsers send the site name in the open.** We remove the ECH keys from DNS answers.
- **Testing found two gaps, both now closed in the prototype.** Both needed an encrypted DNS service that isn't on our list:
  - YouTube loaded over QUIC.
  - Cloudflare-hosted sites hid their name with ECH.
- **The list:** we build our own from Chromium (BSD-3), Android (Apache 2.0) and the providers' own docs. The two big maintained lists are GPL-3.0, so we can't bundle them.
- **Main recommendation for the real app:** when a browser or Private DNS fails closed, Kemanda should tell the user why and how to fix it. Today the user only sees the browser's generic error.

## What the filter does now

| Block | How |
|---|---|
| Encrypted DNS by name | About 60 domains and their subdomains (Google, Cloudflare, Quad9, NextDNS, AdGuard, OpenDNS, CleanBrowsing, Mullvad, Control D, ISPs in Chromium's list…). Lookups get "not found". TLS connections with these names are refused. |
| Encrypted DNS by address | Public resolver addresses (1.1.1.1, 8.8.8.8, 9.9.9.9, NextDNS, AdGuard…), including their NAT64 form. Ports 443 and 853 are refused, so DNS over HTTPS set by address also fails, including HTTP/3. Plain DNS on port 53 still works, because the filter answers it. |
| Port 853 | Refused everywhere: DNS over TLS and DNS over QUIC (already in the first prototype). |
| Firefox's check | `use-application-dns.net` gets "not found", so Firefox keeps its own encrypted DNS off. |
| ECH keys | Removed from HTTPS and SVCB answers. Other hints stay, such as HTTP/3 support and IP hints. |
| ECH from elsewhere | TLS connections that show Cloudflare's stand-in name (`cloudflare-ech.com`) are refused. |
| QUIC to unknown addresses | Refused if our DNS never gave out the address. The app falls back to TCP, where the site name is checked. |
| DNS over TCP | Port 53 over TCP now goes through the same DNS filter. Before, it bypassed it. |

## Results

"Falls back" means our DNS answers, YouTube is blocked and other sites load. "Fails closed" means no site loads.

| Browser and setting | Outcome | What the user sees |
|---|---|---|
| Chrome 145, default: secure DNS on, "Use your current service provider" | Falls back | YouTube: "This site can't be reached" (`DNS_PROBE_FINISHED_NXDOMAIN`) |
| Chrome, provider picked (Cloudflare or Google) | Fails closed | Every site: "This site can't be reached… Try: Checking the secure DNS configuration" (`DNS_PROBE_FINISHED_BAD_SECURE_CONFIG`) |
| Chrome, custom provider by name (Quad9) or by address (`https://1.1.1.1/dns-query`) | Fails closed | Same as above |
| Chrome, custom provider not on our list (Njalla) | YouTube blocked by the site-name check | YouTube: "The connection was reset". Other sites load. |
| Firefox 162, Default Protection | Falls back; Firefox asked the canary | YouTube: "Address Not Found" |
| Firefox, Increased Protection (Cloudflare) | Falls back | Same |
| Firefox, Max Protection | Fails closed | Every site: "Address Not Found". There's no warning page or way to continue, despite what the setting's text promises. The first page after launch sometimes loads. |
| Brave 1.101, default | Falls back | YouTube: "This site can't be reached… DNS address could not be found" |
| Brave, provider picked (NextDNS) | Fails closed | Every site: the same message |
| Samsung Internet, Edge | Not tested on the emulator | Tested on the phone: both fall back. Neither has a secure DNS setting. |
| Android Private DNS, "Automatic" (the default) | Falls back | Nothing. Android's DNS over TLS attempt is refused silently. |
| Private DNS set to `dns.google` or `dns.adguard-dns.com` | Fails closed for the whole phone | Notification: "Network has no internet access. Private DNS server cannot be accessed." Chrome: a blank page that keeps loading. Firefox: "Looks like there's a problem with your internet connection". Apps that do their own DNS still work. |

**ECH:** Cloudflare's test page (`crypto.cloudflare.com/cdn-cgi/trace`) showed `sni=plaintext` in Chrome and Firefox through the filter. As a control, Chrome on Cloudflare's encrypted DNS with the VPN off showed `sni=encrypted`. So a browser that gets the keys does hide the name.

**Gets through:** nothing after the fixes. Before them, one case did: with an unlisted provider in Chrome, `m.youtube.com` loaded over QUIC, and Cloudflare's test page showed `sni=encrypted`. Worth closing, because each fix is about 10 lines and costs normal browsing nothing.

**Samsung Internet and Edge weren't tested on the emulator.** Neither publishes an official APK, the emulator has no Play Store, and the third-party mirrors refused connections from this machine. The phone covers both.

## Phone results (2026-12-27)

Galaxy S24 FE, Android 17, on the owner's tailnet with the new build. YouTube session off. I drove the phone over wireless debugging and set every changed setting back afterwards.

| Browser and setting | Outcome | What the user sees |
|---|---|---|
| Chrome 159, default | Falls back | YouTube: `DNS_PROBE_FINISHED_NXDOMAIN`. Wikipedia loads. |
| Chrome, Cloudflare picked | Fails closed | Every site: "Checking the secure DNS configuration" (`DNS_PROBE_FINISHED_BAD_SECURE_CONFIG`) |
| Samsung Internet 31, default | Falls back | YouTube: "This site can't be reached. Check if there is a typo in www.youtube.com." |
| Edge 159, default | Falls back | YouTube: "Hmmm… can't reach this page" (`DNS_PROBE_FINISHED_NXDOMAIN`) |
| Firefox 162, Default Protection | Falls back | YouTube: "Address Not Found" |
| Firefox, Increased Protection (Cloudflare) | Falls back | Same |
| Firefox, Max Protection | Fails closed | New sites: "Address Not Found". A site Firefox had looked up a minute before still loaded. |
| Private DNS `dns.google` | Fails closed, whole phone | Notification "Private DNS server cannot be accessed". Chrome: a blank page that keeps loading. |
| Session on, then off | Works | YouTube plays. Turning the session off cut 5 connections, then YouTube was blocked again. |

- **Samsung Internet and Edge have no secure DNS setting.** I searched both settings screens for "DNS" and "secure", and read through their privacy screens. Their default is the only case.
- **Firefox never asked the canary on the phone** (counter 0). Its Default Protection only turns on encrypted DNS in some countries, probably not Brazil, so it used the phone's DNS anyway. On the emulator it did ask, and stayed on our DNS.
- **Brave isn't installed on the phone.** The emulator covers it.
- **QUIC to unknown addresses:** 60 refusals in about 25 minutes. 57 came in the first 99 seconds after the VPN started, all to Meta's addresses (`157.240.x`, `57.144.x`, `…face:b00c…`). Meta's apps probably reuse addresses they learned before the VPN started, and should then fall back to TCP. I didn't open them to check. Worth watching in daily use.
- **Blocked encrypted DNS lookups:** 1,303 by the end. The log showed only the providers the tests turned on (Chrome's Cloudflare, Firefox's Cloudflare about every 30 seconds, Android's `dns.google`). The counter stopped growing once the settings were set back.

## Answers to the questions

1. **Do browsers fall back cleanly?** Yes, in their default setups, with no broken pages. When the user forces a provider, Chrome, Brave and Firefox (Max) fail closed by design, since that's what strict mode means.
2. **Firefox's canary:** on the emulator, Firefox asked for it and stayed on our DNS. On the phone it didn't ask at all, probably because Default Protection is off by default in Brazil. The canary only matters for "Default Protection". "Increased" falls back anyway because its provider is blocked, and "Max" fails closed.
3. **ECH:** yes, removing the keys from our DNS answers keeps the site name visible. Refusing `cloudflare-ech.com` covers browsers that get the keys some other way.
4. **Private DNS in the soft lock:** the filter blocks it. Every app that uses Android's normal DNS stops working, and Android shows "Private DNS server cannot be accessed". In the hard lock the setting is locked.
5. **The list:** see below.

## The list: where from, how current, license

Checked 2026-12-26.

| Source | License | Use it? |
|---|---|---|
| Chromium `net/dns/public/doh_provider_entry.cc`: the secure DNS providers of Chrome, Brave, Edge and Samsung Internet, with their addresses | BSD-3 | **Yes.** Keep the notice. |
| AOSP DnsResolver `PrivateDnsConfiguration.h`: Android's Private DNS providers that use DNS over HTTP/3 | Apache 2.0 | **Yes** |
| Firefox's providers (`DohSettingsProvider.kt`, the `doh-providers` Remote Settings list); Brave's extra fallbacks | MPL-2.0 | Yes, as facts: a handful of hostnames, cross-checked with the providers' docs. No files copied. |
| Providers' own setup pages (AdGuard, NextDNS, Mullvad, Control D…) | Facts | Yes |
| hagezi/dns-blocklists (DoH list, about 3,600 domains), dibdot/DoH-IP-blocklists (about 1,400 domains and 2,700 addresses) | GPL-3.0 | **No**, not in the APK. The app could download one at runtime, though. |
| crypt0rr/public-doh-servers, oneoffdallas/dohservers (stale since 2024) | MIT | Optional, with attribution |
| curl wiki, DNSCrypt resolvers list, AdGuard's providers page | No license | No |

Bare facts may not be copyrightable, but the EU's database right still protects a list as a whole, so we don't rely on that.

**Keeping it current:**
- The list lives in the app's code. Today it's the Go file `encdns.go`.
- A script runs at each release and compares it with Chromium's file, the AOSP header and Firefox's `doh-providers` list. It fails the release if one of them has a provider we don't.
- These sources change a few times a year, so release-time updates are enough.
- Unlisted services are covered by the QUIC and ECH rules above. The site-name check still catches YouTube over TCP.

## Recommendation for the real app

1. **Keep all the prototype's blocks.** They cost about 370 lines of Go and nothing noticeable for normal browsing. QUIC still works for addresses our DNS gave out.
2. **Explain fail-closed cases to the user.** This matters most for the user experience. Today the user just sees "This site can't be reached" everywhere and may blame Kemanda. Two signals are easy to read:
   - Android reports Private DNS as set and broken on Kemanda's VPN (`PrivateDnsBroken` in `dumpsys connectivity`; through the API, `LinkProperties.getPrivateDnsServerName()`).
   - The filter counts blocked encrypted DNS attempts per app. Chrome retried its blocked provider thousands of times in an hour.
   
   On either signal, show a notification that names the app and the setting to change, for example "Chrome's secure DNS is set to Cloudflare, which Kemanda blocks. Open Chrome → Settings → Privacy and security → Use secure DNS → Use your current service provider."
3. **Always give the VPN Kemanda's own DNS address**, also while Tailscale is off. Chrome's automatic mode upgrades to encrypted DNS when the phone's DNS address belongs to a known provider (8.8.8.8 from a home router, for example). It falls back once that's blocked, but with our own address it never tries.
4. **Hard lock:** lock the Private DNS setting, as already planned.
5. **Don't fight the browsers' strict modes.** We could let a browser's chosen provider through and rely on the site-name check alone. But then QUIC and ECH would hide sites again, so failing closed plus a clear explanation is better.

## Learned along the way

- **The filter now connects to the site before accepting the app's connection.**
  - Before, it accepted first. On a network without IPv6, apps saw IPv6 connections succeed and then reset, so Chrome showed "connection reset" instead of trying IPv4.
  - Connecting first lets the app's own connection fail, so the app falls back to IPv4. It adds no round trip.
  - On the emulator this needed IPv6 turned off on the network interfaces. The emulator's network fakes IPv6 connections.
- **Plain DNS over TCP bypassed the filter.** Now it goes through it.
- **The prototype's build sometimes shipped stale Go code.** Upstream's Makefile kept the old stripped library. `build.sh` now deletes it first.

## Phone checklist (owner, Galaxy S24 FE)

Done on 2026-12-27 over wireless debugging, except step 9; results are in [Phone results](#phone-results-2026-12-27). Kept for re-runs.

Takes about 20 minutes. Keep the YouTube session off. In each test, type `youtube.com` in the address bar, then `wikipedia.org`.

**Install the new prototype:**

1. On the computer, run `cd ~/Dropbox/kemanda/prototypes/tailscale-filter && python3 -I serve.py --bind $(tailscale ip -4)`.
2. On the phone, with the official Tailscale app connected, open `http://<computer's tailnet IP>:8780/` in Chrome. Tap "Download APK", open the file and tap "Update".
3. In the official Tailscale app, tap the switch at the top to disconnect.
4. Open "Kemanda TS" and tap the switch to connect. In "Kemanda filter", check that "YouTube session" is off.

**Tests:**

| # | Do this | Expect |
|---|---|---|
| 1 | Chrome, as it is | YouTube: "This site can't be reached". Wikipedia loads. |
| 2 | Chrome: ⋮ → Settings → Privacy and security → Use secure DNS → "Choose another provider" → Cloudflare (1.1.1.1). Tap ← until you're out of Settings. | Both sites: "This site can't be reached… Checking the secure DNS configuration". Then set it back to "Use your current service provider". |
| 3 | Samsung Internet, as it is | YouTube blocked, Wikipedia loads. If its settings have a "secure DNS" option, repeat test 2 there and note what you see. |
| 4 | Edge, as it is | Same as test 3 |
| 5 | Firefox, as it is | YouTube: "Address Not Found". Wikipedia loads. |
| 6 | Firefox: ⋮ → Settings → DNS over HTTPS → Increased Protection | Same as test 5 |
| 7 | Same screen → Max Protection | Both sites: "Address Not Found". Then set it back to Default Protection. |
| 8 | Phone Settings → Connections → More connection settings → Private DNS. Note the current choice. Pick "Private DNS provider hostname", type `dns.google`, tap Save. | A "Private DNS server cannot be accessed" notification. No site loads in any browser. Then set it back to what it was. |
| 9 | In "Kemanda filter", type the note "encrypted DNS checklist" and tap "Send report" | The report reaches the computer |

Anything that differs from "Expect" is worth a note in the report.
