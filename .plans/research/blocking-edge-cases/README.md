# Blocking edge cases

**Status: done (2026-12-29).** Results in [findings](findings.md).

- Sign in with Google works. Sign in with Facebook needs a short Facebook session (owner's call): its sign-in page is on the same site as the feed.
- YouTube embeds are blocked outside a session.
- The YouTube Music app keeps working. music.youtube.com follows YouTube's sessions (owner's call), so a browser video stops when a session ends.
- No way around the block that matters: YouTube Music refuses non-music videos itself.

## Why

Blocking a distraction's sites can reach into other apps and sites that use them. Three cases are left over from [Shared servers](../shared-domains/README.md). Each needs a product answer (should it work outside a session?) and a check that the filter does what we decide.

Best effort, as in `AGENTS.md`: a rule that's simple and mostly right beats a complex one that's exact.

## Cases

1. **"Sign in with Facebook" (and "with Google") inside other apps and sites.** It opens facebook.com, or the Facebook app, from inside another app. With Facebook blocked outside a session, signing in to an unrelated app might fail. Proposal: signing in keeps working, while the feed stays blocked.
2. **YouTube videos embedded in other sites and apps:** news sites, blogs, courses, Google search results. Proposal: blocked outside a session, as written in [Shared servers](../shared-domains/README.md).
3. **YouTube Music.** It's a separate app and site (music.youtube.com), but it shares YouTube's servers and sign-in. Proposal: it isn't a distraction by default, so it keeps working while YouTube is blocked.

## Questions

1. For each case, what happens today with the filter prototype, with the distraction blocked?
2. Can each proposal be met with a simple rule? For example, allowing Facebook's sign-in pages but not the rest of facebook.com, telling YouTube Music's app apart from YouTube's, or treating music.youtube.com differently in browsers.
3. Where a proposal can't be met simply, what's the next best behavior, and what does the user see?
4. Do the rules leave a way around the block? For example, watching any YouTube video through an embed, or through YouTube Music's video mode.

## How to test

- Browsers on the Android 17 emulator, with the [filter prototype](../../../prototypes/tailscale-filter/README.md) and the throwaway Headscale tailnet.
- Apps that need real accounts on the owner's phone, with the owner's OK first.

## Done when

- Each case has a decided behavior, with a simple rule that meets it in the prototype, or a written reason why not.
- Any way around the block that the rules open is either closed or accepted as a known gap.
