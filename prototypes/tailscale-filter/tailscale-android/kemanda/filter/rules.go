// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import "strings"

// rule is one distraction, blocked outside a session in two ways:
//
//   - By app: the distraction's own apps can't connect anywhere. The real app
//     also covers or pauses them.
//   - By site: its sites, the names people open in a browser, are refused for
//     every app. Servers it shares with other things, such as YouTube's video
//     servers or Facebook's API, aren't sites, so they stay open; the
//     distraction's own app is already blocked by app.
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
			"youtube.com",
			"youtu.be",
			"youtube-nocookie.com", // privacy-mode embeds
			"youtubekids.com",
			"youtube.googleapis.com", // old embed links
		},
		open: []string{
			"music.youtube.com",    // YouTube Music isn't a distraction by default
			"accounts.youtube.com", // Google's sign-in pages load it
		},
		// YouTube Music's app uses YouTube's servers, www.youtube.com included.
		exempt: []string{"com.google.android.apps.youtube.music"},
		// Shared, so not sites: googlevideo.com (video), ytimg.com and
		// ggpht.com (images), youtubei.googleapis.com (the apps' API).
	},
	{
		name: "Facebook",
		apps: []string{"com.facebook.katana", "com.facebook.lite"},
		// Only the names people browse. The rest of facebook.com is shared:
		// Messenger, Instagram and the Facebook SDK in other apps use its API
		// (graph.facebook.com) and link redirects (l.facebook.com).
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
