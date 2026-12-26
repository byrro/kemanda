# Tailscale and the filter in one VPN

**Status: done, 2026-12-26.** The design works: build Kemanda on it. Battery and speed weren't measured (owner's choice), so measure them in the real app. Results: [findings.md](findings.md) and the [prototype](../../../prototypes/tailscale-filter/README.md).

## Why

Android runs one VPN at a time. Kemanda's VPN has to filter sites and apps and also keep the user's tailnet working. If this doesn't work, the plan changes, so it comes before anything else.

## What we know

- Tailscale's Android app is a thin layer over its Go core, and both are open source (BSD-3).
- Tailscale's VPN only carries tailnet traffic. Everything else goes straight to the internet and never passes through it.
- To filter, Kemanda's VPN must carry all traffic: tailnet traffic goes to Tailscale, and everything else is checked and then sent to the internet by Kemanda itself.
- Tailscale's Go core already includes a network stack that runs inside the app (gVisor's). It may be able to do the forwarding for us.

Design: the full filter, where all traffic goes through the VPN. A lighter mode that only filters DNS lookups would use less battery, but it can't stop a video that's already playing when a session ends. It's postponed to a later version.

## Questions

1. Can we build Tailscale's Go core into our app and run it inside our own VPN?
2. Can that same VPN forward non-tailnet traffic to the internet? Can Tailscale's built-in network stack do it, or do we need our own?
3. For each connection, can we tell which site it's for (from the DNS lookup or the site name the browser sends) and which app opened it?
4. When a session ends, can we cut its open connections right away, so a playing video stops?
5. Does Tailscale's sign-in (it opens a browser) work while the filter is on?
6. Do tailnet features keep working: MagicDNS names, subnet routes, exit nodes? With an exit node on, internet traffic goes through the tailnet, and the filter must still apply.
7. How does it get along with the official Tailscale app? We expect the user has to turn it off, and the phone shows up as a new machine in the tailnet.
8. How much do we change in Tailscale's code, and how much work is each upstream update?
9. Battery and speed compared with the official Tailscale app alone.

## How to test

A throwaway prototype app on the owner's phone: Tailscale's Go core, a VPN that carries all traffic, and a hardcoded rule that blocks youtube.com unless a "session" toggle is on.

During the tests, the official Tailscale app stays off. The prototype is the phone's only VPN and tailnet client, as in the finished app, and it joins the tailnet as a new machine. The official app runs on its own only for the battery and speed baseline.

References: Tailscale's Android app ([tailscale/tailscale-android](https://github.com/tailscale/tailscale-android)) and Go core ([tailscale/tailscale](https://github.com/tailscale/tailscale)). RethinkDNS is an open-source Android firewall built on a VPN, useful for the forwarding part. Check its license before copying anything.

## Done when

- [x] Tailnet machines are reachable by name (for example over SSH) with the filter on.
- [x] youtube.com is blocked in Chrome and Firefox outside a session and works inside one.
- [x] youtube.com connections are cut when the session ends. Buffered video may play on for a few minutes, and that's fine.
- [ ] Day-to-day browsing speed and battery are close to the official Tailscale app's. Skipped by the owner; moved to the real app.
- [x] We have a rough estimate of the upkeep for each upstream update.
