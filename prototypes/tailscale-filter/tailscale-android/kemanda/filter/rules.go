// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import "strings"

// rule is one distraction, blocked outside a session in two ways:
//
//   - By app: the distraction's own apps can't connect anywhere. The real app
//     also covers or pauses them.
//   - By site: its sites are refused for every app, unless the app is exempt.
//     Servers the distraction shares with apps that must keep working, such as
//     Facebook's API (Messenger, the Facebook SDK in other apps), aren't
//     sites.
//
// See .plans/research/blocking-edge-cases/findings.md.
type rule struct {
	name string
	// apps are the distraction's own apps (package names).
	apps []string
	// sites: "youtube.com" covers the name and its subdomains; "=facebook.com"
	// covers that name only.
	sites []string
	// open are names under sites that stay open, written the same way.
	open []string
	// exempt are other apps that may reach the sites anyway.
	exempt []string
}

var rules = []rule{
	{
		name: "YouTube",
		apps: []string{"com.google.android.youtube"},
		sites: []string{
			"youtube.com", // music.youtube.com too: YouTube Music works in its app only
			"youtu.be",
			"youtube-nocookie.com", // privacy-mode embeds
			"youtubekids.com",
			"youtube.googleapis.com", // old embed links
			// Shared with YouTube Music, but they follow the session, so a
			// video playing in a browser stops when the session ends.
			"googlevideo.com",         // video and audio
			"ytimg.com",               // images
			"yt3.ggpht.com",           // channel images
			"youtubei.googleapis.com", // the apps' API
		},
		open: []string{
			"accounts.youtube.com", // Google's sign-in pages load it
		},
		// YouTube Music isn't a distraction by default. Its app uses all of
		// YouTube's servers, www.youtube.com included.
		exempt: []string{"com.google.android.apps.youtube.music"},
	},
	{
		name: "Facebook",
		apps: []string{"com.facebook.katana", "com.facebook.lite"},
		// Only the names people browse; signing in with Facebook needs a
		// session. The rest of facebook.com is shared: Messenger, Instagram and
		// the Facebook SDK in other apps use its API (graph.facebook.com) and
		// link redirects (l.facebook.com). Its video and image servers
		// (fbcdn.net) are shared with Instagram and Messenger.
		sites: []string{
			"=facebook.com",
			"www.facebook.com",
			"m.facebook.com",
			"web.facebook.com",
			"mbasic.facebook.com",
			"touch.facebook.com",
			"mobile.facebook.com",
			"free.facebook.com",
			"fb.com",
			"fb.watch",
			"fb.me",
		},
	},
}

// cleanName lowercases name and drops a trailing dot.
func cleanName(name string) string {
	return strings.TrimSuffix(strings.ToLower(name), ".")
}

// matches reports whether name is in list (see rule.sites for the format).
func matches(name string, list []string) bool {
	for _, d := range list {
		if exact, ok := strings.CutPrefix(d, "="); ok {
			if name == exact {
				return true
			}
			continue
		}
		if name == d || strings.HasSuffix(name, "."+d) {
			return true
		}
	}
	return false
}

func has(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}

// distractionApp reports whether app is a distraction's own app.
func distractionApp(app string) bool {
	if app == "" {
		return false
	}
	for _, r := range rules {
		if has(r.apps, app) {
			return true
		}
	}
	return false
}

// siteName reports whether name is a distraction's site for some app, before
// exemptions. It needs no app lookup, so it's the cheap first check.
func siteName(name string) bool {
	if name == "" {
		return false
	}
	name = cleanName(name)
	for _, r := range rules {
		if matches(name, r.sites) && !matches(name, r.open) {
			return true
		}
	}
	return false
}

// siteBlocked reports whether app may not reach name outside a session. app
// may be "" when the lookup failed; it then gets no exemption.
func siteBlocked(name, app string) bool {
	if name == "" {
		return false
	}
	name = cleanName(name)
	for _, r := range rules {
		if !matches(name, r.sites) || matches(name, r.open) {
			continue
		}
		if app != "" && has(r.exempt, app) {
			continue
		}
		return true
	}
	return false
}
