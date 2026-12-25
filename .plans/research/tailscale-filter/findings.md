# Findings: Tailscale and the filter in one VPN

Code read on 2026-12-25, before building anything:

- [tailscale/tailscale](https://github.com/tailscale/tailscale) at `b3c6c81` (1.107 dev)
- [tailscale/tailscale-android](https://github.com/tailscale/tailscale-android) at `e2465cc`

Both are checked out in `.clones/`, which git ignores. File references below point into those checkouts.

## Short answer

**Go.** Nothing in the code blocks the full filter. The best design leaves Tailscale's Go core untouched. We put our own splitter and forwarder in front of it, inside the Android glue layer that we fork anyway. What the code can't tell us, and the prototype has to measure: battery and speed, and whether cutting connections stops an already-playing video quickly enough.

## The design the code points to

```
apps ─► Kemanda VPN (all traffic) ─► splitter (Go, in our fork of libtailscale)
   ├─ tailnet: 100.64/10, fd7a:115c:a1e0::/48, private subnet routes
   │      ─► Tailscale, unchanged ─► WireGuard
   ├─ DNS to 100.100.100.100
   │      ─► Kemanda DNS filter ─► Tailscale's resolver (MagicDNS still works)
   └─ everything else ─► Kemanda forwarder (its own gVisor stack)
          ├─ check app + site ─► blocked: reset the connection
          └─ allowed ─► protected socket to the internet
                        (with an exit node: dial through Tailscale instead)
```

## 1. Can Tailscale's Go core run inside our own VPN?

Yes. The official app already works this way. `libtailscale` is a Go library, built with gomobile into an AAR. The Kotlin `VpnService` feeds it through small interfaces (`libtailscale/interfaces.go`): `AppContext` with about 20 methods, `IPNService` with 6 and `VPNServiceBuilder` with 7. Our app implements those interfaces.

- An app can hold only one gomobile Go library, so our forwarder has to live in the same Go module as libtailscale.
- The build needs Tailscale's fork of the Go toolchain (`go.toolchain.rev`; go.mod asks for Go 1.27.5).

## 2. Can Tailscale's built-in network stack forward non-tailnet traffic?

Not as it is. Its network stack is built for traffic between this phone and the tailnet, not between this phone and the internet:

- `handleLocalPackets` (`wgengine/netstack/netstack.go:887`) only takes packets the phone sends to 100.100.100.100, VIP services and 4via6 addresses. Everything else goes to WireGuard, which drops packets that no peer owns.
- `shouldSendToHost` (`netstack.go:1190`) sends replies back to the phone only when they come from 100.100.100.100. Replies from internet sites would be routed wrongly.
- Its forwarder, `forwardTCP` (`netstack.go:1826`), dials with a plain `net.Dialer`. Inside a VPN that carries all traffic, that socket would loop back into the VPN.

Making it forward our traffic would mean patching these core functions. Instead:

- **Splitter.** libtailscale already wraps the Android VPN descriptor in `multiTUN` (`libtailscale/multitun.go`), and that is the natural seam. Our splitter reads each packet from Android, hands tailnet packets to Tailscale and sends the rest to our forwarder. Both write their replies back to the same descriptor.
- **Forwarder.** A second instance of gVisor (Apache 2.0, already in the binary through Tailscale) ends each app's TCP and UDP flow and opens a matching connection to the internet. Tailscale's `netstack.go` (BSD-3) shows the patterns, and we may copy from it.
- **No loops.** Outgoing sockets use Tailscale's own `netns.NewDialer`. It calls `VpnService.protect()` and binds to the physical network (`net/netns/netns_android.go`), as Tailscale does for its own sockets (`libtailscale/backend.go:256`).

## 3. Can we tell the site and the app for each connection?

**App: yes.** Android's `ConnectivityManager.getConnectionOwnerUid(protocol, local, remote)` (API 29+) gives the app's UID, and only the active VPN app may call it. That costs one Binder call per new connection, cached afterwards. A few system UIDs are shared by several packages.

**Site: yes, from three signals.**

- **DNS.** The VPN's DNS server stays 100.100.100.100. The splitter sends DNS to our filter, which answers blocked names with "not found". Other names go to Tailscale's resolver through its public API, `dns.Manager.Query` (`net/dns/manager.go:705`), so MagicDNS keeps working. We record which IP came from which name, per app.
  - Tailscale also has a hook for rewriting answers, `SetQueryResponseMapper` (`manager.go:909`). It holds only one hook at a time, and the app-connector feature already uses it (`feature/conn25/conn25.go:223`), so we don't rely on it.
- **TLS site name (SNI).** The forwarder accepts the app's connection first, reads the TLS hello that carries the site name, and only then dials out. For HTTPS this adds no extra round trip.
- **QUIC / HTTP/3.** Block UDP port 443, either to distraction IPs only or everywhere. Browsers and YouTube then fall back to TCP, where the site name is visible.

**Gaps, all covered by other research items:**

- Encrypted Client Hello hides the site name. Fix: strip ECH from DNS answers (encrypted-dns).
- Browsers' own encrypted DNS goes around our DNS filter (encrypted-dns).
- Chrome can reuse one Google connection for both google.com and youtube.com. Blocking youtube.com at DNS prevents that, because Chrome first needs the name to resolve to the same IP (shared-domains).

## 4. Can we cut connections when a session ends?

**Cutting: yes, at once.** The forwarder owns every non-tailnet connection. A flow list tags each one with its app, site and distraction. When a session ends, we reset the matching TCP flows (the app gets a reset and we close the internet side), drop the matching UDP flows and refuse new ones.

**Risk:** cutting the network doesn't stop video that's already buffered. YouTube buffers tens of seconds, sometimes minutes. For the YouTube app, the soft-lock cover screen handles this. A YouTube tab in a browser may keep playing until its buffer runs out. The prototype has to measure how long that takes. This is the "Done when" item most likely to miss.

## 5. Does Tailscale sign-in work with the filter on?

Yes. The login page in the browser is ordinary allowed traffic. Tailscale's connection to its coordination server uses protected sockets outside the VPN, the same as in the official app. Sign-in breaks only if the login provider's domain is blocked, so Google sign-in has to survive blocking YouTube (shared-domains).

## 6. Do MagicDNS, subnet routes and exit nodes keep working?

- **MagicDNS:** yes, through `dns.Manager.Query`.
- **Subnet routes:** private ranges go straight to Tailscale. Public ranges go through the filter. That closes a bypass where a home machine advertises `0.0.0.0/1` and sends all internet traffic around the filter.
- **Exit nodes:** yes, and the filter still applies.
  - With an exit node on, Tailscale's router config adds the default route. The splitter still sends internet traffic to our forwarder, which then dials through Tailscale's network stack (`Impl.DialContextTCP/UDP`, `netstack.go:993`) instead of a direct socket. WireGuard carries the traffic to the exit node.
  - We set `ns.CheckLocalTransportEndpoints = true` so replies reach the stack. It's a public field, and tsnet uses the same path (`tsnet/tsnet.go:1050`). Tailscale's packet filter already tracks connections for injected packets (`net/tstun/wrap.go:1082`).
  - Cost: two TCP stacks handle each connection while an exit node is on, so some speed loss there.
- **Phone acting as an exit node:** unchanged (`ProcessSubnets = true`, `backend.go:412`).

## 7. How does it get along with the official Tailscale app?

- Android allows one VPN at a time. Turning Kemanda on disconnects the official app, and the other way round. Both can stay installed.
- If the official app is set as the always-on VPN, the user probably has to turn that off first. To check on the phone.
- Android keeps each app's data private, so Kemanda can't reuse the official app's login. The phone joins the tailnet as a new machine and the old one goes offline. The user deletes the old machine to keep the name.
- In the hard lock, Kemanda is the always-on VPN, so the official app can't take over.
- The official app keeps some apps out of its VPN because they break inside one: Google Messages (RCS), Android Auto, voicemail apps (`App.kt:814`). In Kemanda, apps left out of the VPN aren't filtered. That's fine for essentials. Leaving always-allowed apps out of the VPN would also save battery.

## 8. How much do we change, and what does each upstream update cost?

| Part | Change |
|---|---|
| Tailscale's Go core | None. Pinned as a Go module. |
| libtailscale (Android glue, about 2,000 lines of Go) | Fork it and change about 300 lines (below). |
| Kemanda forwarder (new Go) | About 2,000–3,000 lines: gVisor stack, TCP/UDP relay, DNS and TLS parsing, flow list, bridge to the policy. |
| Kotlin | Our own `VpnService` implementing the libtailscale interfaces, adapted from `IPNService.kt`, `VPNServiceBuilder.kt` and `NetworkChangeCallback.kt`. A minimal Tailscale screen (sign-in, status, exit node) through LocalAPI. |

The roughly 300 changed lines in libtailscale:

- Route all traffic.
- Keep the VPN up when Tailscale is off or logged out. Today `updateTUN` closes the VPN when Tailscale has no address (`net.go:83`).
- Add the splitter.
- Detect exit nodes from the router config.
- Use our DNS server.

**Upstream pace in 2026:** 8 minor releases (1.92 to 1.106), plus patches. 24 commits touched libtailscale.

**Estimate per update:**

- A routine update takes about half a day: bump the version, merge upstream's libtailscale changes, build and run a quick check on the phone.
- About one release in four touches code we changed, which costs 1–2 days.
- Overall, at most 1–2 days a month, and less if we skip releases that carry no security fixes.
- Tailscale's Go APIs are internal and change without notice, so always pin the exact core version that tailscale-android's `go.mod` uses.
- Tailscale security fixes have to ship quickly.

## 9. Battery and speed

The code only sets expectations. The real numbers come from the prototype.

- **Official app:** internet traffic never enters its VPN, so it costs nothing.
- **Kemanda:** every internet packet passes through our process. Android reads one packet per system call, because it blocks the batching calls (`multitun.go:274`). Then comes gVisor's TCP, then the outgoing socket. Expect clearly more CPU per megabyte on heavy transfers (video, downloads). Everyday browsing should be fine.
- **Comparison:** RethinkDNS runs the same kind of setup (Go plus gVisor) daily for many users.
- **What to measure:**
  - a speed test
  - an hour of YouTube
  - a night idle
  - each with Kemanda and with the official app alone

## Other risks

- **Tailnet traffic isn't filtered.** A proxy on one of the user's own machines would get around the filter. Exit nodes and public subnet routes are covered (section 6).
- **VPN rebuilds.** Tailscale rebuilds the VPN whenever its routes or DNS change. With all traffic inside the VPN, every app may see a short hiccup, not only tailnet apps. To measure.
- **Address change at sign-in.** When Tailscale signs in or out, the VPN's address switches between a private fallback and the Tailscale IP, which resets apps' open connections once.

## Licenses

| Code | License | Use |
|---|---|---|
| Tailscale core and Android app | BSD-3 | We can copy from them. |
| gVisor | Apache 2.0 | We can copy from it. |
| wireguard-go | MIT | We can copy from it. |
| RethinkDNS app | Apache-2.0 | We can copy, keeping the notice. |
| firestack (RethinkDNS's Go engine) | MPL-2.0 | Reference only. Copied files would have to stay MPL. |

We don't need RethinkDNS or firestack.

## Fallback

The lighter fallback is a subset of this design. VPN routes cover only the tailnet and 100.100.100.100, and the DNS filter sits in front of Tailscale's resolver. If the prototype is too heavy on battery, switching costs little. That mode can't stop a video that's already playing.

## Recommendation

**Go:** build the prototype on this design. Watch two things on the phone: battery and speed against the official app, and how fast a playing video stops once its connections are cut.
