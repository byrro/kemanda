# Clock changes

**Status: done (2026-12-28) for the soft lock.** Android 10, 13 and 17 tested on the emulator with a prototype, plus a restart on the owner's S24 FE. Time zones and the unconfirmed-time screen decided with the owner. Results in [findings.md](findings.md). The hard lock part belongs to [Hard lock](../hard-lock/README.md).

## Why

If moving the clock forward a day resets daily budgets, the limits are worthless.

## Hard lock

As device owner, Kemanda can force automatic time and lock the date and time settings. We only need to confirm this on the hard-lock test phone (part of [Hard lock](../hard-lock/README.md)).

## Soft lock

The setting can't be locked, so Kemanda has to ignore changes.

Ideas checked (see [findings](findings.md#each-piece-and-the-android-it-needs)):

- While the phone is on, track time with Android's time-since-boot clock, which can't be changed.
- Android tells apps when the time is changed. When it is, and after every reboot, check the real time from the network, using Android's own network time or any HTTPS reply.
- With no network, don't start a new day until the time can be confirmed.

Decided: Kemanda keeps its own clock (a trusted time plus the time since boot) and never reads the phone's clock after the first run. After a reboot it carries on from its last save, so it can only run behind until the network corrects it, never ahead.

## Questions

1. Does each idea above work, and on which Android versions? **Yes.** Network time needs Android 13; HTTPS and the time since boot work on every version. The change notices work but aren't needed.
2. Time zones: travel legitimately changes when a day starts. Could switching time zones by hand earn an extra daily allowance? Should days follow a home time zone, or should a new day need at least about 20 hours since the last one? **Decided (owner, 2026-12-28): follow the phone's zone with a 20-hour minimum.** Switching by hand then gains at most 4 hours a day and about one allowance in total.
3. What does the user see when Kemanda can't confirm the time? **Decided (owner, 2026-12-28): nothing is blocked.** After an offline reboot, a quiet line says today's free minutes start once the phone is online.

## Done when

Best effort, as in `AGENTS.md`: in the soft lock, changing the date, time or time zone by hand never gets a meaningful amount of extra time, such as a whole extra daily allowance, not even after an offline reboot. A few minutes, or a day that starts a few hours late, is fine.
