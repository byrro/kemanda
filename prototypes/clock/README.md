# Prototype: clock changes can't earn extra time

A throwaway app for the [clock-tamper research item](../../.plans/research/clock-tamper/README.md). Results and the recommendation are in [findings.md](../../.plans/research/clock-tamper/findings.md).

- **Kemanda's own clock** (`KClock.kt`): a trusted UTC time plus the time since boot counted since then. After the first run it never reads the phone's clock. After a reboot it resumes from its last save, so it can run behind until confirmed, never ahead.
- **Trusted time** (`Sources.kt`): Android's network time (Android 13+), else the Date header of an HTTPS reply. GNSS time is read only for the report.
- **Day counter** (`Days.kt`): a 30-minute daily allowance. A new day starts at midnight in the phone's time zone, if the date is later and at least 20 hours have passed since the last day started. It also counts the days a naive app would see and shows the date in the home zone.
- **Session timer** (`Session.kt`): ends at a moment on Kemanda's clock. A naive timer on the phone's clock runs alongside for comparison.
- **Service** (`ClockService.kt`): stands in for the real app's VPN service. Every 5 s it saves the clock and ticks the day and the session; it confirms the time at start, when a network comes up, every 30 s while unconfirmed and every 30 min after.
- **Receivers** (`Receivers.kt`): boot, and Android's notices of time and time zone changes (logged only).
- **Screen** (`MainActivity.kt`, `Status.kt`): what the phone says, what Kemanda thinks, each source, the day and the session, and the last events.

Package `dev.kemanda.clock`, label "Kemanda Clock", min Android 10 (API 29), targets Android 17 (API 37). Kotlin, no libraries.

## Build and run

```
./build.sh                         # APK in ~/.cache/kemanda/out/kemanda-clock.apk
adb install -r ~/.cache/kemanda/out/kemanda-clock.apk
adb shell pm grant dev.kemanda.clock android.permission.POST_NOTIFICATIONS
adb shell am start -n dev.kemanda.clock/.MainActivity --ez start true
```

Needs the Android SDK (platform 37) and JDK 17.

## Tests over adb

`testtool/ctl.sh` drives the prototype and the time settings on an emulator (`S=emulator-5560` by default): `status`, `events`, `shift <seconds>`, `zone <Olson id>`, `auto on|off`, `airplane on|off`, `reboot`, `app <extras>`. Setting the time needs root, so it only works on emulator images that allow `adb root`. The status and event log are in the app's files (`run-as dev.kemanda.clock cat files/status.txt`, `files/events.log`).
