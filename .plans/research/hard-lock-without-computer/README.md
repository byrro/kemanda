# Hard lock without a computer

**Status:** not started (opened 2026-12-29).

## Why

Today the hard lock is set up from a computer, over USB or wireless debugging (see [Hard lock on a real phone](../hard-lock/README.md)). Many people don't have a computer at hand, and fewer will install adb. If Kemanda could send the setup command to its own phone, the way Shizuku does, the hard lock would need nothing but the phone.

## Idea

Since Android 11, phones can be debugged over Wi-Fi, with no cable. An app on the phone can pair with the phone's own wireless debugging and act like a computer running adb. Shizuku works this way. Kemanda would:

1. Walk the user through turning on developer options and wireless debugging.
2. Pair with it. The pairing code stops working as soon as the user leaves the pairing screen, so the user types it into a reply field in Kemanda's notification, as Shizuku does.
3. Run `dpm set-device-owner` on itself.
4. Turn wireless debugging and developer options back off. From then on, the hard lock blocks them.

As with the computer setup, the phone's accounts are removed for a moment and added back afterwards.

## Questions

1. Does it work on the A06 on Android 17: pairing with its own wireless debugging, then `dpm set-device-owner`, with no computer involved?
2. Can the user type the pairing code without leaving the pairing screen, through a notification reply or split screen?
3. Does it need Wi-Fi? Wireless debugging only turns on while connected to Wi-Fi. Is there a way for a phone that only has mobile data?
4. Does a VPN get in the way, Kemanda's own or another one? On the A06, the debugging screen showed the VPN's address, and a computer had to use the Wi-Fi address instead.
5. How many steps and how much time does it take someone who has never opened developer options, from install to locked? Is it easier than the computer setup?
6. Which code can we use for adb pairing and connecting? Apache 2.0 and BSD-3 code is fine, GPL code isn't. Is writing our own small version realistic?
7. Does anything block it: Samsung (Knox), Play Protect, or Google Play's policies for an app that does this? This overlaps with [Play Store and developer registration](../play-store-and-registration/README.md).

## Testing safely

- Use the spare A06 (Android 17), not the owner's daily phone. Its accounts can be removed for a moment. Ask before wiping it.
- Start from the hard-lock prototype ([prototypes/hard-lock](../../../prototypes/hard-lock/README.md)). Its development build can still be removed from a computer, and it has an in-app remove button and a timed auto-undo.

## Done when

On the A06, with no computer involved, Kemanda makes itself the device owner, and the steps are simple enough for someone who has never used developer options. Or we know why it can't work.
