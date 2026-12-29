# Hard lock on a real phone

## Why

The hard lock makes Kemanda the phone's "device owner". We need to know that everyday apps still work on a phone set up this way, and that the restrictions really hold.

**Status: done (2026-12-29).** The hard lock works, but it's set up from a computer, not by QR. Results in [findings.md](findings.md).

- **Setup (question 2):** from a computer, over USB or wireless debugging (`dpm set-device-owner`). There's no wipe, and the phone's accounts are removed for a moment and added back afterwards. The result is the same as a QR setup: Kemanda is the device owner and the phone is marked organization-owned. Google's QR setup refused Kemanda before installing it, because it only accepts device-management apps approved by Android Enterprise.
- **Everyday apps (question 1):** Play, Gmail, Maps and two Brazilian bank apps worked with the lock on. Tap-to-pay wasn't tested, since the A06 has no NFC and the owner skipped it.
- **Restrictions (question 4):** all held on the emulator and the A06, including Samsung's own ways around them (Secure Folder, Dual Messenger, Maintenance mode). Recovery-mode wipe still works.
- **Paused apps (question 5):** Android's own dialog ("Blocked by work policy", or "Action not allowed" on Samsung) with Kemanda's message. The title can't be changed, and there's no button to open Kemanda.
- **Android upgrade (question 6):** everything survived the A06's upgrade from Android 16 to 17.
- **Backup (question 3):** with QR out, restoring during setup no longer applies. But Android turns Google backup off under a device owner, so the real app must turn it back on.
- **Skipped by the owner:** a week of use, tap-to-pay, and the hands-on safe mode and "Reset all settings" checks.

Tests ran on the owner's spare Galaxy A06 5G and the Android 17 emulator, not the owner's daily phone.

## Testing safely

- The A06 can be wiped freely. Setting up with the QR code needs a factory reset, so it comes last.
- For day-to-day development, make Kemanda the device owner from a computer instead (`adb shell dpm set-device-owner`). That needs no reset, but the phone can't have any accounts at that moment. Add them afterwards.
- Development builds are marked test-only, so they can be removed from a computer (`dpm remove-active-admin`). Release builds can't. The prototype also has an in-app "remove" button and a timed auto-undo, so a bug can't lock the owner out.

## Questions

1. Do everyday apps keep working: banking apps, Google Play (sign-in with a personal account, installs, updates), Gmail, Maps, Calendar, and tap-to-pay?
2. QR setup: does tapping the welcome screen open the scanner, does the APK download from a GitHub release, and can a Google account be added afterwards?
3. Can the phone restore its apps and data from Google backup during that setup?
4. Do the restrictions hold: no uninstall, no safe mode, no reset from settings, no developer options, VPN always on and locked, date and time locked, Private DNS locked? A full wipe from recovery mode must still work, since it's the documented way out.
5. When the user opens a paused app, what do they see, and can the message point them to Kemanda to start a session?
6. Does the device owner survive Android system updates?

## Done when

- One full QR setup on the owner's phone, followed by a week of normal use with no broken essentials.
- Each restriction above checked by trying to get around it.

Closed without the QR setup, which Google blocks, and without the week of use, which the owner skipped. The computer setup was tested instead, on the A06, not the owner's phone.
