# Blocking apps in the soft lock

**Status: done (2026-12-27).** The prototype works on the emulator and the owner's S24 FE. Results in [findings.md](findings.md). Samsung's battery saver and the A06 are left unproven until the real app is tested, with the checklist in the findings.

## Why

The soft lock can't pause apps the way the hard lock does. Cutting an app's network isn't enough, since offline games keep working.

## Decided

- Kemanda notices when a distraction comes to the front and covers it with its own screen, which offers to start a session. It knows which app is open, never what's on the screen.
- The VPN filter also cuts the app's connection outside a session, so feeds and notifications stop too.
- Games are recognized by the "game" category apps declare, with the game engine an app is built with (Unity, Unreal, Godot and so on) as a backup hint.
- At setup, the user confirms which detected apps to control. After that, a new-install guard (on by default; turning it off waits out the cooldown) blocks new known distractions and declared games right away, and asks once about apps whose only hint is a game engine. See [findings](findings.md#decided-owner-2026-12-27).
- New installs: a newly installed known distraction or game gets covered as soon as it comes to the front. A delay of a few seconds is fine. The hard lock can use the same cover for the moment between installing an app and pausing it.

## Questions

1. How quickly does Kemanda notice an app came to the front, and how much battery does watching cost? Kemanda is best effort (see `AGENTS.md`): a cover that takes a few seconds, or even a minute, is fine.
2. Permissions: "usage access" and "display over other apps". The user turns both on in Settings, and Google Play has no declaration form for either. Do reviewers question them for a wellbeing app anyway? (See [Play Store](../play-store-and-registration/README.md).)
3. Does Android 17 or Samsung's One UI limit drawing over other apps or opening a screen from the background? Does Samsung's battery saver put Kemanda to sleep?
4. Can the cover be dodged: split screen, picture-in-picture (a YouTube video in a small window), Samsung's pop-up windows, media controls in notifications, the app's home screen widgets?
5. Game detection: what share of popular games declare the category? How many non-games does the engine check catch by mistake (for example, apps built with Unity), and how does the user fix a wrong match?
6. If the user turns off one of the permissions in Settings, what happens? The soft lock can be removed by design, but it should be noticeable, not silent.

## How to test

A prototype on the owner's phone in the soft lock: a list of known distractions plus game detection, the watcher, and the cover screen. Run it on 20 to 30 popular apps and games, installed fresh.

## Done when

- Known distractions and offline games are covered within seconds, including right after they're installed. Best effort: a slower cover is acceptable if it keeps things simple.
- Each way of dodging in question 4 has been tried and is either closed or written down as a known gap.
- Game detection numbers on the sample.
