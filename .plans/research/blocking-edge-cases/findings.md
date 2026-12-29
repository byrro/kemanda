# Findings: blocking edge cases

Tested on 2026-12-28 and 2026-12-29:

- **Browsers:** the Android 17 emulator, Chrome, with the [filter prototype](../../../prototypes/tailscale-filter/README.md#blocking-edge-cases-2026-12-29) on the throwaway Headscale tailnet.
- **Apps and signed-in flows:** the owner's Galaxy S24 FE (Android 17), on the owner's tailnet, driven over wireless debugging with the owner's OK. Every changed setting was put back.

The prototype now blocks YouTube and Facebook, each by app and by site. Session off throughout, unless a row says otherwise.

## Short answer

| Case | Outcome | Rule |
|---|---|---|
| Sign in with Google (sites and apps) | Works | Google's sign-in isn't YouTube's. Its pages also load `accounts.youtube.com`, which stays open. |
| Sign in with Facebook | Blocked outside a session. Works in one. | The sign-in page is on www.facebook.com, the same site as the feed. **Owner's call:** sign in during a short Facebook session. |
| YouTube embeds (sites and apps) | Blocked: a grey broken box, the rest of the page loads | youtube.com and youtube-nocookie.com are YouTube's sites |
| YouTube Music app | Works | The app is exempt from YouTube's site rule |
| music.youtube.com | Blocked outside a YouTube session | **Owner's call:** YouTube Music works in its app only (see [why](#youtube-music-in-browsers)) |

Ways around the block: none found that matter. YouTube Music refuses non-music videos itself, even signed in with Premium. The one real gap, a browser video playing on after the session ends, was closed by the owner's choice above. Smaller gaps are [listed below](#known-gaps).

## The rule

Each distraction has (`rules.go` in the prototype):

| Part | YouTube | Facebook |
|---|---|---|
| Its own apps: refused everything outside a session | YouTube | Facebook, Facebook Lite |
| Sites: refused for every app | youtube.com, youtu.be, youtube-nocookie.com, youtubekids.com, youtube.googleapis.com, plus its shared servers (googlevideo.com, ytimg.com, yt3.ggpht.com, youtubei.googleapis.com) | Only the names people browse: facebook.com, www., m., web., mbasic., touch., mobile., free.facebook.com, fb.com, fb.watch, fb.me |
| Open: names under the sites that stay open | accounts.youtube.com | (none) |
| Exempt apps: may reach the sites anyway | YouTube Music | (none) |

- **Facebook's sites are only the names people browse.** The rest of facebook.com is shared. Messenger, Instagram and the Facebook SDK inside other apps use its API (graph.facebook.com) and link redirects (l.facebook.com). Its image and video servers (fbcdn.net) are shared with Instagram and Messenger. Blocking them all would break those apps, so they stay open, and the Facebook app is blocked by app instead.
- **YouTube's shared servers count as its sites.** Only the YouTube Music app needs them, and it's exempt by app. Blocking them is what stops a browser video when a session ends.
- **The filter looks up the app for a site name before answering DNS,** so exemptions work at the DNS step too. Android's resolver hands its sockets to the asking app, so the lookup names that app, not the resolver.

## Results

### Sign-in

| Test | Where | Outcome |
|---|---|---|
| Spotify's site → "Continue with Google" | Emulator Chrome (signed out of Google) | Google's sign-in page loads. It also loads `accounts.youtube.com`, which the old rule blocked. That name is now open. |
| Same | Phone Chrome (signed in) | Google's account chooser loads. Stopped there. |
| Spotify's site → "Continue with Facebook" | Emulator and phone Chrome | "This site can't be reached… www.facebook.com" (`DNS_PROBE_FINISHED_NXDOMAIN`), on `facebook.com/v23.0/dialog/oauth` |
| Same, session on | Phone | Facebook's sign-in page loads (the link opened in Firefox). Stopped there, nothing submitted. |
| Facebook app | Phone | Shows its cached feed. Every connection is refused: graph, MQTT, images. |
| Instagram, WhatsApp | Phone | Load normally. Nothing refused. |

**Inside other apps:** an app's "Continue with Facebook" either opens the Facebook app (blocked by app; the real app also covers or pauses it) or opens Facebook's sign-in page in a browser tab (blocked site). Both paths were tested separately. The full flow inside an app wasn't tested, because every app on the phone was already signed in, and Airbnb already had Facebook connected. Signing out wasn't worth the risk. Android can't open the Facebook app's sign-in screen from adb (it needs a calling app).

"Continue with Google" inside apps goes through Google Play services and Google's own servers. YouTube's names aren't involved.

### YouTube embeds and Google results

| Test | Outcome |
|---|---|
| A page with a youtube.com and a youtube-nocookie.com embed | Both show Chrome's grey broken-page box. The rest of the page loads. |
| w3schools' YouTube page | Loads. The embed doesn't. |
| Google search "how to tie a tie video" | Results and video thumbnails load (Google serves the thumbnails itself). Tapping a video opens the YouTube app, which says "You're offline". |

Not tested inside an app: embeds there use a WebView, which goes through the same site check.

### YouTube Music

| Test | Outcome |
|---|---|
| App, session off (phone, signed in, Premium) | Home loads. A music video plays. |
| App: non-music videos opened by link ("Me at the zoo", Big Buck Bunny, a TED talk) | "This video is not available", **also with the session on**. YouTube Music itself refuses them. |
| music.youtube.com in Chrome, open by name (earlier variant) | Home loads and music plays, signed out. The same non-music videos show "Video unavailable", also with the session on. |
| music.youtube.com in Chrome (final rule) | Blocked outside a YouTube session |

### YouTube Music in browsers

Letting music.youtube.com work in browsers means leaving YouTube's video and image servers open, since the site uses them. Tested on the emulator with that variant: a YouTube video playing in Chrome when the session ended **was still playing 4 minutes later**, and would likely play to its end. The page's own connections were cut, but the video server stayed open. Someone could start a 1-minute session, open a 3-hour video and watch all of it.

With the shared servers blocked (the final rule), the same test cut 11 connections at the end of the session, and the video stalled about a minute later, once its buffer ran out.

The owner chose app only (2026-12-29). Few people use YouTube Music in a phone browser.

## Known gaps

- **YouTube Music plays music videos and video podcasts** outside a YouTube session. Accepted: they're music and talk, not a feed of videos, and YouTube Music refuses other videos itself.
- **Facebook videos in a browser may play on after a Facebook session ends.** The page is cut, but its video servers (fbcdn.net) stay open, because Instagram and Messenger share them. No new video or feed loads. Not tested (the emulator has no Facebook account). Accepted: the feed is the distraction, and the Facebook app is cut by app.
- **"Sign in with Facebook" needs a Facebook session**, also inside other apps. Signing in is rare, apps stay signed in afterwards, and stopping a session early gives the minutes back.
- **The Facebook SDK inside other apps still reaches Facebook's API** (graph.facebook.com). It has no feed, and blocking it would break Messenger.
- **The YouTube Music app can reach all of YouTube's servers.** An app can't show YouTube's feed by itself, and YouTube Music doesn't. Third-party YouTube clients such as NewPipe are separate apps and can be added as distractions.

## What the user sees

| Case | Today (prototype) | Real app |
|---|---|---|
| Facebook sign-in in a browser | "This site can't be reached" | Same page, plus a Kemanda notice: "Facebook is blocked. Signing in with Facebook? Start a short session." |
| Facebook sign-in inside an app | The Facebook app opens and can't connect | The soft lock covers the Facebook app (the hard lock pauses it), and the cover screen offers a session |
| A YouTube embed | A grey broken box inside the page | Same. Kemanda can't change another site's page. |
| music.youtube.com in a browser | "This site can't be reached" | Same, plus a notice: "YouTube Music works in its app" |

## Recommendations for the real app

1. **Model each distraction as apps, sites, open names and exempt apps,** as in the prototype's `rules.go`. The known-distractions list ships in that shape.
2. **Sites are the names people browse,** plus shared servers only when every app that needs them can be exempted by app (YouTube's servers: YouTube Music). When the sharing is too wide to exempt (Facebook's API and image servers), the distraction's app is blocked by app and its shared servers stay open.
3. **Trust lookups from Kemanda itself** (see below), or route Tailscale's DNS forwarding around the filter.
4. **Explain the block** when someone opens a blocked sign-in page or music.youtube.com, and offer a session. Point YouTube Music users to the app.
5. **Check one thing in the beta:** a day with Facebook blocked while using Messenger. Messenger isn't on the test phone.

## Learned along the way

- **Tailscale's DNS forwarding loops through the filter.** On the owner's tailnet, Tailscale's resolver sends each lookup on to the router (192.168.2.1:53) through the VPN, not around it. So every lookup passes the filter twice: first under the asking app, then under Kemanda's own app. For an exempt app, the second pass was blocked, and YouTube Music showed "An error occurred". The prototype now trusts lookups from Kemanda itself: the app's own lookup was already checked. It didn't show on the emulator, where the test tailnet's DNS server is 1.1.1.1.
- **Finding the app works for DNS and at connection start.** On Android 17, the asking app's name showed for DNS lookups (Chrome, YouTube, YouTube Music) and for TCP connections before they're accepted.
- **The adb session switch.** A shell-only receiver turns the session on or off without bringing a screen to the front (`am broadcast -n dev.kemanda.tsfilter/com.tailscale.ipn.KemandaAdb --ez session false`). Switching screens paused the browser video and spoiled the first session-end test.
- **Phone-only builds** (`KEMANDA_TARGETS=android/arm64 ./build.sh`) are half the size (50 MB). That mattered when the phone's Wi-Fi slowed to 0.3 MB/s.
