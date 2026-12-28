# Partial app blocks: messages without Reels

Future idea, not planned yet. Written on 2026-12-28.

## Why

Many people use Instagram as a messenger. That's common in Brazil, where small businesses also sell through Instagram's direct messages (DMs). If Kemanda blocks all of Instagram outside a session, it blocks their messages too, and they'd either give Kemanda up or spend their allowance on replying to a customer.

What these users want is Instagram's messages without Reels, the feed, Explore and Stories. Other apps raise the same need:

- YouTube without Shorts
- Facebook without Reels and the feed
- Snapchat chats without Spotlight and Stories

## What the user gets

- For each distraction that supports it, a choice: block the whole app, or block only its distracting parts. For Instagram, "messages only".
- Outside a session, only the allowed parts work. In a session, the whole app opens as usual.
- Partial allowances: the allowed parts don't use the allowance or the time bank. One open question is whether they get their own daily limit instead (see [Questions](#questions-for-when-we-pick-this-up)).

## Why the VPN filter can't do it

- Instagram's messages, feed and Reels all go to the same Instagram servers, and photos and videos come from the same Meta servers.
- Everything is encrypted, and Instagram trusts only its own certificates. The filter sees "Instagram is connecting to Meta", never which screen the traffic is for. Decrypting it isn't possible, and it would be a privacy problem anyway.
- Browsers are the same: the filter sees instagram.com, not whether the page is `/reels` or `/direct`. The site stays fully blocked outside sessions. Only the app gets the partial mode.

## How it could work

- **Recognizing the screen.** An Android accessibility service, limited to the apps in partial mode, sees which screen is open, for example which Instagram tab is selected or whether the Reels viewer is showing. It doesn't need to read messages or posts. Android lets a service ask for events from listed apps only.
- **Covering.** A blocked screen gets Kemanda's cover, as in the soft lock. Alternatively, Kemanda could send the user back to the messages tab, which feels lighter.
- **Screen rules.** Which screens count as blocked, per app, ships with Kemanda like the known-distractions list. The rules change at each release, or could be downloaded between releases.
- **The filter.** In partial mode the filter lets the app's traffic through outside sessions, so the cover is the only guard. In the hard lock, the app isn't paused.

## Rules

- Switching an app from fully blocked to partial is a loosening, so it waits out the cooldown. Switching back to fully blocked is immediate.
- **Fallback:** if the accessibility service is off, not allowed, or blocked by Android, the app goes back to fully blocked outside sessions. Turning the service off only makes things stricter. That's why this works in both the soft and hard lock without locking the service itself.

## Costs and risks

- **A design rule changes.** The plan says Kemanda knows which app is open, not what's on the screen. Partial mode reads the screen of the apps in this mode, only on the phone. The setup screen has to say so plainly.
- **Upkeep.** Instagram changes its layout often and tests different layouts on different users, so the screen rules will break now and then. The fallback keeps that safe but annoying: messages get blocked until Kemanda updates.
- **Play review.** Apps that use accessibility for something other than helping people with disabilities must fill in a [declaration](https://support.google.com/googleplay/android-developer/answer/10964491) and show an in-app notice. That's on top of the VPN declaration. Several reel blockers pass it today.
- **Android may block it.** A [February 2026 report](https://www.androidauthority.com/p-3640742/) says Android's Advanced Protection Mode can turn off accessibility services that aren't accessibility tools. The fallback covers that.
- **Installs outside the Play Store.** On recent Android versions, an app installed from a file has to be given "Allow restricted settings" before its accessibility service can be turned on. That may affect hard-lock installs from a QR code.
- **Reels sent in a DM** open the Reels viewer from the chat. Block them, or allow them? Scrolless lets users choose.
- **Battery:** events from a few apps only, so expected to be small. To measure.

## Existing apps to learn from

All of these use accessibility and say DMs keep working:

- [BlockR](https://play.google.com/store/apps/details?id=reel.blockr) (Play Store). Its listing warns that app updates can break blocks.
- [Scrolless](https://play.google.com/store/apps/details?id=com.scrolless.app) (Play Store). Can allow videos sent in DMs.
- [Focsy](https://play.google.com/store/apps/details?id=com.focsy) (Play Store)
- [FeedLock](https://github.com/caasion/FeedLock) (open source). Check the license before copying anything.
- [AwayDoomscrollin'](https://f-droid.org/packages/com.resolvecommunity.awaydoomscrollin/) (F-Droid). Says media in profiles and chats may also get covered.

## Questions for when we pick this up

1. Which Instagram screens can be recognized reliably on the S24 FE and the A06: the feed, the Reels tab, Explore, Stories, the Reels viewer opened from a chat, and profile grids?
2. How often do app updates break the rules? Track it over a few months of Instagram and YouTube updates.
3. When a screen isn't recognized, should Kemanda cover it or allow it? Covering is safer, but an update could block messages. Allowing keeps messages working, but an update could let Reels through.
4. Should Reels sent in a DM be blocked or allowed?
5. Are the allowed parts free, or do they get their own daily limit, for example an hour of messages a day?
6. Does Google accept the accessibility declaration for this use?
7. In the hard lock, do restricted settings block the service for an app installed by QR code? Can the device owner allow it?
8. Which apps get partial mode first? Instagram, then YouTube without Shorts are the obvious ones.
