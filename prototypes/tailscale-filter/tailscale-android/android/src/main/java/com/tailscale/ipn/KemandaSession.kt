// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package com.tailscale.ipn

import android.content.Context
import androidx.core.content.edit
import libtailscale.Libtailscale

/**
 * The prototype's session switch, saved so it survives the app being killed and restarted (see
 * KemandaWatchdog) and reinstalls. Without this, every restart would block YouTube and Facebook.
 */
object KemandaSession {
  private const val PREFS = "kemanda_session"
  private const val ON = "on"

  fun set(context: Context, on: Boolean) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(ON, on) }
    Libtailscale.setFilterSession(on)
  }

  /** Hands the saved switch to the filter. Call before the Go backend starts. */
  fun restore(context: Context) {
    Libtailscale.setFilterSession(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ON, false))
  }
}
