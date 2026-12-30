# Play Store and developer registration

**Status: deferred (2026-12-29).** The owner isn't sure Kemanda will ship on Google Play, so questions 1 to 4 wait for that decision. Developer registration isn't needed today (updated 2026-12-30). Installs with adb, from a computer or over wireless debugging, never need it, and they worked unregistered on both test phones. The rule in force since September 30, 2026 only covers installs from participating stores. An APK downloaded on the phone isn't covered "yet" in Google's words. Revisit if Google widens the rule in 2027. What's known so far is in [Notes so far](#notes-so-far).

## Why

Google decides how people can install Kemanda: from Google Play for the soft lock, and for the hard lock either Play or an APK downloaded on the phone, since the hard lock is now set up from the phone itself (a computer remains the fallback). We need to know the rules before building things that depend on them.

## Questions

Google Play:

1. VPN policy: which declaration does Play ask for, and does "blocking distractions" fit an allowed use? What do reviewers usually ask?
2. Other permissions for blocking apps (see [soft lock apps](../soft-lock-apps/README.md)):
   - "Display over other apps" and "usage access" are turned on by the user in Settings, and Play's policy pages have no declaration form for either. Do reviewers still push back on them?
   - Seeing every installed app is restricted on Play and needs a declaration. Seeing only apps with a launcher icon doesn't. Is that enough for us?
3. Does including Tailscale in the VPN raise any extra review questions?
4. Can the Play build offer the hard lock? Kemanda can now set it up from the phone itself ([findings](../hard-lock-without-computer/findings.md)). Apps that pair with Wireless debugging (Shizuku) and apps that become device owner (Ice Box, Dhizuku) are on Play. But Play's Malware policy names "apps that abuse features to prevent them from being uninstalled or stopped" and "leveraging device policy manager features and blocking removal by the user". Does an opt-in lock with a cooldown way out pass review?

Developer registration (outside the stores):

5. What does registering take: identity checks, fees, registering the app's package name and signing key?
6. ~~Do QR installs during phone setup count as installs from outside the stores, and so need registration?~~ Moot. Google's QR setup refused Kemanda before installing it: only DPCs approved by Android Enterprise get through ([hard lock findings](../hard-lock/findings.md)). The hard lock installs from a computer instead.
7. Do installs with adb (from a computer or over wireless debugging) still work without it? Yes, always. Google: "Apps installed using ADB won't require verification" ([FAQ](https://developer.android.com/developer-verification/guides/faq)). Unregistered builds installed this way on the A06 in Brazil (Android 16 and 17) and on the S24 FE (December 2026).
8. What happens to people who build Kemanda from source, or to stores like F-Droid that sign apps with their own key?
9. Timeline: in force in Brazil, Indonesia, Singapore and Thailand since September 30, 2026, but only for installs from participating stores. Google's FAQ: the deadline "only applies to the specific participating stores", and for sideloaded apps the rules "won't apply to your app yet" ([FAQ](https://developer.android.com/developer-verification/guides/faq)). Everywhere in 2027, with the scope for APKs downloaded on the phone not announced.
10. If Google does extend it to APKs downloaded on the phone, people can still install and update unregistered apps through the "advanced flow". It's a one-time setup in developer options with a restart and a one-day wait, and updates fail if it's turned off later ([FAQ](https://developer.android.com/developer-verification/guides/faq)). A free "limited distribution" account covers up to 50 devices.

## How to research

Read Google's policies and developer docs, and the experience of similar apps such as other blockers and VPN-based firewalls.

## Done when

- A checklist of what to file with Google, and when.
- A clear answer on whether source builds work without extra steps. (QR is answered: it's blocked.)

## Notes so far

Read on 2026-12-26 from Google's help pages, which show no update date.

- A business (organization) Play account skips the closed test with 12 testers for 14 days. That rule covers personal accounts created after November 13, 2023 ([Google](https://support.google.com/googleplay/android-developer/answer/14151465)). This is read from the rule's scope. Google doesn't state an exemption outright.
- An organization account needs a D-U-N-S number from Dun & Bradstreet. It's free and can take up to 30 days. Request one at [dnb.com](https://www.dnb.com/duns/get-a-duns.html), or check for an existing one at [service.dnb.com](https://service.dnb.com/). The legal name and address must match in Dun & Bradstreet, the Google payments profile and the Play account. The account also needs a business website and phone ([Google](https://support.google.com/googleplay/android-developer/answer/13628312)).
