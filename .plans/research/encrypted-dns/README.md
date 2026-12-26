# Encrypted DNS

**Status: emulator done, 2026-12-26.** In every browser's default setup, YouTube stays blocked. Forcing a provider fails closed, and nothing got through. Still to do: the [phone checklist](findings.md#phone-checklist-owner-galaxy-s24-fe), which also covers Samsung Internet and Edge. Results are in [findings.md](findings.md).

A small item.

## Why

Browsers can look up sites through their own encrypted DNS services, and Chrome and Firefox can switch this on by default. Android's Private DNS is a single toggle in Settings. If we ignore both, sites slip past the filter without the user even trying.

## Plan

Block the known encrypted DNS services, so browsers go back to using Kemanda's DNS. This only works with the full filter, which sees every connection (see [Tailscale and the filter](../tailscale-filter/README.md)).

## Questions

1. With those services blocked, do Chrome, Firefox, Samsung Internet, Brave and Edge go back to Kemanda's DNS cleanly, with no errors or broken pages?
2. Firefox checks a special site name before turning on its own encrypted DNS. If Kemanda answers "no", does it stay off?
3. Some browsers hide the site's name inside the connection itself (Encrypted Client Hello), using keys they get from DNS. If they use Kemanda's DNS, can we hold back those keys so the name stays visible?
4. Private DNS in the soft lock: if the user sets it, does the filter block it, and what does the user see? In the hard lock the setting is locked (see [Hard lock](../hard-lock/README.md)).
5. Where do we get the list of encrypted DNS services, and how do we keep it current?

## Done when

On the owner's phone, youtube.com stays blocked outside a session in each browser above, with its encrypted DNS setting on, and with Private DNS set.
