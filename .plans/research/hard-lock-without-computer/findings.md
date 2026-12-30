# Hard lock without a computer: findings

## Conclusion (closed 2026-12-29)

- **It works on the A06 (Android 17).** Kemanda paired with the phone's own Wireless debugging and ran `dpm set-device-owner` on itself. From typing the code to being device owner took 1 to 2 seconds. No computer sent anything to the phone.
- **Typing the code in the notification works on Samsung.** The pairing dialog stays open while the shade is pulled down and the code is typed into Kemanda's notification.
- **It needs a Wi-Fi network**, any one, even without internet. Phones with only mobile data can't do it without borrowing a Wi-Fi network (another phone's hotspot works).
- **A VPN doesn't get in the way.** Kemanda talks to the phone itself (127.0.0.1), which never goes through a VPN. It worked with a test VPN that drops all traffic.
- **Our own code, about 500 lines of Kotlin**, using only Android's built-in APIs. No usable library had a license we can take: the ready-made ones depend on GPL or LGPL code for one part.
- **It's much simpler than the computer route:** no computer, no cable, no adb to install, no commands to type. Accounts still have to be removed for a moment, as with a computer.
- **Google Play is the main risk.** Apps that pair with Wireless debugging (Shizuku) and apps that become device owner (Ice Box, Dhizuku) are on Play. But using it to block your own uninstall, reset and safe mode may be rejected. That's for the [Play Store item](../play-store-and-registration/README.md).
- **The owner ran it by hand on the A06** and found it smooth and fast, including typing the code in the pop-up notification. It wasn't timed, so the minutes below are an estimate. The steps are counted from the flow, and the seconds Kemanda itself takes were measured on the phone. In the earlier automated runs, the computer tapped the screen over adb, standing in for a person.

## Known blockers (looked up before testing)

| What | Verdict |
|---|---|
| Android 17's local network permission | Affects us. Finding the ports over mDNS needs "nearby devices" (`ACCESS_LOCAL_NETWORK`) for apps targeting 37. Connecting to 127.0.0.1 doesn't. |
| Android 17's loopback change | Not a blocker. It only blocks loopback between profiles. |
| ADB Wi-Fi 2.0 in Android 17 | Not a blocker. Wireless debugging now turns off on networks the user hasn't allowed, and turns itself back on when the phone rejoins an allowed one (seen on the A06). |
| Shizuku on Android 16 and 17, One UI 8.5 | Pairing still works ([Shizuku #2817](https://github.com/RikkaApps/Shizuku/issues/2817), [#2596](https://github.com/RikkaApps/Shizuku/issues/2596)). |
| Wi-Fi | Required: Settings turns Wireless debugging off without a Wi-Fi network ([source](https://android.googlesource.com/platform/packages/apps/Settings/+/refs/heads/main/src/com/android/settings/development/WirelessDebuggingEnabler.java)). Internet isn't needed. The phone's own hotspot doesn't count. |
| Pairing dialog closing | The dialog closes when Settings is paused, so the code goes in a notification or split screen. On the A06 the notification works. |
| Samsung Auto Blocker | Risk. On by default since One UI 6.1.1. It greys out USB debugging and may block Wireless debugging on some builds. It didn't stop the A06. Its "Maximum restrictions" says it blocks device admin apps, so likely blocks this. |
| Samsung Knox Guard | Only on phones financed through a seller or lender. Those block becoming device owner. The A06's Knox Guard client is inactive. |
| Secure Folder, Dual Messenger, private space | Blocker while present: they're extra users, and `dpm set-device-owner` refuses. Same as the computer route. |
| Android 17 December release | Minor: developer options are blocked during a phone call. |
| adbd limited to Wi-Fi (future) | Risk. After CVE-2026-0073, an adb maintainer suggested binding adbd to the Wi-Fi interface only ([issue](https://issuetracker.google.com/issues/526109803)). No decision yet. It would end connecting to 127.0.0.1, for Shizuku too. Connecting to the phone's own Wi-Fi address would be the fallback. adbd updates through Google Play system updates, so this could arrive without an Android upgrade. |

## Plan

1. Look up blockers (above). **Done.**
2. Prototype in [prototypes/hard-lock](../../../prototypes/hard-lock/README.md), extending Kemanda Lock. **Done.**
3. Test on the A06: pairing, device owner, a VPN, no "nearby devices" permission, typing the code in the notification. **Done**, with the screen driven from the computer.
4. The owner's run by hand. **Done:** smooth and fast, not timed.

## The prototype

Kemanda Lock got a "Set up without a computer" section. Start asks for notifications and nearby devices, starts a foreground service and opens the next Settings screen. The service:

- Watches developer options and Wireless debugging, and posts a notification at each step: "Developer options are on. Tap here to open them", then "Now tap Wireless debugging, then Pair device with pairing code".
- Finds the pairing and connect ports over mDNS (`_adb-tls-pairing._tcp`, `_adb-tls-connect._tcp`). It keeps only this phone's services by their address: the owner's S24 FE on the same Wi-Fi showed up and was ignored.
- When the pairing service appears, which is when the dialog opens, it pops up a notification with an "Enter code" reply field.
- Pairs, connects, runs `dpm set-device-owner`, then turns developer options and Wireless debugging off. If it fails, for example because of accounts, it lists the accounts and offers Retry. Pairing is kept, so Retry needs no new code.
- Without the nearby-devices permission, it scans the phone's own ports instead of using mDNS (below).

The adb part, written from AOSP's adb and BoringSSL (both Apache 2.0) as the spec:

| File | What |
|---|---|
| `adb/Spake2.kt` | BoringSSL's SPAKE2 on edwards25519, with plain `BigInteger` (157 lines) |
| `adb/AdbKey.kt` | RSA key in adb's format, self-signed certificate (124 lines) |
| `adb/AdbClient.kt` | Pairing, then adb's CNXN, STLS (TLS 1.3) and `shell:` (217 lines) |

TLS 1.3 and its key export come from Android itself (`SSLSockets.exportKeyingMaterial`, Android 12+). Unit tests check the curve math against an RFC 8032 test vector and that both SPAKE2 sides agree. The first try against the real phone worked.

## Results on the A06 (Android 17, One UI, 2026-12-29)

| Run | Ports found by | Code to device owner |
|---|---|---|
| 1 | mDNS | 2.1 s (pairing 0.9 s) |
| 2 | mDNS | 1.2 s |
| 3 | mDNS, test VPN dropping all traffic | 1.2 s |
| 4 | Port scan (no nearby-devices permission) | 20.8 s, before a fix |
| 5 | Port scan, code typed in the notification | 10.3 s (scan 9 s) |

- mDNS saw the pairing service within a second of the dialog opening.
- `dpm` answered "Success: Device owner set", and the phone showed `isOrganizationOwnedDevice=true`, as with the computer route.
- The device owner may turn Wireless debugging on and off itself (`setGlobalSetting(ADB_WIFI_ENABLED)` is allowed). Developer options have to go off through adb, before disconnecting.
- With the drop-all test VPN, Samsung disconnected the Wi-Fi about 50 s later ("Ready to connect when network quality improves"), probably judging it had no internet. Android then restarted Wireless debugging on a new port by itself. A real VPN passes traffic, so this is a test artifact, but the app should expect the port to change.
- Samsung's Wireless debugging screen showed the mobile data address (192.0.0.4) instead of the Wi-Fi one. It doesn't matter on the phone, which uses 127.0.0.1.
- `onEnabled` can't turn the backup service on yet ("Calling identity is not authorized"), as in the computer route. The real app should retry once it's device owner.

## Answers

1. **Does it work on the A06 on Android 17?** Yes. Pairing and `dpm set-device-owner` from Kemanda itself, five times.
2. **Can the user type the code without leaving the pairing screen?** Yes, in a notification's reply field. The owner tried it by hand on the A06: smooth and fast. With mDNS, it pops up by itself when the dialog opens. Without mDNS, the user pulls down the shade and expands Kemanda's notification. Split screen wasn't needed, so it wasn't tried.
3. **Does it need Wi-Fi?** Yes, any Wi-Fi network, even with no internet. The phone's own hotspot doesn't count. Phones with only mobile data can join another phone's hotspot for the setup. Not tested hands-on on the A06: turning Wi-Fi off also ends the computer's view of the phone.
4. **Does a VPN get in the way?** No. Tested with a VPN that drops everything, including Kemanda's own traffic. mDNS is handled by Android, and 127.0.0.1 never goes through a VPN.
5. **Steps and time:** see below. Much easier than the computer route.
6. **Which code can we use?** Our own, about 500 lines (above). Every ready-made option fails on license or scope:
   - **Shizuku** (Apache 2.0): an app, not a library. Its pairing uses BoringSSL through native code and hidden Android APIs.
   - **libadb-android** (GPL-3.0 or Apache 2.0) and **kadb** (Apache 2.0): each depends on a GPL or LGPL SPAKE2 port.
   - **AdbLib, tananaev/adblib** (BSD-3): only the old adb login over USB or plain TCP, no pairing.
   - **LADB**: BSD-3 plus a "no Play uploads" clause.
   - **Bouncy Castle** (MIT): no SPAKE2.
   - Our code needs Android 12 for the TLS key export. Android 11 has Wireless debugging too, but would need Conscrypt (Apache 2.0) for that one call.
7. **Does anything block it?**
   - **Samsung:** Auto Blocker may need turning off for the setup, and Maximum restrictions likely blocks it. Phones financed with Knox Guard can't become device owner by any route.
   - **Play Protect:** no warning on the A06 (test build installed from the computer).
   - **Google Play:** Shizuku-style apps and device-owner apps are on Play. But Play's Malware policy lists "apps that abuse features to prevent them from being uninstalled or stopped", and its Ransomware entry "leveraging device policy manager features and blocking removal by the user". A self-control app that blocks its own uninstall, reset and safe mode could be rejected or removed later. An always-available way out (the cooldown) and clear disclosure help. Play's scanner also flags code that accepts any TLS certificate, which this prototype does (below). Details go to the [Play Store item](../play-store-and-registration/README.md).

## Steps and time

From Kemanda installed to locked, for someone who has never opened developer options. Accounts come first, as with the computer route: remove them for a moment, add them back afterwards.

| # | Step | Taps |
|---|---|---|
| 1 | Open Kemanda, tap Start | 1 |
| 2 | Allow notifications, allow nearby devices | 2 |
| 3 | Kemanda opens About phone: tap Software information, then Build number 7 times (and the PIN, if there's a screen lock) | 8 |
| 4 | Tap Kemanda's notification: Developer options opens at Wireless debugging. Turn it on and allow this network | 3 |
| 5 | Tap the words "Wireless debugging", then "Pair device with pairing code" | 2 |
| 6 | Kemanda's notification pops up: tap Enter code, type 6 digits, send | 2 + typing |
| 7 | Wait about 2 seconds for "The hard lock is on" | 0 |

About 18 taps plus the code, every screen opened or announced by Kemanda. Estimated 2 to 4 minutes for a first-timer, against the measured seconds of machine time. Without the nearby-devices permission, step 2 has one tap less, but in step 6 the user pulls down the shade to find the notification, and the wait is about 10 seconds.

The computer route for comparison: a computer and cable, installing adb, the same developer options steps, USB debugging, accepting the computer's key, and typing two adb commands. Probably 10 to 20 minutes for someone who has never used a terminal, and many people stop at "install adb".

The accounts step is the same in both routes and likely the slowest: removing a Google account is quick, but adding it back may ask for passwords and two-factor codes.

## For the real app

- **Ports:** ask for nearby devices and use mDNS, which pops up the code field at the right moment. Fall back to scanning the phone's own ports if it's denied. adbd allows 20 pairing attempts, so a scan's stray connections are harmless. The nearby-devices prompt reads "find, connect to, and determine the relative position of nearby devices", which may worry people, so explain it first.
- **Certificates:** don't accept any certificate, which Play flags. Pairing is protected by the code. For connecting, remember the phone's certificate from the pairing session and accept only that one.
- **Accounts:** after pairing, list the accounts through adb (`dumpsys account`) and say which ones to remove, then Retry without a new code.
- **Wording:** localize the Settings names ("Build number" is "Número de compilação" on a Brazilian Samsung).
- **Afterwards:** turn developer options and Wireless debugging off, turn the backup service on, then the hard lock blocks debugging.
- **Watch for:** adbd being limited to Wi-Fi (fall back to the phone's Wi-Fi address), Samsung's Auto Blocker, and the port changing when Wi-Fi reconnects.
- **Not checked:** whether Android shows anything after days of a device owner set this way (an unverified Cisco Meraki page mentions a 7-day notice and reset). The A06 kept a computer-set device owner for over a day without one.
