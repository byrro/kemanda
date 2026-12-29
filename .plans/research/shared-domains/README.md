# Shared servers

**Status: closed, not done (2026-12-28).** Not needed as research:

- Apps are blocked by which app they are, never by the servers they use. The hard lock pauses them, and the soft lock covers them and cuts that app's connections. So Instagram and WhatsApp sharing Meta's servers never comes into play.
- Only site rules (instagram.com, youtube.com) work by name, and those names are separate from WhatsApp's and Google's.
- The known-distractions list (package names plus main sites) is work for building the real app, not research.
- One beta check stays: a day with every distraction blocked while using WhatsApp and Google normally.
- The remaining edge cases moved to [Blocking edge cases](../blocking-edge-cases/README.md).

## Why

Big companies serve several apps from the same servers. Blocking Instagram by its servers could break WhatsApp, and blocking YouTube could break Google search, Maps or Drive. Essentials must never break.

## Ideas to check

- In browsers, block the distraction's main sites (instagram.com, youtube.com). Shared servers only send what the main page asks for, so blocking the front door may be enough.
- For apps, decide by which app is connecting, not by which server. The hard lock pauses the app. In the soft lock, the filter cuts that app's connections, whatever servers they go to.

## Questions

1. In Chrome and Firefox, is blocking only the main sites enough to stop Instagram, Facebook, TikTok, X and YouTube?
2. With those rules on, do WhatsApp, Messenger, Gmail, Maps, Drive and Google search work normally?
3. Embedded content: should a YouTube video embedded in a news site, or shown in Google results, be blocked outside a session? Proposal: yes.
4. How reliably can we tell which app opened a connection, so app rules don't spill over to other apps?
5. The known-distractions list (package names plus sites): where does it come from, who keeps it current, and how does it ship? Adding entries is stricter and applies right away. Removing one is a loosening, so it waits out the cooldown.

## How to test

On the owner's phone, with the prototype from [Tailscale and the filter](../tailscale-filter/README.md): block one distraction at a time and run a checklist of essential apps and sites.

## Done when

- A matrix of distractions and essentials, each marked "blocked" or "works", with no broken essentials.
- A first version of the known-distractions list covering the popular social networks.
