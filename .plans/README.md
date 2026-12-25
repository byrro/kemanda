# Kemanda: vision

Kemanda is an open-source Android app against doom scrolling. It limits how much time you spend on the apps and sites that pull you in, and lets you earn extra time by doing things you actually want to get done: reading a book, cleaning a room, working out.

The name comes from the Portuguese "quem manda", "who's in charge", as in "quem manda é você": you're the one in charge, not your phone.

## The problem

Screen-time blockers already exist, but most are easy to undo. When the urge hits, you open settings, turn the limit off or delete the app, and you're back to scrolling in seconds. Kemanda's job is to hold the rules you set when you were thinking clearly, even when you'd rather it didn't.

## What the user gets

### Daily limits for apps and sites

You set a daily budget for each distraction, for example 20 minutes of chess.com or lichess.org, 15 of YouTube, 10 of Instagram. The limit applies to the app and to the site in the browser, so switching from the YouTube app to youtube.com doesn't help. When the budget runs out, the app or site is blocked until the next day or until you earn more time.

### Earning time with real tasks

You set commitments, and the app turns them into tasks. When you finish a task and the AI confirms it, minutes go into your time bank, and you spend them on the things you enjoy.

Reading plans:

- You add a book: an EPUB or PDF file, or photos of the pages if it's on paper. Photos are turned into text once and kept.
- The app splits the book into sections and builds a plan from your reading pace and target date: what to read today or this week.
- After each section, the AI quizzes you on what you read. The questions come from the actual text and mix specific details with "explain it in your own words". The AI grades your answers, and a pass earns minutes.

Other tasks, such as doing the dishes, cleaning a room, working out, or cycling for 30 minutes:

- You prove the task with photos, a short video, or both. For video, the phone picks a few frames (one every few seconds, fewer for long videos) and sends only those, never the video itself.
- The phone's GPS and clock add evidence, for example the route and duration of a bike ride.

### Hard to undo in a weak moment

- Making a rule stricter takes effect right away. Making it looser waits out a cooldown you choose, for example 72 hours. That includes removing the app and changing the AI provider, model or address, so you can't point it at something that always says "pass".
- You can't change the phone's date or time to reset your daily budgets.
- Essentials are never blocked: calls, messages, banking, maps, and anything else on your always-allowed list.

### Two lock strengths

- Soft lock: a normal install from an app store. It blocks apps and sites like other blockers do, and like them it can be removed.
- Hard lock: uses Android's "device owner" mode, the feature companies use to manage work phones. It's switched on once, on a freshly reset phone, by scanning a QR code on the first setup screen (or from a computer with adb). After that, the app can't be uninstalled or disabled, and it can block safe mode, reset from settings, developer options, and installing other browsers or apps. The only way out is a full wipe from recovery mode, which erases the phone.

The hard lock works on regular Android, so banking apps and Google apps (Maps, Gmail, Calendar) keep working. No custom system or root is needed.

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

- App stores give the soft lock. Google Play requires apps that read the screen or run a VPN to explain why, so expect some back-and-forth in review.
- The hard lock is installed by scanning a QR code during setup. Android downloads the app from a link (for example a GitHub release) and makes it the device owner. No computer is needed, so a phone shop could do the setup for customers.
- Since September 30, 2026, phones in Brazil, Indonesia, Singapore and Thailand only install apps from outside the verified stores if the developer is registered with Google, and this reaches every country in 2027. The project needs to register so that APK and QR installs work.

## Open source

- Permissive license: BSD-3, MIT or Apache 2.0.
- Some similar projects (QuestPhone, Curbox) use the GPL. Their code can't be copied in, since that would force the GPL on Kemanda, but they're useful references.

## Open questions

### License

Which permissive license? I recommend Apache 2.0: it's as permissive as MIT, adds an explicit patent grant that protects users and contributors, and is what Android itself uses.

### How sites get blocked

Blocking sites needs one of two approaches. A VPN that runs on the phone blocks them everywhere, but Android runs only one VPN at a time, so it pushes out work VPNs, Tailscale and similar. Reading the browser's address bar works without a VPN but only in browsers the app supports, so the hard lock would block all other browsers.

I recommend the address-bar approach, starting with Chrome only and adding other browsers later. Is limiting hard-lock users to Chrome at first acceptable?

### Emergency unlocks

Other blockers offer a few emergency unlocks without earning time. I recommend none: essentials are never blocked, so nothing blocked is urgent, and an emergency button is the first thing you'd press in a weak moment. Do you agree?
