# Prototype: hard lock (device owner)

A throwaway app for the [hard-lock research item](../../.plans/research/hard-lock/README.md). "Kemanda Lock" becomes the phone's device owner and has one switch per hard-lock restriction. It locks the [Tailscale filter prototype](../tailscale-filter/README.md) ("Kemanda TS", `dev.kemanda.tsfilter`) as the always-on VPN.

Results are in [findings.md](../../.plans/research/hard-lock/findings.md).

## Ways out (check these before turning anything on)

- **In the app:** "Remove device owner" lifts every restriction, unpauses apps, then stops being device owner. It works offline. "Undo all, stay owner" does the same but stays device owner.
- **From a computer:** debug builds are test-only, so `adb shell dpm remove-active-admin dev.kemanda.lock/.LockAdmin` works.
- **Auto-undo:** "Auto-undo in 10 min" (or `--ei autoundo N`) lifts everything after N minutes, even if nobody can reach the screen. It survives a restart. Android may run it a few minutes late. Use it before blocking developer options, since that also turns adb off. Lifting that block turns adb back on.
- **Last resort:** a full wipe from recovery mode.

## Restrictions

| Switch | Android API |
|---|---|
| `vpn` | `setAlwaysOnVpnPackage(…, lockdown = true)` + `DISALLOW_CONFIG_VPN` |
| `vpnapp` | `setUninstallBlocked` + `setUserControlDisabledPackages` (no force stop or clear storage) |
| `safemode` | `DISALLOW_SAFE_BOOT` |
| `reset` | `DISALLOW_FACTORY_RESET` (recovery mode still works) |
| `time` | `setAutoTimePolicy` / `setAutoTimeZonePolicy` (Android 16+; `setAutoTimeEnabled` before) + `DISALLOW_CONFIG_DATE_TIME` |
| `dns` | `setGlobalPrivateDnsModeOpportunistic` ("Automatic") + `DISALLOW_CONFIG_PRIVATE_DNS` |
| `users` | `DISALLOW_ADD_USER`, `DISALLOW_ADD_MANAGED_PROFILE`, `no_add_clone_profile`, `DISALLOW_ADD_PRIVATE_PROFILE` |
| `debug` | `DISALLOW_DEBUGGING_FEATURES` (turns adb off) |
| Pause apps | `setPackagesSuspended`, with `setShortSupportMessage` for the dialog |

## Build and set up

```
./build.sh    # test-only debug APK in ~/.cache/kemanda/out/kemanda-lock.apk
```

Needs the Android SDK (platform 37) and JDK 17.

```
adb install -t ~/.cache/kemanda/out/kemanda-lock.apk
adb install ~/.cache/kemanda/out/kemanda-tsfilter.apk
adb shell dpm set-device-owner dev.kemanda.lock/.LockAdmin   # no accounts or extra users at this moment
```

## Driving it from adb

```
adb shell am broadcast -n dev.kemanda.lock/.AdbControl --es on vpn,vpnapp,safemode,reset,time,dns,users
adb shell am broadcast -n dev.kemanda.lock/.AdbControl --es pause com.android.chrome
adb shell am broadcast -n dev.kemanda.lock/.AdbControl --ei autoundo 10 --es on debug
adb shell am broadcast -n dev.kemanda.lock/.AdbControl --ez undo true      # or --ez remove true
adb logcat -s KemandaLock
```

Check the state with `adb shell dumpsys user` ("Effective restrictions") and `adb shell dumpsys device_policy`.

QR setup (step 4) is wired in (`GET_PROVISIONING_MODE` and `ADMIN_POLICY_COMPLIANCE` both answer at once) but not tried yet.
