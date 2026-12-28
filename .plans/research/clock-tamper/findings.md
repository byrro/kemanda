# Findings: clock changes in the soft lock

Tested on 2026-12-27 with the [prototype](../../../prototypes/clock/README.md) on emulators: Android 17 (API 37), Android 13 (API 33, the first with Android's network time) and Android 10 (API 29, the real app's minimum). **Closed on 2026-12-28.** The owner skipped the manual clock changes on the phone and trusts the emulator results. The prototype ran on the owner's S24 FE for about 10 hours, including a real restart (see [Phone results](#phone-results-2026-12-28)). The [checklist](#checklist-for-the-s24-fe) at the end is left for testing the real app.

## Short answer

**It works, and it's simple.** Kemanda keeps its own clock and never reads the phone's clock after the first run.

- **Kemanda's clock** is the last trusted time plus the time since boot, counted since then. The user can't change the time since boot. Days and sessions run only on this clock, so changing the phone's date, time or time zone doesn't move them.
- **The trusted time** comes from Android's network time (Android 13+), or else from the Date header of any HTTPS reply (all versions).
- **After a reboot** the time since boot starts again at zero. Kemanda carries on from the last time it saved (every few seconds), so its clock can be **behind** by however long the phone was off, never ahead. As soon as the phone is online, the network corrects it. So an offline reboot can't start a new day early, even if Kemanda was force-stopped and never saw the clock change.
- **Time zones:** decided to follow the phone's time zone, but a new day needs at least 20 hours since the last one started. Travel works as expected, and switching zones by hand gains at most a few hours. See [Time zones](#time-zones).
- **When the time can't be confirmed**, nothing is blocked. At most a new day starts a little late. See [What the user sees](#what-the-user-sees).

## Results

A "naive app" uses the phone's date for days and the phone's clock for the session timer. The prototype runs one alongside for comparison.

| Test (Android 17) | Naive app | Kemanda |
|---|---|---|
| Date one day forward | New day, fresh allowance | No change |
| Date two days back | New day. A 5-minute session shows 48 hours left | No change |
| Date five years forward | | No change. HTTPS stops working (certificates look expired), network time still works |
| Zone to UTC+14 at 22:31 São Paulo time | New day | New day 1.5 h early (allowed by the 20-hour rule). Switching back to São Paulo gave no second one at midnight |
| Zone to UTC+14 at 17:32 Los Angeles time | New day | No change. Next day not before 20:00 Los Angeles time |
| Date one day forward, airplane mode, reboot | New day | Same day, clock 3 s behind (6–7 s on Android 10 and 13). Corrected when back online |
| Force-stop Kemanda, date one day forward, wait 90 s, airplane mode, reboot | New day | Same day, clock 1 min 36 s behind. Corrected by +1:36 when back online |
| Reboot with network | | Confirmed at the first check after boot (25 s after power on) |

Android 13 gave the same results. Android 10 too, with HTTPS as the only source.

## Each piece, and the Android it needs

| Piece | Android | Result |
|---|---|---|
| Time since boot (`SystemClock.elapsedRealtime`) | All | Can't be changed, keeps counting in deep sleep, restarts at zero on reboot. The base of Kemanda's clock. |
| Boot counter (`Settings.Global.BOOT_COUNT`) | 7+ | Readable on 10, 13, 17 and the S24 FE. Needed to tell a reboot from an app restart: the time since boot alone can't, once the phone has been up longer than it was at the last save. |
| Notices of time and zone changes (`TIME_SET`, `TIMEZONE_CHANGED`) | All. Still allowed in the manifest after Android 8's limits | Arrived on 10, 13 and 17, and even started the app when its process was dead. Not delivered to a force-stopped app. **The design doesn't need them.** |
| Android's network time (`SystemClock.currentNetworkTimeClock`) | 13+ | Works on 13 and 17. Ignores manual changes. Keeps working with automatic date and time off, also after a reboot. After a reboot it's missing until the phone is online, then ready at once. The S24 FE has it. |
| HTTPS Date header | All | Works on 10, 13 and 17. One small request, 0.1–0.75 s, to the nearest second. Fails when the phone's clock is off by more than a certificate's lifetime (tested at five years; two days was fine). |
| GNSS time (`SystemClock.currentGnssTimeClock`) | 12+ | Unavailable on every emulator, but available on the S24 FE. Not needed: network time and HTTPS cover it. |

So Android 10–12 rely on HTTPS alone, and 13+ have both.

## Approach for the real app

1. **Kemanda's clock:** store an anchor: a trusted UTC time, the time since boot at that moment, and the boot counter. Now = anchor time + (time since boot − anchor's time since boot). About 60 lines of code in the prototype (`KClock.kt`).
2. **Save** Kemanda's time every minute or so, in the VPN service's loop. Any older save is still a safe lower bound, so a lost save doesn't matter.
3. **New boot** (boot counter changed): carry on from the last save plus the time since boot, marked unconfirmed.
4. **Confirm** at boot, when a network comes up, and every few hours (to correct drift): Android's network time on 13+; otherwise, or if it's missing, the Date header of an HTTPS reply. Any HTTPS call the app already makes will do (the AI provider, Tailscale's control server), plus a light request to a well-known host as a fallback.
5. **First run:** start from the phone's clock until confirmed. Installing from a store means the phone is online, so this lasts seconds.
6. **Days and sessions** use only Kemanda's clock. A session stores the moment it ends on that clock. Each date gives one allowance, and dates only move forward.

Not needed: watching the change notices, reading the "automatic date and time" setting, comparing the two clocks, or blocking anything while the time is unconfirmed.

## Decided (owner, 2026-12-28)

- Days follow the phone's time zone, with at least 20 hours between day starts.
- When the time can't be confirmed, nothing is blocked. After a restart without network, a quiet line says today's free minutes start once the phone is online.

## Time zones

Travel legitimately moves the start of a day, so the phone's time zone can't simply be ignored.

| Option | For the user | Switching zones by hand |
|---|---|---|
| Home time zone | The day starts at home's midnight wherever you are: at noon in Tokyo for a São Paulo home. Changing the home zone waits out the cooldown. One more setting to explain. | Does nothing |
| **[Recommended]** Phone's zone, with a 20-hour minimum | Travel just works. After a long trip east, a day or two start a few hours late (São Paulo to Tokyo: 08:00, then 04:00, then midnight again). No setting. | The next day comes at most 4 hours early per day, and about one allowance early in total, ever. Meanwhile every clock on the phone shows the wrong time. |
| Phone's zone only | Travel just works | Tomorrow's allowance at once, up to two in one evening |

Why the gain is bounded: each date gives one allowance and dates only move forward, and time zones span at most 26 hours. Going back home gives nothing back. Daylight saving days (23 hours) pass the 20-hour rule. The prototype implements the recommended option.

## What the user sees

With this design, "can't confirm the time" only happens after a reboot with no network. It means Kemanda's clock may be behind, never ahead, so there's nothing to defend against. Recommended:

- **Nothing**, almost always. Within one boot, Kemanda's clock is right without any network.
- **After an offline reboot**, only if the phone's date has moved past Kemanda's day: a quiet line on the allowance card, such as "Today's free minutes start once you're online. Kemanda couldn't check the time after the restart." Sessions and earned minutes work as usual.
- No warning when the phone's clock is wrong, no blocking, no nagging.

The stricter alternative, freezing the daily allowance while unconfirmed, isn't needed: the clock it would protect against can't run ahead.

## Known gaps

All fine under the project's best-effort rule (AGENTS.md):

- **Late day after an offline reboot.** The day can start late by however long the phone was off, until it's online. In the tests that was seconds. Overnight with a dead battery and no network, it could be hours. Never early.
- **Session across an offline reboot.** The session gets back the minutes the phone was off, until the network corrects the clock. The phone was off, so nobody was scrolling.
- **Hand zone switching.** At most 4 hours early per day and about one allowance in total, as above.
- **Android 10–12 with the phone's clock off by months.** HTTPS can't confirm, so after an offline reboot Kemanda stays behind until the user fixes the clock. Days only start later, so fixing the clock is in the user's own interest. If it ever matters: check certificates against Kemanda's clock instead of the phone's.
- **Force-stop.** A force-stopped app gets no notices, and the service stayed down after the reboot until the app was opened. For the clock that's harmless: it resumed behind, as in the table. That blocking stops while the app is stopped is the soft lock's known gap, as in the [soft-lock findings](../soft-lock-apps/findings.md).
- **Clearing Kemanda's data or reinstalling** starts the day over. That's the same kind of gap as uninstalling, which the soft lock allows by design. Leave the clock and day state out of Android backups, so a restore can't bring back an older day.

## Phone results (2026-12-28)

Kemanda Clock ran on the S24 FE (Android 17) from 00:03 to 09:47, with automatic date and time on, then was uninstalled. No clock changes by hand.

- **Confirmed at once** by network time and HTTPS. The boot counter and GNSS time are available too.
- **No drift:** checks every 30 minutes corrected nothing (under 1 s) over 6 hours.
- **A real restart:** the phone was off from about 05:52 to 09:12. Kemanda came back on its own (Samsung delivered the boot notice 91 s after power on), carried on 3 h 20 min behind, and network time corrected it by +3:20:17 at the first check. That's the "behind, never ahead" case on a real phone.

## Checklist for the S24 FE

For testing the real app. About 15 minutes. The agent installs the app over adb first, with your OK. Samsung's settings are under **Settings > General management > Date and time**. After each step, check the screen (or the agent reads the event log over adb).

1. Open Kemanda Clock, allow notifications, tap **Start service**. Expect "source network time, confirmed" and "boot #" with a number.
2. Tap **5-min session**. Turn off **Automatic date and time** and set the date to tomorrow. Expect: Kemanda's clock, day and session unchanged; only the "naive app" day goes up.
3. Set the time one hour back. Expect: the session keeps counting down; the naive timer shows about an hour more.
4. Turn off automatic time zone (if it's on) and pick **Kiribati, Line Islands** (UTC+14). Before 20:00 your time, expect no new day and "next" at 20:00 your time. After 20:00, expect a new day, and no second one after switching back to your zone. Switch back.
5. With the date still on tomorrow, turn on **airplane mode** (Wi-Fi off too) and restart the phone. Open Kemanda Clock after unlocking. Expect: "NOT CONFIRMED", Kemanda's clock a little behind the real time, same day, session still running (if not over yet). Also check that the notification came back on its own after the restart.
6. Turn airplane mode off. Expect within about 30 s: "confirmed by network time", with a correction about as long as the restart took.
7. Put the date, time and time zone settings back as they were (automatic date and time on). Restart once more with the network on: expect "confirmed" within seconds of unlocking.
8. Uninstall Kemanda Clock (or ask the agent).
