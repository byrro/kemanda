// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0

package com.tailscale.ipn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import libtailscale.Libtailscale

/**
 * Turns the prototype's session on or off from a computer, without bringing a screen to the front:
 * `adb shell am broadcast -n dev.kemanda.tsfilter/com.tailscale.ipn.KemandaAdb --ez session false`.
 * `--ez musicweb false` makes YouTube Music work in its app only (default: browsers too).
 * Only senders holding DUMP (adb's shell) get through; see the manifest.
 */
class KemandaAdb : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.hasExtra("session")) {
      Libtailscale.setFilterSession(intent.getBooleanExtra("session", false))
    }
    if (intent.hasExtra("musicweb")) {
      Libtailscale.setFilterYouTubeMusicWeb(intent.getBooleanExtra("musicweb", true))
    }
    resultData =
        "session=${Libtailscale.filterSession()} musicweb=${Libtailscale.filterYouTubeMusicWeb()}"
    Log.i("Kemanda", "from adb: $resultData")
  }
}
