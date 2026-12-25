# Play Store and developer registration

## Why

Google decides how people can install Kemanda: from Google Play for the soft lock, and from an APK or QR code for the hard lock. We need to know the rules before building things that depend on them.

## Questions

Google Play:

1. VPN policy: which declaration does Play ask for, and does "blocking distractions" fit an allowed use? What do reviewers usually ask?
2. Other permissions for blocking apps (see [soft lock apps](../soft-lock-apps/README.md)):
   - "Display over other apps" and "usage access" are turned on by the user in Settings, and Play's policy pages have no declaration form for either. Do reviewers still push back on them?
   - Seeing every installed app is restricted on Play and needs a declaration. Seeing only apps with a launcher icon doesn't. Is that enough for us?
3. Does including Tailscale in the VPN raise any extra review questions?

Developer registration (outside the stores):

4. What does registering take: identity checks, fees, registering the app's package name and signing key?
5. Do QR installs during phone setup count as installs from outside the stores, and so need registration?
6. Do installs from a computer (adb) still work without it, for development?
7. What happens to people who build Kemanda from source, or to stores like F-Droid that sign apps with their own key?
8. Timeline: already in force in Brazil, Indonesia, Singapore and Thailand since September 30, 2026, and everywhere in 2027.

## How to research

Read Google's policies and developer docs, and the experience of similar apps such as other blockers and VPN-based firewalls.

## Done when

- A checklist of what to file with Google, and when.
- A clear answer on whether QR and source builds work without extra steps.
