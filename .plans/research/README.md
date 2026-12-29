# Research

Things we have to try, measure or look up before we can commit to a design. Each item has its own folder with what we need to learn, how to test it, and when it's done.

Device tests run on the owner's Samsung Galaxy S24 FE, on Android 17. The spare Galaxy A06 5G (Android 16) is the hard-lock test phone and a second check for the soft lock.

## Items

- [Tailscale and the filter in one VPN](tailscale-filter/README.md): the prototype that decides the architecture. **Done 2026-12-26: it works.** Battery and speed are still to measure in the real app.
- [Blocking apps in the soft lock](soft-lock-apps/README.md): covering distractions and games as they open, including new installs. **Done 2026-12-27: it works.** Covered in under a second, about 24 CPU-seconds per screen-on hour. Samsung's battery saver and the A06 are still to check in the real app.
- [Shared servers](shared-domains/README.md): block Instagram without breaking WhatsApp, YouTube without breaking Google. **Closed, not done (2026-12-28):** apps are blocked by which app they are, not by server, so it isn't needed as research. The known-distractions list moves to building the real app.
- [Blocking edge cases](blocking-edge-cases/README.md): "Sign in with Facebook" inside other apps, YouTube videos embedded in other sites, and YouTube Music. **Done 2026-12-29:** Google sign-in works, Facebook sign-in needs a short session, embeds are blocked, and the YouTube Music app works (its site follows YouTube's sessions). Each distraction is blocked by app and by the sites people browse.
- [Encrypted DNS](encrypted-dns/README.md): browsers and Private DNS can't route around the filter. Small item. **Done 2026-12-27 (emulator and phone): nothing gets through, and forcing a provider fails closed.**
- [Hard lock on a real phone](hard-lock/README.md): everyday apps keep working with Kemanda as device owner. **Done 2026-12-29: it works, set up from a computer (USB or wireless debugging, no wipe).** Everyday apps, the restrictions and an Android upgrade all held on the A06. Google's QR setup refuses Kemanda, since only approved device-management apps get through. Android turns Google backup off under a device owner, so Kemanda must turn it back on.
- [Hard lock without a computer](hard-lock-without-computer/README.md): Kemanda sends the setup command to its own phone over wireless debugging, the way Shizuku does, so no computer is needed.
- [Reading text from book photos](book-photos/README.md): on the phone vs with a cloud AI. **Done 2026-12-29: the cloud reads the pages.** Open vision models on Tinfoil got 99% of the words right, against 96% for the best reader on the phone (ML Kit), with no clutter from the facing page. A page takes 2 to 5 s and costs under $0.001.
- [Play Store and developer registration](play-store-and-registration/README.md): what Google requires before people can install Kemanda.
- [Private backend](private-backend/README.md): the server and hosted AI can't read user data, like Signal. **Direction set 2026-12-29:** end-to-end encrypted sync and AI in a sealed enclave (Tinfoil), not a backend in each user's own cloud. Models, cost, sync and recovery are still open.
- [Clock changes](clock-tamper/README.md): changing the date or time can't reset daily budgets. **Done 2026-12-28 (soft lock):** Kemanda keeps its own clock, so clock and time-zone changes and offline reboots gain nothing meaningful. Days follow the phone's time zone with at least 20 hours between day starts. The hard lock part is in the hard-lock item.
