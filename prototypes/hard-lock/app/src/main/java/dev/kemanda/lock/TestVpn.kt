// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor

/**
 * Test only: a VPN that takes every app's traffic, this app's too, and drops it. It's the worst
 * case for setup with no computer, to check that pairing with this phone's own Wireless
 * debugging doesn't depend on the network a VPN controls. Start it from adb after
 * `appops set dev.kemanda.lock ACTIVATE_VPN allow` (see [AdbControl]).
 */
class TestVpn : VpnService() {
  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      tun?.close()
      tun = null
      Lock.log(this, "test VPN off")
      stopSelf()
      return START_NOT_STICKY
    }
    if (tun == null) {
      tun = Builder().setSession("Kemanda test VPN (drops everything)")
          .addAddress("10.111.0.2", 32).addRoute("0.0.0.0", 0)
          .addAddress("fd00:111::2", 128).addRoute("::", 0)
          .establish()
      Lock.log(this, "test VPN on: ${tun != null}")
    }
    return START_STICKY
  }

  override fun onRevoke() {
    tun?.close()
    tun = null
    super.onRevoke()
  }

  companion object {
    const val ACTION_STOP = "dev.kemanda.lock.testvpn.STOP"
    // Packets written to the tunnel are never read, so they go nowhere.
    private var tun: ParcelFileDescriptor? = null
  }
}
