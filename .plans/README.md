# Kemanda: vision

Kemanda is an open-source Android app against doom scrolling. It limits how much time you spend on the apps and sites that pull you in, and lets you earn extra time by doing things you actually want to get done: reading a book, cleaning a room, working out.

The name comes from the Portuguese "quem manda", "who's in charge", as in "quem manda é você": you're the one in charge, not your phone.

## The problem

Screen-time blockers already exist, but most are easy to undo. When the urge hits, you open settings, turn the limit off or delete the app, and you're back to scrolling in seconds. Kemanda's job is to hold the rules you set when you were thinking clearly, even when you'd rather it didn't.

## What the user gets

### Blocked by default, opened in sessions

Your distractions stay blocked until you choose to spend time on them. A distraction groups an app with its sites: YouTube is the YouTube app plus youtube.com, and chess could be chess.com, lichess.org and their apps. Switching from the app to the site doesn't help.

To use one, you start a session, for example 15 minutes of YouTube. The app and its sites open everywhere, in any browser, until the timer ends. If you stop early, you end the session and the minutes left go back to your bank.

Each distraction can have a free daily allowance, for example 15 minutes of YouTube a day. Sessions use that first, then the minutes you've earned.

### Known distractions start blocked

Kemanda comes with a built-in list of known distractions: the popular social networks, with their apps and sites. It also recognizes games, mainly by the "game" category they declare, with the game engine they're built with as a backup hint.

At setup, Kemanda checks the apps already on the phone and suggests which ones to control. You confirm or change each one. Nothing is blocked yet, so fixing a wrong match, such as a learning app built with a game engine, takes one tap.

After setup, a new-install guard watches for new apps. It's on by default and explained on the setup screen:

- A newly installed known distraction, or an app that declares the "game" category, is blocked right away, outside a session. Installing TikTok in a weak moment doesn't get around your rules.
- An app whose only hint is a game engine in its files is asked about once, the first time it opens.
- Other new apps work right away, with no cooldown, so a new ride or bank app is never held up.
- Turning the guard on takes effect right away. Turning it off, or taking something off the list, is a loosening, so it waits out the cooldown.

### Earning time with real tasks

You set commitments, and the app turns them into tasks. When you finish a task and the AI confirms it, minutes go into your time bank, and you spend them on the things you enjoy.

Reading plans:

- You add a book: an EPUB or PDF file, or photos of the pages if it's on paper. Photos are turned into text once by the AI, which reads them far better than the phone can, and kept.
- The app splits the book into sections and builds a plan from your reading pace and target date: what to read today or this week.
- After each section, the AI quizzes you on what you read. The questions come from the actual text and mix specific details with "explain it in your own words". The AI grades your answers, and a pass earns minutes.

Other tasks, such as doing the dishes, cleaning a room, working out, or cycling for 30 minutes:

- You prove the task with photos, a short video, or both, taken live with Kemanda's own camera. Picking from the gallery isn't allowed. For video, the phone picks a few frames (one every few seconds, fewer for long videos) and sends only those, never the video itself.
- The phone's GPS and clock add evidence, for example the route and duration of a bike ride.

### Hard to undo in a weak moment

- Making a rule stricter takes effect right away. Making it looser waits out a cooldown you choose, for example 72 hours. That includes removing the app and changing the AI provider, model or address, so you can't point it at something that always says "pass".
- You can't change the phone's date or time to reset your daily budgets.
- Essentials are never blocked: calls, messages, banking, maps, and anything else on your always-allowed list.
- There are no emergency unlocks. Since essentials are never blocked, nothing blocked is urgent, and an emergency button would be the first thing you'd press in a weak moment.

### Two lock strengths

- Soft lock: a normal install from an app store. It blocks apps and sites like other blockers do, and like them it can be removed.
- Hard lock: uses Android's "device owner" mode, the feature companies use to manage work phones. It's switched on once, from the phone itself: Kemanda pairs with the phone's own wireless debugging and sends the setup command to itself, so no computer is needed. The user turns on developer options and wireless debugging and types a pairing code into Kemanda's notification. This needs a Wi-Fi network. Without one, a computer with a USB cable does the same. There's no wipe: the phone's accounts are removed for a moment and added back afterwards. After that, the app can't be uninstalled or disabled, and it can block safe mode, reset from settings, developer options, and turning its VPN off. The only way out is a full wipe from recovery mode, which erases the phone.

The hard lock works on regular Android, so banking apps and Google apps (Maps, Gmail, Calendar) keep working. No custom system or root is needed. A prototype confirmed this on a real phone, and the lock survived an Android upgrade ([research](research/hard-lock/findings.md)). Android turns Google backup off on phones with a device owner, so Kemanda turns it back on.

### How blocking works

- Apps: the hard lock pauses them, so they can't even open. In the soft lock, Kemanda notices when one comes to the front and covers it with its own screen. It knows which app is open, not what's on the screen. The VPN filter below also cuts their connection.
- Sites: a VPN filter that runs on the phone, with no server involved, sees which sites every app and browser connects to and blocks the ones outside a session. It covers every browser and the browsers built into other apps, nothing reads your screen, and you can use any browser you like.
- Some browsers look up sites through their own encrypted service, which would slip past the filter, so the filter blocks those services.
- Edge cases ([research](research/blocking-edge-cases/findings.md)):
  - "Sign in with Google" always works. "Sign in with Facebook" needs a short Facebook session, because Facebook's sign-in page is on the same site as its feed. Stopping early gives the minutes back.
  - YouTube videos embedded in other sites and apps are blocked outside a YouTube session.
  - YouTube Music isn't a distraction by default. Its app keeps working while YouTube is blocked. Its site follows YouTube's sessions, so a YouTube video in a browser stops when the session ends.
- With the hard lock, the VPN is always on and can't be turned off or changed. If it stops, the phone has no internet.

Tailscale built in (a must-have):

- Android runs only one VPN at a time, so on its own Kemanda's VPN would push Tailscale out. Instead, Kemanda's VPN includes Tailscale's open-source client (BSD-3 license, which can be combined with Apache 2.0), so your tailnet keeps working while the filter runs. A prototype confirmed this on a real phone ([research](research/tailscale-filter/README.md)).
- You sign in to Tailscale inside Kemanda, and the phone joins your tailnet as a new machine. The official Tailscale app stays installed but off.
- Other VPNs, such as work VPNs, still can't run alongside Kemanda's.

## With or without a server

People choose how they run it.

Phone only:

- You enter your own AI provider key in the app, and the phone talks to the provider directly. Two request formats cover nearly every provider: Anthropic's, and the OpenAI-compatible one that OpenAI, Fireworks, OpenRouter, Groq and Ollama (models on your own computer) accept.
- There's nothing to deploy and nothing to pay for besides AI usage. Your data stays on the phone and goes only to the AI provider you picked.
- Backups rely on Android's own backup or an export from the app.

With a server (optional):

- Shares one time bank across several devices, which future laptop and desktop locks will need.
- Allows a hosted plan where the AI is included and users don't need their own key.
- Anyone can deploy their own server, as described below.

## Deploying the server

The goal is that anyone can run their own server on any major cloud, in serverless mode (no machine to manage, and close to no cost when idle).

- The server is one container image: a standard program that answers web requests. The same image runs on Google Cloud Run, Azure Container Apps, AWS Lambda (with a small adapter) and Cloudflare Containers.
- Data goes in Postgres, passed in as a connection string, so people can use their cloud's database or a free hosted one. Files go in S3-compatible storage, an interface most clouds offer.
- Deployment uses OpenTofu, the open-source fork of Terraform. Each cloud's serverless services are different, so there's one small module per cloud, and they all take the same inputs: the AI key, the domain and the region.
- Second step: deploying the same container on any Linux machine or VM.

Known weak spots:

- On most clouds, managed Postgres costs money even when idle. Accepting any connection string lets people use a free hosted Postgres instead.
- Azure's storage isn't S3-compatible, so it needs a small adapter.

## Platforms

- Android first, phone only and with a server.
- Later: companion apps that lock macOS, Windows and Linux computers, since an unlocked laptop is an easy way around the phone's rules. These use the server's shared time bank.
- iPhone is limited. Apple only allows a lock that can't be removed on a phone that was wiped and set up as "supervised" from a Mac, managed by a separate management server. A soft lock is possible without that.

## Distribution

- App stores give the soft lock. Google Play requires apps that run a VPN to explain why, so expect some back-and-forth in review.
- The hard lock is switched on from the phone itself, with no computer and no wipe ([research](research/hard-lock-without-computer/findings.md)). A prototype did it on a real phone in about 18 taps. A computer remains the fallback for phones with no Wi-Fi. Google's QR setup on a freshly reset phone isn't an option. It only accepts device-management apps approved by Android Enterprise, and it refused Kemanda ([research](research/hard-lock/findings.md)).
- Google Play may not accept an app that uses device owner to block its own removal, reset and safe mode, so the Play build may have to leave the hard lock out ([research](research/play-store-and-registration/README.md)).
- Google's developer registration doesn't affect Kemanda today. Since September 30, 2026, Brazil, Indonesia, Singapore and Thailand require it only for installs from participating stores. Installs with adb, from a computer or over wireless debugging, never need it, and unregistered builds installed this way on both test phones. It reaches every country in 2027. Google hasn't said when APKs downloaded on the phone will be covered, and people could still install them through Android's "advanced flow" ([research](research/play-store-and-registration/README.md)).

## Open source

- License: Apache 2.0, in [LICENSE](../LICENSE). It's as permissive as MIT, adds an explicit patent grant that protects users and contributors, and is what Android itself uses.
- Some similar projects (QuestPhone, Curbox) use the GPL. Their code can't be copied in, since that would force the GPL on Kemanda, but they're useful references.

## Open questions

None right now.
