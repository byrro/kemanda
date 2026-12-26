# Research

Things we have to try, measure or look up before we can commit to a design. Each item has its own folder with what we need to learn, how to test it, and when it's done.

All device tests run on one phone: the owner's Samsung Galaxy S24 FE, on Android 17.

## Items

- [Tailscale and the filter in one VPN](tailscale-filter/README.md): the prototype that decides the architecture. **Done 2026-12-26: it works.** Battery and speed are still to measure in the real app.
- [Blocking apps in the soft lock](soft-lock-apps/README.md): covering distractions and games as they open, including new installs.
- [Shared servers](shared-domains/README.md): block Instagram without breaking WhatsApp, YouTube without breaking Google.
- [Encrypted DNS](encrypted-dns/README.md): browsers and Private DNS can't route around the filter. Small item. **Emulator done 2026-12-26: nothing gets through, and forcing a provider fails closed.** The phone checklist is still to run.
- [Hard lock on a real phone](hard-lock/README.md): everyday apps keep working with Kemanda as device owner.
- [Reading text from book photos](book-photos/README.md): on the phone vs with a cloud AI.
- [Play Store and developer registration](play-store-and-registration/README.md): what Google requires before people can install Kemanda.
- [Clock changes](clock-tamper/README.md): changing the date or time can't reset daily budgets.
