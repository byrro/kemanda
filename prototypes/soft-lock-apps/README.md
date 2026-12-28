# Prototype: covering distractions in the soft lock

A throwaway app for the [soft-lock-apps research item](../../.plans/research/soft-lock-apps/README.md). Results and the recommendation are in [findings.md](../../.plans/research/soft-lock-apps/findings.md).

- A foreground service polls "usage access" for the app in front, only while the screen is on. In the real app this loop lives in the VPN's service.
- Blocked apps: a built-in list of package names, the "game" category apps declare, and game engines (and game audio engines) found in the app's files.
- It sees only apps with a launcher icon (`<queries>` for the launcher intent), not every installed app.
- The cover is Kemanda's own screen, with an overlay ("display over other apps") as the fallback. Both offer a 5-minute session, "Go home" and "Not a distraction". While a cover is up, Kemanda holds audio focus, so videos and games go quiet.
- Turning off either permission is noticed at once, through an app-ops listener and a check on every poll. A high-priority "protection is off" notification appears and comes back every time the screen turns on.

## Layout

- `app/`: the Android app (Kotlin, no libraries). Package `dev.kemanda.softlock`, label "Kemanda SL", targets Android 17 (API 37).
  - `WatcherService.kt`: the polling loop, visibility tracking, cover decisions, permission and install listeners.
  - `Classifier.kt`: the known list, category and engine checks, cached per app version.
  - `Cover.kt`: the cover screen, the overlay and the audio-focus grab.
  - `MainActivity.kt`: permissions, watcher switch, cover mode, check interval, reports, app list (tap an app to fix a wrong match).
- `build.sh`: builds the APK in `~/.cache/kemanda/out/kemanda-softlock.apk` (outside Dropbox).
- `serve.py`: serves the APK over the tailnet and saves the reports the app sends (`~/.cache/kemanda/softlock-reports/`). Reports list the phone's apps, so they stay on that machine.
- `testtool/latency.sh`: opens an app N times from the home screen and summarizes how fast the cover came up (`analyze.py`).

## Build and run

```
./build.sh
python3 -I serve.py --bind <this machine's tailnet IP> --port 8781
```

Needs the Android SDK (platform 37) and JDK 17. Gradle downloads itself on the first run.

On the phone, open Kemanda SL, turn on "Usage access" and "Display over other apps" and allow notifications, then tap "Start watcher". With adb, the permissions can be granted directly:

```
adb shell appops set dev.kemanda.softlock GET_USAGE_STATS allow
adb shell appops set dev.kemanda.softlock SYSTEM_ALERT_WINDOW allow
adb shell pm grant --user 0 dev.kemanda.softlock android.permission.POST_NOTIFICATIONS
```

The main screen also takes adb extras for tests, e.g. `adb shell am start --user 0 -n dev.kemanda.softlock/.MainActivity --es mode AUTO --ei interval 500 --ez start true`. The list is at the top of `MainActivity.kt`.

## Cover modes

| Mode | What happens |
|---|---|
| Kemanda screen | Opens Kemanda's screen on top. The app goes to the background, so videos and offline games pause. |
| Overlay | Draws a window over everything. The app keeps running underneath, but audio focus silences most of them. |
| Screen + overlay fallback (default) | The screen, plus the overlay if the app is still visible a second later (pop-up window, picture-in-picture) or the screen didn't open within 3 s. |
