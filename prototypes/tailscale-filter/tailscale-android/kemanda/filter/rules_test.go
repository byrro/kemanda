// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package filter

import "testing"

func TestSiteBlocked(t *testing.T) {
	const (
		chrome  = "com.android.chrome"
		ytMusic = "com.google.android.apps.youtube.music"
	)
	tests := []struct {
		name, app string
		want      bool
	}{
		// YouTube's sites.
		{"www.youtube.com", chrome, true},
		{"m.youtube.com", chrome, true},
		{"youtube.com.", chrome, true},
		{"youtu.be", chrome, true},
		{"www.youtube-nocookie.com", chrome, true},
		{"www.youtube.com", "", true},
		// Open parts and shared servers.
		{"music.youtube.com", chrome, false},
		{"accounts.youtube.com", chrome, false},
		{"rr1---sn-abc.googlevideo.com", chrome, false},
		{"i.ytimg.com", chrome, false},
		{"youtubei.googleapis.com", chrome, false},
		// YouTube Music's app may use YouTube's sites.
		{"www.youtube.com", ytMusic, false},
		// Facebook: only the names people browse.
		{"facebook.com", chrome, true},
		{"www.facebook.com", chrome, true},
		{"m.facebook.com", chrome, true},
		{"fb.watch", chrome, true},
		{"graph.facebook.com", chrome, false},
		{"l.facebook.com", chrome, false},
		{"connect.facebook.net", chrome, false},
		{"static.xx.fbcdn.net", chrome, false},
		// Unrelated.
		{"accounts.google.com", chrome, false},
		{"notyoutube.com", chrome, false},
		{"", chrome, false},
	}
	for _, tt := range tests {
		if got := siteBlocked(tt.name, tt.app); got != tt.want {
			t.Errorf("siteBlocked(%q, %q) = %v, want %v", tt.name, tt.app, got, tt.want)
		}
		if got := siteName(tt.name); tt.want && !got {
			t.Errorf("siteName(%q) = false for a blocked name", tt.name)
		}
	}
}

func TestDistractionApp(t *testing.T) {
	for app, want := range map[string]bool{
		"com.google.android.youtube":            true,
		"com.facebook.katana":                   true,
		"com.google.android.apps.youtube.music": false,
		"com.facebook.orca":                     false, // Messenger
		"":                                      false,
	} {
		if got := distractionApp(app); got != want {
			t.Errorf("distractionApp(%q) = %v, want %v", app, got, want)
		}
	}
}

func TestYouTubeMusicAppOnly(t *testing.T) {
	SetYouTubeMusicWeb(false)
	defer SetYouTubeMusicWeb(true)
	const chrome = "com.android.chrome"
	for _, tt := range []struct {
		name, app string
		want      bool
	}{
		{"music.youtube.com", chrome, true},
		{"rr1---sn-abc.googlevideo.com", chrome, true},
		{"i.ytimg.com", chrome, true},
		{"youtubei.googleapis.com", chrome, true},
		{"accounts.youtube.com", chrome, false},
		{"rr1---sn-abc.googlevideo.com", ytMusicApp, false},
		{"youtubei.googleapis.com", ytMusicApp, false},
		{"www.facebook.com", chrome, true},
	} {
		if got := siteBlocked(tt.name, tt.app); got != tt.want {
			t.Errorf("app only: siteBlocked(%q, %q) = %v, want %v", tt.name, tt.app, got, tt.want)
		}
	}
	if YouTubeMusicWeb() {
		t.Error("YouTubeMusicWeb() = true after switching it off")
	}
}
