# Prototype: Tailscale and the filter in one VPN

A throwaway app for the [tailscale-filter](../../.plans/research/tailscale-filter/README.md) and [encrypted-dns](../../.plans/research/encrypted-dns/README.md) research items. It's Tailscale's Android app with Kemanda's filter built in:

- All traffic goes through the VPN.
- Tailnet traffic goes to Tailscale unchanged.
- Everything else goes through Kemanda's filter. YouTube and Facebook are blocked unless the session switch is on (see [below](#blocking-edge-cases-2026-12-29)).

The design is in [findings.md](../../.plans/research/tailscale-filter/findings.md).

## Layout

- `tailscale-android/`: [tailscale/tailscale-android](https://github.com/tailscale/tailscale-android) at `e2465cc` (BSD-3). It was imported unmodified in commit `9514fb0`, so `git diff 9514fb0 -- tailscale-android` shows exactly what Kemanda changes.
  - `kemanda/filter/` (new, Go): the splitter, the gVisor forwarder, DNS and TLS site-name checks, the connection list and the session switch.
    - `encdns.go`: the encrypted DNS blocks, Firefox's canary and the ECH stripping (see [below](#encrypted-dns-2026-12-26)).
    - `rules.go`: the distractions, each blocked by app and by site (see [below](#blocking-edge-cases-2026-12-29)).
  - `libtailscale/kemanda.go` (new): wires the filter in and exports the switch to Kotlin.
  - `KemandaActivity.kt` (new): the "Kemanda filter" screen with the switch, live counters and buttons to start or stop the VPN and send a report.
  - `KemandaAdb.kt` (new): turns the session on or off from adb without bringing a screen to the front: `adb shell am broadcast -n dev.kemanda.tsfilter/com.tailscale.ipn.KemandaAdb --ez session false`. Only adb's shell can send it.
  - `KemandaWatchdog.kt` (new): starts the VPN again after Android kills the app to free memory (see [below](#auto-restart-after-a-memory-kill-2027-01-02)).
  - `KemandaSession.kt` (new): saves the session switch, so restarts and reinstalls keep it.
- `build.sh`: builds the APK in `~/.cache/kemanda/` (outside Dropbox).
- `serve.py`: serves the APK over the tailnet and saves the reports the app sends.
- `testtool/`: `ktest`, a command-line client for checking blocking, speed, connection cuts and single DNS lookups (`ktest -dns 100.100.100.100 dns crypto.cloudflare.com HTTPS`) from `adb shell`.

## Changes to Tailscale's code

- Tailscale's Go core: no changes.
- Upstream files: about 105 lines changed across 7 files:
  - `libtailscale/net.go` and `backend.go`: route all traffic, keep the VPN up while Tailscale is off, put the filter in front.
  - `interfaces.go`: one new callback, which app owns a connection.
  - `App.kt`: that callback, plus one per-socket debug log removed.
  - Manifest, Gradle and strings: own app ID and name, so it installs next to the official app.
- New code: about 1,760 lines in the filter (1,170 at first, plus 370 for encrypted DNS and 220 for the edge-case rules and their tests), 80 lines of glue, 190 lines for the screen and 25 for the adb switch. The manifest gained the adb receiver.

## Build

```
./build.sh            # Go library and app, for the phone (arm64) and the emulator (x86_64)
KEMANDA_TARGETS=android/arm64 ./build.sh   # phone only, half the size (50 MB)
./build.sh kotlin     # app only, reusing the last Go library
./build.sh go-check   # compile the Go code for Android only
```

Needs the Android SDK, NDK 27 and JDK 17. Tailscale's Go toolchain downloads itself on the first run.

## Emulator results (Android 17, x86_64), 2026-12-25

Tailscale signed in to a throwaway local [Headscale](https://github.com/juanfont/headscale) test tailnet, not the owner's tailnet, with a second test machine as a peer and exit node.

| Check | Result |
|---|---|
| youtube.com, youtu.be, m.youtube.com outside a session | Blocked by DNS ("not found") |
| youtube.com on a Google IP, bypassing DNS | Reset by the TLS site-name check. google.com on the same IP works. |
| YouTube in Chrome | Chrome shows its "can't reach" page |
| Session on | youtube.com and i.ytimg.com load |
| Session ends with a YouTube connection open | Connection reset at once. The next request is blocked. |
| Other sites | Work |
| Tailnet peer by MagicDNS name (full and short), ping | Works |
| Exit node on | Sites load through the exit node (confirmed on the exit node's counters). YouTube still blocked. Cut at session end works. |
| Tailscale signed out | VPN keeps filtering on its own |
| Which app opened a connection | Shown for apps (e.g. `com.google.android.gms`, the keyboard app). Command-line tools show none. |
| Speed | Same as without the VPN (the emulator's network is the limit, about 140–180 Mbit/s locally) |
| CPU | About 38 CPU-seconds per GB downloaded (emulator on a desktop CPU; the phone will differ) |

Not tested here: the phone, Firefox, the YouTube app, QUIC from a real browser, battery.

## Phone results (Samsung Galaxy S24 FE, Android 17), 2026-12-26

On the owner's real tailnet, with the official Tailscale app off. Taken from two reports, about 9 minutes of use.

| Check | Result |
|---|---|
| Tailnet and remote machines | Work as usual |
| Session on: YouTube in Chrome, Firefox and the YouTube app | Works. Video mostly goes over QUIC. |
| Session off: same three | Blocked. 171 connections, 198 DNS lookups and 80 QUIC packets refused. |
| Session ends with YouTube open | 33 connections cut |
| Which app opened a connection | Shown (`com.android.chrome`, `org.mozilla.firefox`, `com.google.android.youtube`). Some blocked retries show none. |
| Failed outbound connections | 0 |
| CPU and memory | About 39 CPU-seconds over 9 minutes (25 MB moved). Peak memory 262 MB. |

Skipped by the owner: battery and speed against the official app alone. The research item is closed; see its [findings](../../.plans/research/tailscale-filter/findings.md#prototype-results-closed-2026-12-26).

## Encrypted DNS (2026-12-26)

Added for the [encrypted-dns item](../../.plans/research/encrypted-dns/README.md). The full results and the reasoning are in its [findings](../../.plans/research/encrypted-dns/findings.md).

**What changed:**

- Known encrypted DNS services are blocked, by name (DNS answers "not found", TLS refused) and by address (ports 443 and 853).
- `use-application-dns.net` gets "not found", so Firefox keeps its own encrypted DNS off.
- ECH keys are removed from DNS answers. TLS showing `cloudflare-ech.com` is refused.
- QUIC to addresses our DNS never gave out is refused, so apps fall back to TCP.
- DNS over TCP port 53 is filtered. Before, it bypassed the filter.
- The filter connects to the site before accepting the app's connection. On networks without IPv6, apps then fall back to IPv4 instead of seeing a reset.
- The status screen has new counters: `blockedEncryptedDNSLookups`, `blockedEncryptedDNSConnections`, `firefoxCanary`, `echStripped`, `blockedECH`, `blockedQUICUnknownAddress`.

**Emulator results (Android 17):**

| Browser | Default | Provider forced |
|---|---|---|
| Chrome 145 | Falls back | Fails closed |
| Firefox 162 | Falls back | Increased: falls back. Max: fails closed. |
| Brave 1.101 | Falls back | Fails closed |
| Private DNS | Automatic: falls back | Provider set: fails closed, whole phone |

- "Falls back": YouTube blocked, other sites load. "Fails closed": no site loads.
- Nothing got through. Samsung Internet and Edge weren't tested here (no APK we could fetch).

**Phone results (S24 FE, 2026-12-27):** the same outcomes in Chrome, Firefox and Private DNS. Samsung Internet and Edge fall back and have no secure DNS setting. Session on and off still work. Details in the [findings](../../.plans/research/encrypted-dns/findings.md#phone-results-2026-12-27).

**Emulator notes:**

- The emulator's network fakes IPv6 connections, then resets them. To act like an IPv4-only network: `adb root`, then `adb shell sysctl -w net.ipv6.conf.wlan0.disable_ipv6=1`, and the same for `eth0`.
- `adb root` drops `adb reverse`, so run `adb reverse tcp:8085 tcp:8085` again for Headscale.
- Chromium browsers save the secure DNS choice only when you leave the settings screen. Force-stopping the browser on that screen loses it.

## Blocking edge cases (2026-12-29)

Added for the [blocking edge cases item](../../.plans/research/blocking-edge-cases/README.md). Full results and reasoning in its [findings](../../.plans/research/blocking-edge-cases/findings.md).

**What changed:**

- The rules moved to `rules.go`. Each distraction (YouTube, Facebook) has its own apps, its sites, names under them that stay open, and apps exempt from the sites.
- A distraction's own apps are refused every connection outside a session, whatever the server, like the real app's soft lock.
- Facebook's sites are only the names people browse (www.facebook.com, m.facebook.com…), so Messenger, Instagram and the Facebook SDK keep its API.
- `accounts.youtube.com` stays open for Google's sign-in. The YouTube Music app is exempt from YouTube's sites. music.youtube.com follows the session.
- The filter looks up the asking app for DNS lookups of site names. Lookups from Kemanda itself are trusted: they're Tailscale forwarding an app's lookup that was already checked.
- One switch, "Session (YouTube and Facebook)", covers both. The adb receiver above sets it.

**Results (session off):**

| Check | Emulator | Phone |
|---|---|---|
| YouTube, Facebook sites | Blocked | Blocked |
| YouTube, Facebook apps | YouTube: "You're offline" | Both blocked by app |
| YouTube embeds | Grey broken box | (not tested) |
| Google sign-in page | Loads | Account chooser loads |
| Facebook sign-in page | Blocked | Blocked. Loads with the session on. |
| YouTube Music app | Needs an account | Plays music |
| music.youtube.com | Blocked | (not tested) |
| Instagram, WhatsApp | (not installed) | Work |
| Video in Chrome when a session ends | Stalls about a minute later | (not tested) |

## Auto-restart after a memory kill (2027-01-02)

**Problem:** on the owner's S24 FE, Android's low-memory killer stopped the VPN when Firefox and chess.com took up the phone's RAM. It happened 4 times on 2026-12-30 (`dumpsys activity exit-info dev.kemanda.tsfilter` shows `LOW_MEMORY`). The official Tailscale app's history shows the same kills.

- The VPN already ran at the highest priority an ordinary app gets (`oom_score_adj` 100, just below the app on screen). Samsung's killer took it anyway.
- The VPN service asks Android to restart it (`START_STICKY`), but Android never did. The VPN stayed off until the owner opened the app, 5 minutes later. While it's off, the filter is off too.
- Making the app smaller wouldn't help much. Go used about 27 MB of the app's roughly 220 MB, and the official app got killed at 50–60 MB.

**What changed:**

- While the user wants the VPN on, a repeating alarm fires about once a minute (Android's minimum). If Android killed the app, the alarm starts it again and the VPN comes back.
- The alarm doesn't wake the phone. While the phone sleeps, it waits until the phone wakes up.
- Stopping the VPN, or another VPN taking over, turns the alarm off.
- The session switch is saved, so a restart doesn't block YouTube and Facebook again.
- The Kemanda filter screen and the report show how many times the VPN was restarted, and when.
- Upstream changes: 7 lines in `IPNService.kt`, 1 in `App.kt` and the alarm receiver in the manifest. New code: about 120 lines, plus 18 for the screen.

**Phone check (S24 FE):** the app was killed twice from adb (`run-as dev.kemanda.tsfilter kill -9 <pid>`, like the low-memory killer's kill). Android didn't restart it either time. The alarm started it 48 and 18 seconds later, and the VPN, the tailnet and the session switch were all back a second after that.

- The wait depends on where the minute-long alarm cycle was at the moment of the kill, so expect anywhere from a few seconds to about 2 minutes.
- The logs show which start it was: `Start proc … for broadcast {…KemandaWatchdog}` and `KemandaWatchdog: VPN wasn't running, starting it`.
- After the first test, fourdee still showed offline about 2 minutes after the tailnet was back, and the owner toggled the connection off and on. The tailnet already answered pings by then, so fourdee was probably just slow to reconnect.

## Phone test (owner)

1. Download the APK from `http://<developer machine's tailnet IP>:8780/` (served by `serve.py`) while the official Tailscale app is still connected, because that address only works over the tailnet. Install it ("Kemanda TS").
2. In the official Tailscale app, disconnect. If it's set as the always-on VPN, turn that off under Settings → Connections → More connection settings → VPN.
3. Open "Kemanda TS", log in and connect. The phone joins the tailnet as a new machine.
4. Open "Kemanda filter" and check the "Done when" list:
   - A tailnet machine by name, for example over SSH.
   - youtube.com in Chrome and in Firefox, with the session off and then on.
   - With a video playing, switch the session off. The connection is cut, and buffered video may play on for a bit.
   - Speed (for example fast.com) and a day of normal use, then the same with the official app alone.
5. For encrypted DNS, run the [checklist in its findings](../../.plans/research/encrypted-dns/findings.md#phone-checklist-owner-galaxy-s24-fe).
6. Tap "Send report" after each test, with a short note. Reports go to this machine over the tailnet. Each report includes battery charge, the app's CPU time and the filter's counters.
