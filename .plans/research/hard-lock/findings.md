# Hard lock: findings

## Conclusion (closed 2026-12-29)

- **The hard lock works on a real Samsung phone**, set up from a computer over USB or wireless debugging. There's no wipe; the phone's accounts are removed for a moment. Everyday apps keep working, every restriction held, and it survived an Android 16 to 17 upgrade.
- **QR setup on a freshly reset phone isn't possible for Kemanda.** On Android 17, Google's Android Device Policy runs QR setup and refused it before installing anything, likely because of Google's allowlist of approved device-management apps. The computer route is less work for the user anyway, since nothing is wiped.
- **Requirements for the real app:**
  - Turn Google backup back on (`setBackupServiceEnabled`).
  - Write a general message for the blocked dialog, since one message serves every block.
  - Keep its own way out working without a network.
- **Not tested:** a setup that needs no computer, with the phone sending the command to itself over its own wireless debugging, like Shizuku. If it works, users wouldn't need a computer. It's now its own item: [Hard lock without a computer](../hard-lock-without-computer/README.md).

## Plan

The test phone is the owner's spare Galaxy A06 5G (Android 16, maybe 17 later), not the daily S24 FE. It can be wiped freely, so no accounts have to be removed from the daily phone. The spare S20 FE (Android 13, last patch Oct 2025) is a fallback, for example for tap-to-pay if the A06 has no NFC.

1. **Prototype** ([prototypes/hard-lock](../../../prototypes/hard-lock/README.md)): "Kemanda Lock", a minimal device owner app with one switch per restriction, app pausing and three ways out. It locks the Tailscale filter prototype as the always-on VPN. **Done.**
2. **Emulator, Android 17:** every restriction, each tried from the shell and the Settings screens. **Done 2026-12-28**, results below.
3. **A06 from a computer (no QR):** factory reset, skip all accounts, `dpm set-device-owner`, then add the Google and Samsung accounts. Everyday apps for a few days, and each restriction tried from the phone itself, including Samsung's own ways around it (checklist below). Then upgrade to Android 17 with the lock on (question 6).
4. **A06 by QR:** reset again, QR setup, restore from Google backup, and the Brazil registration check. Probably needs a build that isn't test-only (Android normally refuses test-only APKs outside adb; to confirm) and the APK at a public link, which needs the owner's OK. **Done 2026-12-29: blocked by Google** (below). The test pre-release was deleted afterwards.

## Emulator results (Android 17, x86_64), 2026-12-28

Clean emulator with no accounts, Kemanda Lock as device owner, Kemanda TS as the always-on VPN.

| Check | Result |
|---|---|
| Remove from a computer (`dpm remove-active-admin`, test-only build) | Works |
| "Remove device owner" button, offline, everything on | Works. Restrictions, paused apps and the VPN lock are all gone, and the internet works again. |
| Auto-undo (2 min) with adb blocked | adb cut at once. Everything was lifted after 3.5 min, and adb came back by itself. |
| Uninstall or disable Kemanda Lock | Refused (adb and Settings) |
| Uninstall, disable, force-stop or clear storage of Kemanda TS | Refused (adb and Settings) |
| Always-on VPN | Starts by itself, also after a restart. Lockdown on. The VPN settings screen is blocked. YouTube still blocked by the filter. |
| Safe mode | Asked for safe mode on the next start (`persist.sys.safemode=1`, as the power menu does). The phone started normally. |
| Reset from Settings | "Erase all data" greyed out, "Controlled by admin" |
| Date and time | Automatic date, time and time zone on and greyed out. `settings put` and `time_detector` have no effect. |
| Private DNS | Stays on "Automatic". The setting is blocked. |
| Add user or guest | Greyed out. `pm create-user` refused. |
| Work profile, app clones, private space | Blocked by Android itself for any device owner, even with Kemanda's switch off |
| Restart | Device owner, restrictions and VPN lock all kept |
| Paused app (Chrome) | System dialog: lock icon, "Blocked by work policy", Kemanda's message, and a Close button |

Not checked on the emulator: the power menu itself (long-press opens the assistant on Android 17), what the developer options screen shows while blocked, and recovery mode.

### Notes for the real app

- **The dialog wording is fixed.** Android titles it "Blocked by work policy", and there's no button to open Kemanda. Kemanda's one message is shown for every block: paused apps, VPN settings, Private DNS, reset, force stop. So it has to be general, for example "Locked by Kemanda. Open Kemanda to start a session or change your rules."
- **Profiles come blocked.** Work profiles, app clones and private space are off for any device owner, so apps can't hide there from pausing. Samsung's Secure Folder and Dual Messenger still need checking on the A06.
- **The VPN app can't be paused.** Android refuses to suspend the always-on VPN app ("protected package"). That's fine, since in the real app the VPN is Kemanda itself.
- **`clearDeviceOwnerApp` still works on Android 17**, even though it's deprecated. The real app needs its own way out for the cooldown, so this matters.
- **Turning adb back on:** lifting the debugging block doesn't turn adb back on by itself. A device owner can turn it back on with `setGlobalSetting(ADB_ENABLED, "1")`.

## A06 progress (step 3)

Galaxy A06 5G (SM-A066M), Android 16, One UI build A066MUBS9CZI1, security patch 2026-09-05. **No NFC**, so tap-to-pay needs the S20 FE.

- 2026-12-28: factory reset, no accounts, paired over wireless debugging with a QR code served on the tailnet. `dpm set-device-owner` worked. Both ways out work here too: `dpm remove-active-admin` and the in-app remove.
- Lifting the debugging block used to rewrite the adb setting even when adb was already on. That restarted adb and dropped the wireless connection. It's fixed: the setting is now written only when adb is off.
- Everything on except the debugging block, with YouTube paused: the VPN comes up locked, sites load and YouTube is blocked. Same effective restrictions as on the emulator.
- The owner added Google, Samsung and Wise accounts. Play installs and two bank apps worked. But at 18:41 the device owner was gone. A prototype bug caused it, not Android: the screen took adb commands as extras on its starting intent. When Android recreated it (the A06 has 4 GB and was busy installing apps), it replayed the 18:14 "remove" test command. The fix: adb commands now go to a receiver that only the adb shell can reach (it requires the DUMP permission). It's unclear how much of the app test ran with the lock on, so it has to be redone.
- Redone the same evening. The owner removed the accounts, `dpm set-device-owner` worked again, and everything was turned back on. A watcher on the computer logged the lock state every minute: device owner, all 9 restrictions and the VPN stayed on the whole time. With the lock on, the owner added the Google and Samsung accounts back. Play (install and updates), Gmail, Maps and two Brazilian bank apps all worked normally. YouTube showed the "blocked" dialog, and youtube.com didn't load.

### Android upgrade with the lock on (question 6), 2026-12-29

The owner upgraded the A06 from Android 16 (A066MUBS9CZI1, patch 2026-09-05) to Android 17 (A066MUBSADZK2, patch 2026-11-05) through Samsung's normal Software update, with everything on. Samsung's updater wasn't blocked by the locked VPN. After the upgrade, everything was still in place:

- Kemanda Lock was still the device owner.
- All 9 restrictions were still in effect.
- Kemanda TS came back up as the locked always-on VPN, and the filter still blocked YouTube.
- YouTube was still paused.
- Automatic time and Private DNS on "Automatic" were still set.

Note: with the VPN on, the Wireless debugging screen shows the VPN's address (10.233.233.2), not the phone's Wi-Fi address. Connect to the Wi-Fi address instead.

### Google backup is off under a device owner (important for the real app)

Android turns its backup service off when a device owner is set ("Backup Manager is not activated for user 0"). So the A06 hadn't backed up anything to Google since it was locked, and the owner got no warning. The device owner can turn it back on with `setBackupServiceEnabled(admin, true)`. The prototype now does this during setup (`onEnabled` and the QR policy-compliance step) and from adb (`--ez backup true`).

After that, the backup setting itself was still off. `bmgr enable true` turned it on, but `bmgr backupnow --all` failed with "Transport error" until the owner set up backup in Settings. **The real Kemanda must turn the backup service on at setup**, or hard-lock users silently lose their Google backups.

### QR setup fails (A06, Android 17), 2026-12-29

Before the QR test, with the lock fully on, `adb reboot recovery` worked, and so did the recovery-mode factory reset. That's the documented way out.

QR payload: the signature checksum and the download link are in `build.sh`. The APK was a non-test-only build from the GitHub pre-release `hardlock-qr-test-1`, and the checksum and download were verified from the computer. The QR scan started setup, then loaded for about 20 minutes and ended with "Algo deu errado. Se tiver alguma dúvida, entre em contato com o administrador de TI" ("Something went wrong…").

What the logs showed, after the owner finished setup without the lock:

- On Android 17, the QR flow hands setup to Google's **Android Device Policy** (`com.google.android.apps.work.clouddpc`). Google Play services installs it as the device-policy-management role holder (`DevicePolicyManagementRoleHolderInstallActivity`), and it runs the provisioning (`PreProvisioningOrchestratorActivity`).
- It ended in its own `TerminalProvisioningErrorActivity`, and ManagedProvisioning logged "Role holder returned result code 0".
- **Kemanda Lock was never installed.** There was no install session and no developer-verification call for it, so Brazil's registration rule wasn't reached. Its detailed log had already rotated out.

The likely cause is Google's DPC allowlist ([help page](https://support.google.com/work/android/answer/16694822)): "Only DPCs verified and approved by Android Enterprise are permitted to install apps during enterprise device enrollment provisioning". For custom DPCs it says to "ensure it has completed the Android verification process". Others report the same since about September 2026:

- [TestDPC blocked during QR setup](https://github.com/googlesamples/android-testdpc/issues/283), the same generic "Something went wrong" screen after an "App blocked to protect your device" dialog.
- [Custom DPCs failing on Samsung One UI 8 and Android 17](https://github.com/bokiko/acurast-onboarding-fixes/pull/5).

The redirect on GitHub release links isn't fully ruled out.

**Meaning for the product:** the QR route probably needs Android Enterprise approval, which a self-control app may not get. The computer route (`dpm set-device-owner`) works.

### Samsung's own ways around it (A06, from the computer, everything on)

| Tried | Result |
|---|---|
| Secure Folder | "Security policy prevents the installation of Secure Folder." |
| Dual Messenger (second copy of Facebook) | Its screen opens and asks to install. Then the switch stays off and no second copy appears. |
| Maintenance mode (switches to a separate user) | Greyed out |
| Factory data reset (General management → Reset) | "Action not allowed" |
| VPN settings, Private DNS | "Action not allowed" |
| Date and time | Automatic date, time and time zone on and greyed out, "Controlled by admin" |
| Kemanda TS: Uninstall, Force stop | "Action not allowed" |
| Kemanda TS: Clear data | Samsung shows the confirmation, then "Unable to delete data for app." The VPN keeps running. |
| Kemanda TS: battery limits | Stuck on "Unrestricted". "Optimized" and "Restricted" greyed out. |
| Kemanda Lock: Uninstall, Force stop, Clear data | Greyed out or does nothing |
| Reset all settings | Asks for the screen-lock PIN, so the owner has to test it |

The owner skipped the remaining hands-on checks: safe mode from the power menu and at startup (refused on the emulator) and "Reset all settings". They were satisfied with the results above (2026-12-28).

On Samsung, the blocked dialog is titled "Action not allowed" instead of "Blocked by work policy". It shows Kemanda's message the same way.

## A06 checklist (step 3)

Ways out to try from the phone itself, with everything on:

- Power menu: long-press "Power off" for safe mode. Hold volume down while starting.
- Settings → General management → Reset: factory reset, and "Reset all settings".
- Samsung extras: Secure Folder, Dual Messenger, Maintenance mode (it switches to a separate user), Kids mode, Samsung's app info screens and its "Device care" force stop.
- Developer options while blocked: hidden, or shown but off?
- Date and time, Private DNS, VPN settings, and the always-on VPN after a restart.
- Recovery mode wipe: confirmed only at the end of the A06 tests, since it ends them.

Everyday apps, a few days with the VPN locked on: banking apps (before and after, since some refuse a VPN), Google Play (sign-in, installs, updates), Gmail, Maps, Calendar, WhatsApp, tap-to-pay if the A06 has NFC.
