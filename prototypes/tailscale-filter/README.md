# Prototype: Tailscale and the filter in one VPN

A throwaway app for the [tailscale-filter research item](../../.plans/research/tailscale-filter/README.md). It's Tailscale's Android app with Kemanda's filter built in:

- All traffic goes through the VPN.
- Tailnet traffic goes to Tailscale unchanged.
- Everything else goes through Kemanda's filter. YouTube is blocked unless the "YouTube session" switch is on.

The design is in [findings.md](../../.plans/research/tailscale-filter/findings.md).

## Layout

- `tailscale-android/`: [tailscale/tailscale-android](https://github.com/tailscale/tailscale-android) at `e2465cc` (BSD-3). It was imported unmodified in commit `9514fb0`, so `git diff 9514fb0 -- tailscale-android` shows exactly what Kemanda changes.
  - `kemanda/filter/` (new, Go): the splitter, the gVisor forwarder, DNS and TLS site-name checks, the connection list and the session switch.
  - `libtailscale/kemanda.go` (new): wires the filter in and exports the switch to Kotlin.
  - `KemandaActivity.kt` (new): the "Kemanda filter" screen with the switch, live counters and buttons to start or stop the VPN and send a report.
- `build.sh`: builds the APK in `~/.cache/kemanda/` (outside Dropbox).
- `serve.py`: serves the APK over the tailnet and saves the reports the app sends.
- `testtool/`: `ktest`, a command-line client for checking blocking, speed and connection cuts from `adb shell`.

## Changes to Tailscale's code

- Tailscale's Go core: no changes.
- Upstream files: about 105 lines changed across 7 files:
  - `libtailscale/net.go` and `backend.go`: route all traffic, keep the VPN up while Tailscale is off, put the filter in front.
  - `interfaces.go`: one new callback, which app owns a connection.
  - `App.kt`: that callback, plus one per-socket debug log removed.
  - Manifest, Gradle and strings: own app ID and name, so it installs next to the official app.
- New code: about 1,170 lines in the filter, 80 lines of glue and 190 lines for the screen.

## Build

```
./build.sh            # Go library and app, for the phone (arm64) and the emulator (x86_64)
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

## Phone test (owner)

1. Download the APK from `http://<developer machine's tailnet IP>:8780/` (served by `serve.py`) while the official Tailscale app is still connected, because that address only works over the tailnet. Install it ("Kemanda TS").
2. In the official Tailscale app, disconnect. If it's set as the always-on VPN, turn that off under Settings → Connections → More connection settings → VPN.
3. Open "Kemanda TS", log in and connect. The phone joins the tailnet as a new machine.
4. Open "Kemanda filter" and check the "Done when" list:
   - A tailnet machine by name, for example over SSH.
   - youtube.com in Chrome and in Firefox, with the session off and then on.
   - With a video playing, switch the session off. The connection is cut, and buffered video may play on for a bit.
   - Speed (for example fast.com) and a day of normal use, then the same with the official app alone.
5. Tap "Send report" after each test, with a short note. Reports go to this machine over the tailnet. Each report includes battery charge, the app's CPU time and the filter's counters.
