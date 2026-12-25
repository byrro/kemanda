# Hard lock on a real phone

## Why

The hard lock makes Kemanda the phone's "device owner". We need to know that everyday apps still work on a phone set up this way, and that the restrictions really hold.

Tests run only on the owner's phone.

## Testing safely on a daily phone

- Setting up with the QR code needs a factory reset. Back up first, and do it once, near the end.
- For day-to-day development, make Kemanda the device owner from a computer instead (`adb shell dpm set-device-owner`). That needs no reset, only removing the phone's accounts for a moment and adding them back afterwards.
- Development builds are marked test-only, so they can be removed from a computer (`dpm remove-active-admin`). Release builds can't. That way a bug can't lock the owner out of their own phone.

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
