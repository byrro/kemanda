# Clock changes

## Why

If moving the clock forward a day resets daily budgets, the limits are worthless.

## Hard lock

As device owner, Kemanda can force automatic time and lock the date and time settings. We only need to confirm this on the owner's phone (part of [Hard lock](../hard-lock/README.md)).

## Soft lock

The setting can't be locked, so Kemanda has to notice changes and ignore them.

Ideas to check:

- While the phone is on, track time with Android's time-since-boot clock, which can't be changed.
- Android tells apps when the time is changed. When it is, and after every reboot, check the real time from the network, using Android's own network time or any HTTPS reply.
- With no network, don't start a new day until the time can be confirmed.

## Questions

1. Does each idea above work, and on which Android versions?
2. Time zones: travel legitimately changes when a day starts. Could switching time zones by hand earn an extra daily allowance? Should days follow a home time zone, or should a new day need at least about 20 hours since the last one?
3. What does the user see when Kemanda can't confirm the time?

## Done when

In the soft lock, changing the date, time or time zone by hand never adds minutes, not even after an offline reboot.
