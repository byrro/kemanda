# Findings: covering distractions in the soft lock

Tested on 2026-12-27 with the [prototype](../../../prototypes/soft-lock-apps/README.md), first on the Android 17 emulator, then on the owner's Galaxy S24 FE (Android 17, One UI 9) over adb. **Closed on 2026-12-27.** Samsung's battery saver over several days and the Galaxy A06 (Android 16) weren't tested. Treat them as unproven until the real app is tested, with the [checklist](#checklist-for-samsung-phones) below. Nothing in the design depends on them: if Samsung puts Kemanda to sleep, the fix is asking users to add it to "Never sleeping apps".

## Short answer

**It works.** Usage access plus Kemanda's own cover screen covers known distractions and games well under a second after they open, including the first time a newly installed game opens. Watching costs about 24 CPU-seconds per screen-on hour. Split screen, pop-up windows, picture-in-picture and media controls are all closed. The open gaps are apps inside Secure Folder or Dual Messenger, and the fact that the soft lock can be force-stopped or uninstalled, which is by design.

Game detection: every game in the sample declares the "game" category. The engine check found no extra game and wrongly flagged one non-game built with Unity. Decided with the owner: the user confirms matches at setup, and after that a new-install guard (on by default) blocks known distractions and declared games right away, and asks about engine-only matches once. See [Game detection](#game-detection).

## How it works

- **Watching:** a foreground service asks usage access for recent app events (`UsageStatsManager.queryEvents`), only while the screen is on. It tracks which apps have an activity resumed, or paused but not stopped (visible but not focused). With the screen off it does nothing.
- **Leaving an app looks like picture-in-picture for a moment.** When you leave an app, Android reports it "paused" up to about 2 s before "stopped". Treating "paused" as visible caused a false cover. An app that is only paused now counts as visible after 3 s, which still catches picture-in-picture.
- **Cover:** Kemanda's own screen is opened from the background. Android 17 allows that, because the app holds "display over other apps". Opening the screen sends the distraction to the background, so videos and offline games pause, which an overlay alone doesn't do. If the distraction stays visible on top (Samsung pop-up window, picture-in-picture), an overlay covers everything a second later.
- **Sound:** while a cover is up, Kemanda holds audio focus. Well-behaved apps pause. If an app takes focus back (play pressed in the notification shade), Kemanda takes it back 0.3 s later. Android 17's new limits on background audio didn't get in the way: every request in the tests was granted.
- **New installs:** each app is checked when it's installed (a package-added listener) and again the first time it comes to the front. The result is cached per app version. Checking an app takes 40–450 ms, and about 4 s for all 146 apps on the phone.
- **Only apps with a launcher icon:** the manifest asks to see launcher apps only (`<queries>` with the launcher intent). That was enough for everything, since distractions and games always have an icon.

## Speed

Time from the app opening (the usage event) to the cover being drawn, median and worst of 6 runs, on the S24 FE:

| Checks every | YouTube | Instagram | X |
|---|---|---|---|
| 0.5 s | 0.24 s (0.58) | 0.25 s (0.35) | 0.28 s (0.52) |
| 1 s | 0.50 s (0.79) | | |
| 2 s | 0.76 s (1.69) | | |

- The overlay alone is a little faster (0.22 s median at 0.5 s), but it leaves the app running underneath.
- First open of 10 freshly installed games: covered in 0.18–1.37 s, all 10.
- On the emulator, everything took about twice as long (0.53 s median at 0.5 s checks).

## Battery

The watcher's process CPU time over 3 minutes with the screen on, on the S24 FE:

| Checks every | CPU per screen-on hour |
|---|---|
| 0.5 s | 48 s |
| 1 s | 24 s |
| Screen off | 0 (no checks) |

Each check costs about 6 ms of CPU, mostly the system call that returns the events. That's roughly 1% of one CPU core at 0.5 s checks. Battery drain itself wasn't measured. A rough estimate puts it below 0.1% of the battery per screen-on hour.

## Dodges

| Dodge | Result |
|---|---|
| Split screen (One UI recents menu) | **Closed.** Covered in 0.6 s. Kemanda's screen opens full screen and the split is dropped. |
| Samsung pop-up window | **Closed by the overlay.** The pop-up floats above Kemanda's screen, and the overlay covers it 1.4 s later. The overlay has a "Close (force stop)" button that opens the app's info page and holds off covering for 30 s. Force stop worked, and nothing came back afterwards. |
| Picture-in-picture | **Closed.** Tested with a video in Chrome (marked blocked), because the VPN filter blocks YouTube video. When the session ended, the cover came up in 0.2 s and paused the video, and the overlay covered the mini window 3.5 s later. Bringing the app to the front first, to expand the mini window, didn't work for Chrome. |
| Media controls in the notification shade | **Closed after a fix.** Pressing play first restarted the video behind the cover, with sound. Kemanda now takes audio focus back, and the video stays paused. |
| Home screen widgets | **Not a gap.** Of the blocked apps on the phone, only YouTube has widgets (search and quick actions). Both open the app, which is then covered. |
| Turning off usage access or "display over other apps" | **Noticed at once.** A high-priority "Kemanda protection is off" notification appears, and the ongoing notification says what's off. The alert comes back each time the screen turns on. |
| Background playback with no window | Kemanda takes audio focus for a moment when a blocked app starts a background service, so the playback pauses. Built, but not tested. The VPN cuts the stream anyway. |
| Apps in Secure Folder, Dual Messenger or a work profile | **Open gap, not tested.** They run as another Android user, and usage access only reports the user's own profile. The phone has a Secure Folder. The hard lock can block creating profiles. For the soft lock, the real app could at least warn when another profile exists. |
| Force-stopping or uninstalling Kemanda | Possible by design in the soft lock. Nothing on screen says protection stopped: the notification just disappears. |
| Tapping "Close (force stop)" again and again | Small gap: each tap holds off covering for 30 s. The real app should allow it once every few minutes. |

Also seen:

- **After an app update, the watcher didn't restart once.** Android's "app updated" broadcast arrived after two updates but not after a third, so the watcher stayed off until the app was opened. The real app's VPN, as the always-on VPN, is restarted by Android itself. Also start the watcher on boot, on update and whenever Kemanda's screen opens.
- **A permission prompt on top of an app hides it.** On the emulator, YouTube's "allow notifications?" prompt sat on top of YouTube, so usage access reported the permission screen, not YouTube. That's not a dodge, since YouTube can't be used behind the prompt, and it's covered once the prompt closes.
- **Some games bring themselves back.** Among Us came back on top of the cover once, right after its first launch. Kemanda covered it again in 1.4 s.

## Game detection

Sample: 10 popular games installed fresh from Google Play, plus the 146 apps with a launcher icon already on the owner's phone (3 games, 4 known distractions, 139 other apps). Godot and Unreal games weren't in the sample: there was no small free Godot game on Play, and Unreal games are over 1 GB.

| Game | Declares "game" | Engine found |
|---|---|---|
| Subway Surfers | Yes | Unity |
| Among Us | Yes | Unity |
| Paper.io 2 | Yes | Unity |
| Solitaire (MobilityWare) | Yes | Unity |
| Geometry Dash World | Yes | Cocos |
| Clash Royale | Yes | FMOD (game audio) |
| Candy Crush Saga | Yes | None (King's own engine) |
| Hill Climb Racing | Yes | None (own engine) |
| Roblox | Yes | None (own engine) |
| Family Island | Yes | None (Defold, but the library is renamed per game) |

Totals:

| Check | Games caught (of 13) | Non-games wrongly caught (of 139) |
|---|---|---|
| Declared category | 13 | 0 |
| Engine (Unity, Unreal, Godot, Cocos, GameMaker, Defold, …) | 6 | 1 (a learning app built with Unity) |
| Game audio engines (FMOD, Wwise) | +1 | 0 |
| Either | 13 | 1 |

- **The declared category does the work.** All 13 games declare it, including the 3 already on the phone. Unity marks its builds as games by default, and the publishers with their own engines (King, Supercell, Roblox and others) set it too.
- **The engine check added nothing and cost one wrong match.** It found 7 of 13 games, all of which already declared the category. Its only match on its own was a non-game.
- **No missed games** on the owner's phone: none of the 139 other apps is a game.
- **Fixing a wrong match:** the cover has a "Not a distraction (wrong match)" button, and the app list cycles automatic → allowed → blocked when tapped. In the real app, unblocking counts as loosening a rule and waits out the cooldown (for example 72 hours). That's harsh for a wrong match like the learning app above.

### Decided (owner, 2026-12-27)

- **Setup review.** When Kemanda is set up, it checks the apps already on the phone (built-in list, declared category, engine) and suggests which ones to control. The user confirms or changes each one. Nothing is blocked yet, so a wrong match like the learning app above is fixed with one tap and no cooldown.
- **New-install guard, on by default** and explained on the setup screen. Turning it on is immediate. Turning it off is a loosening and waits out the cooldown.
- **With the guard on, a new match:**
  - Known distraction or declared game: blocked right away, not asked about. Asked in a weak moment, the answer would be "don't block".
  - Engine is the only hint: asked about once, on first open ("This looks like a game": block it, or it's not a game). That's rare: none of the 13 games needed it.

Options considered for engine-only matches: block them, with the fix waiting out the cooldown (a useful app blocked for days); block them, with an instant fix (easy to abuse); drop the engine check (no backup at all).

## Recommendation for the real app

- **Watcher:** in the VPN's service. Check every second while the screen is on: covers in about half a second and costs about 24 CPU-seconds per screen-on hour. Every 0.5 s is faster but costs twice as much, and isn't needed (see `AGENTS.md`). Stop when the screen turns off.
- **Cover:** Kemanda's own screen first, overlay as the fallback when the app is still visible after a second or the screen doesn't open within 3 s. Hold audio focus while covering and take it back if lost.
- **Detection:** the built-in list by package name, the declared category as the main game signal, and the engine check (plus FMOD and Wwise) as a backup hint. Check apps when installed and on first sight, cached per version.
- **Setup and new installs:** a setup review of the apps already installed, then the new-install guard, on by default, as decided above. The prototype doesn't have the setup review or the "ask once" prompt. Both are plain screens in the real app.
- **Permissions:** listen for permission changes and also check on each poll. Show a high-priority alert that comes back each time the screen turns on.
- **Restarts:** start the watcher on boot, on app update, when the VPN starts and whenever Kemanda's screen opens.
- **Known gaps to accept or address later:** Secure Folder, Dual Messenger and work profiles; force stop and uninstall in the soft lock; repeated "Close (force stop)" taps.
- **Play Store:** usage access and "display over other apps" have no declaration form. The foreground service needs a type: in the real app it's the VPN's service, so no separate one. Reviewer pushback is still open (play-store-and-registration item).

## Checklist for Samsung phones

For testing the real app (or this prototype). Run on the S24 FE first, then on the A06 (Android 16). Before you start: install Kemanda SL from `http://<developer machine's tailnet IP>:8781/` (or ask the agent to push it over adb), turn on both permissions and notifications, put `http://<developer machine's tailnet IP>:8781/report` in the report field, and tap "Start watcher". Leave the app's battery setting at the default ("Optimized"). After each step, tap "Send report" with a short note.

1. **Basic:** open YouTube, Instagram and a game. Each is covered within a couple of seconds.
2. **Pop-up window:** Recents → YouTube icon → "Open in pop-up view". Covered within a few seconds. "Close YouTube (force stop)" gets you out.
3. **Split screen:** Recents → YouTube icon → "Open in split screen view". Covered.
4. **Reboot:** restart and unlock, then open YouTube. Covered without opening Kemanda SL first.
5. **Overnight:** leave the phone unplugged overnight. In the morning, check that the "Kemanda soft lock" notification is still there and YouTube is still covered.
6. **Battery saver:** turn on Power saving (Settings → Battery). Open YouTube. Covered.
7. **Sleeping apps:** don't open Kemanda SL for 3 days. Check whether it shows up under Settings → Battery → Background usage limits → Sleeping apps or Deep sleeping apps, and whether YouTube is still covered. If it stopped, add it to "Never sleeping apps" and note that in the report.
8. **Permissions:** turn off usage access in Settings. A "Kemanda protection is off" alert appears right away. Turn it back on.
9. **A06 only:** repeat 1–4. It's a slower phone on Android 16, so note how fast the cover feels.
