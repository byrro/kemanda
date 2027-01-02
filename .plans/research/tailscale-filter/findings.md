# Findings: Tailscale and the filter in one VPN

Code read on 2026-12-25, before building anything:

- [tailscale/tailscale](https://github.com/tailscale/tailscale) at `b3c6c81` (1.107 dev)
- [tailscale/tailscale-android](https://github.com/tailscale/tailscale-android) at `e2465cc`

Both are checked out in `.clones/`, which git ignores. File references below point into those checkouts.

## Short answer

**Go.** Nothing in the code blocks the full filter. The best design leaves Tailscale's Go core untouched. We put our own splitter and forwarder in front of it, inside the Android glue layer that we fork anyway. What the code can't tell us, and the prototype has to measure: battery and speed.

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

Video that's already buffered keeps playing until the buffer runs out, which can take up to a few minutes. That's fine, since Kemanda is best effort (see `AGENTS.md`). For the YouTube app, the soft-lock cover screen also steps in.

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

- **Tailnet traffic isn't filtered.** A proxy on one of the user's own machines would get around the filter. Exit nodes and public subnet routes are covered (section 6). Decided: leave tailnet traffic unfiltered. It's a small gap and not worth the cost.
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

**Go:** build the prototype on this design. Approved by the owner on 2026-12-25. The main thing to watch on the phone is battery and speed against the official app.

## Prototype results (closed 2026-12-26)

The prototype is in [`prototypes/tailscale-filter/`](../../../prototypes/tailscale-filter/README.md), with full results there. It was tested on an emulator against a throwaway Headscale tailnet, and on the owner's phone on the real tailnet, with the official app off.

**Verdict: the design works. Build Kemanda on it.**

What passed on the phone:

- Tailnet machines and MagicDNS work as usual.
- With the session off, YouTube is blocked in Chrome, Firefox and the YouTube app.
- With the session on, YouTube works in all three.
- When a session ends, open YouTube connections are cut.

On the emulator, exit nodes kept working, YouTube stayed blocked through the exit node, and the filter kept running with Tailscale signed out.

**Skipped by the owner's choice:** battery and speed against the official app alone. Treat battery as unproven until the real app is measured.

What it took:

| Part | Size |
|---|---|
| Tailscale's Go core | Unchanged |
| Changes to upstream libtailscale and Kotlin files | About 105 lines |
| New Go filter (splitter, gVisor forwarder, DNS, TLS name, flows) | About 1,170 lines |
| Prototype screen (Kotlin) | About 190 lines |

That's well under the estimates in section 8 (300 changed lines, 2,000–3,000 new). The real app adds policy, a user interface and more checks, so the upkeep estimate still holds.

### Learned while building, not covered above

- **Filter all DNS, not just 100.100.100.100.** Before Tailscale signs in, or when it's off, the VPN uses the phone's normal DNS servers. The splitter sends every UDP port 53 query to the filter. Tailscale's own names still go to its resolver.
- **The VPN must stay up without Tailscale.** The prototype uses its own private addresses (`10.233.233.2`, `fd00:6b6d:6e64::2`) until Tailscale has an address. The address switch at sign-in resets apps' open connections once, as expected.
- **QUIC matters.** On the phone, YouTube sends most of its video over QUIC (UDP 443). Refusing QUIC only for blocked sites was enough. Apps fall back to TCP, where the site name is checked.
- **IPv6-only networks work.** The phone's network uses NAT64 (`64:ff9b::/96` addresses). These go through the filter like any other internet address, and blocking still works.
- **App lookup works on Android 17.** Chrome, Firefox and the YouTube app were identified. Two things to fix in the real app:
  - Firefox shows up as `org.mozilla.firefox.sharedID:10363`, because `getNameForUid` returns the shared-UID name. Use `getPackagesForUid` instead.
  - Some blocked retries showed no app, likely because the connection was gone before the lookup ran.
- **CPU wasn't profiled.** The phone used about 39 CPU-seconds in 9 minutes of active use (about 25 MB moved). The emulator used about 5% of a core with almost no traffic. Part of that is Tailscale itself and the prototype screen, which refreshes every second. A quick look found no busy loop in the filter's packet loops. Profile CPU when measuring battery in the real app.
- **Peak memory was 262 MB** for the whole app on the phone, which is fine for now.
- **Build:** Tailscale's Go toolchain fork (Go 1.27.5 through `./tool/go`), NDK 27.2.12479018, gomobile, JDK 17. The prototype uses its own app ID, so it installs next to the official app.

### Carried into other work

- **Battery and speed:** measure in the real app, and keep the DNS-only mode (section "Fallback") as the plan B.
- **Encrypted DNS and ECH:** not tested here. On the phone, browsers sometimes reached YouTube's IPs right after the DNS block, from cached answers or their own DNS, and the site-name check caught them. Keep both checks. See the encrypted-dns item.
  - Done on the emulator on 2026-12-26; see its [findings](../encrypted-dns/findings.md).
  - One design change came out of it: the forwarder now connects to the site *before* accepting the app's connection (section 3 said "after"). Otherwise, on networks without IPv6, apps saw a reset instead of falling back to IPv4. It adds no round trip.
- **Tailnet traffic stays unfiltered:** decided, see "Other risks".

### Found in daily use (2027-01-02)

- **Android kills the VPN when memory runs out, and doesn't bring it back.** On the S24 FE, heavy browsing (chess.com in Firefox) got the prototype killed 4 times in one evening, even at the highest priority an ordinary app gets. The official Tailscale app gets killed the same way.
- Android never restarted the VPN, though the service asks for that. While it's down, the filter is down too. Under the hard lock's "block connections without VPN", the phone would have no internet.
- **Fix:** a watchdog alarm about once a minute starts the VPN again, and the session is saved so it survives. On the phone, the VPN was back 19 to 49 seconds after a kill, in two tests. The real app needs the same. Details in the [prototype README](../../../prototypes/tailscale-filter/README.md#auto-restart-after-a-memory-kill-2027-01-02).
- Shrinking the app's memory isn't worth it. Go used about 27 MB of roughly 220 MB, and Android picks what to kill by priority first, not by size.
- The battery setting "Unrestricted" may help too. The hard lock already makes Kemanda stuck on it. The soft lock would ask once, with Android's dialog.
