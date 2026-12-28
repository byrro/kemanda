// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.softlock

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import java.io.File
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

/** Why an app is or isn't a distraction. */
data class Verdict(
    val pkg: String,
    val label: String,
    /** Known distraction name from the built-in list, or null. */
    val known: String?,
    /** The app declares the "game" category (or the older isGame flag). */
    val declaredGame: Boolean,
    /** Game engine found in the app's files, or null. */
    val engine: String?,
    /** User's fix for a wrong match, or null. */
    val override: Boolean?,
    val launcher: Boolean,
    val system: Boolean,
    val scanMs: Long,
    val nativeLibs: List<String>,
) {
  val automatic: Boolean
    get() = known != null || declaredGame || engine != null

  val blocked: Boolean
    get() = override ?: automatic

  val reason: String
    get() =
        when {
          override == true -> "blocked by you"
          override == false -> if (automatic) "allowed by you (was: ${autoReason()})" else "allowed by you"
          else -> autoReason()
        }

  private fun autoReason(): String =
      when {
        known != null -> "known distraction ($known)"
        declaredGame && engine != null -> "game (declared, $engine)"
        declaredGame -> "game (declared)"
        engine != null -> "game engine ($engine)"
        else -> "not a distraction"
      }

  fun toJson(): JSONObject =
      JSONObject().apply {
        put("pkg", pkg)
        put("label", label)
        put("known", known ?: JSONObject.NULL)
        put("declaredGame", declaredGame)
        put("engine", engine ?: JSONObject.NULL)
        put("override", override ?: JSONObject.NULL)
        put("blocked", blocked)
        put("launcher", launcher)
        put("system", system)
        put("scanMs", scanMs)
        put("nativeLibs", JSONArray(nativeLibs))
      }
}

object Classifier {
  /** Built-in list of known distractions: package to name. */
  val KNOWN: Map<String, String> =
      mapOf(
          "com.instagram.android" to "Instagram",
          "com.instagram.lite" to "Instagram",
          "com.instagram.barcelona" to "Threads",
          "com.facebook.katana" to "Facebook",
          "com.facebook.lite" to "Facebook",
          "com.zhiliaoapp.musically" to "TikTok",
          "com.ss.android.ugc.trill" to "TikTok",
          "com.zhiliaoapp.musically.go" to "TikTok",
          "com.google.android.youtube" to "YouTube",
          "com.twitter.android" to "X",
          "com.reddit.frontpage" to "Reddit",
          "com.snapchat.android" to "Snapchat",
          "com.pinterest" to "Pinterest",
          "com.kwai.video" to "Kwai",
          "com.tumblr" to "Tumblr",
          "xyz.blueskyweb.app" to "Bluesky",
          "tv.twitch.android.app" to "Twitch",
          "com.ninegag.android.app" to "9GAG",
      )

  /** Native libraries that give away a game engine. */
  private val ENGINE_LIBS: Map<String, String> =
      mapOf(
          "libunity.so" to "Unity",
          "libil2cpp.so" to "Unity",
          "libUE4.so" to "Unreal",
          "libUnreal.so" to "Unreal",
          "libgodot_android.so" to "Godot",
          "libcocos2dcpp.so" to "Cocos",
          "libcocos2djs.so" to "Cocos",
          "libcocos2dlua.so" to "Cocos",
          "libcocos.so" to "Cocos",
          "libcocos2dx.so" to "Cocos",
          "libyoyo.so" to "GameMaker",
          "libdmengine.so" to "Defold",
          "libcorona.so" to "Solar2D",
          "libgdx.so" to "libGDX",
          "liblove.so" to "LÖVE",
          // Game audio engines: a weaker hint, but almost only games ship them.
          "libfmod.so" to "FMOD audio",
          "libfmodL.so" to "FMOD audio",
          "libfmodstudio.so" to "FMOD audio",
          "libAkSoundEngine.so" to "Wwise audio",
      )

  /** Asset folders that give away an engine when the libraries live elsewhere. */
  private val ENGINE_ASSETS: List<Pair<String, String>> =
      listOf("assets/bin/Data/" to "Unity", "assets/UE4Game/" to "Unreal", "assets/UnrealGame/" to "Unreal")

  private class Cached(val updated: Long, val verdict: Verdict)

  private val cache = HashMap<String, Cached>()

  /** Packages with a launcher icon, the only ones Kemanda can see. */
  fun launcherPackages(ctx: Context): List<String> {
    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return ctx.packageManager
        .queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(0))
        .map { it.activityInfo.packageName }
        .distinct()
  }

  /** Cached by package and last update time, so a reinstall or update is checked again. */
  fun verdict(ctx: Context, pkg: String): Verdict {
    val pm = ctx.packageManager
    val updated =
        try {
          pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0)).lastUpdateTime
        } catch (e: PackageManager.NameNotFoundException) {
          -1L
        }
    synchronized(cache) {
      cache[pkg]?.let { if (it.updated == updated) return it.verdict.copy(override = Store.override(pkg)) }
    }
    val v = classify(ctx, pkg)
    synchronized(cache) { cache[pkg] = Cached(updated, v) }
    return v
  }

  fun forget(pkg: String) {
    synchronized(cache) { cache.remove(pkg) }
  }

  private fun classify(ctx: Context, pkg: String): Verdict {
    val start = SystemClock.elapsedRealtime()
    val pm = ctx.packageManager
    val ai: ApplicationInfo? =
        try {
          pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
        } catch (e: PackageManager.NameNotFoundException) {
          null // not visible to us (no launcher icon) or gone
        }
    if (ai == null) {
      return Verdict(pkg, pkg, KNOWN[pkg], false, null, Store.override(pkg), false, false,
          SystemClock.elapsedRealtime() - start, emptyList())
    }
    @Suppress("DEPRECATION")
    val declaredGame = ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
    val libs = sortedSetOf<String>()
    var engine: String? = null
    // Base APK plus split APKs: with app bundles, native libraries sit in a split.
    val apks = listOfNotNull(ai.sourceDir) + (ai.splitSourceDirs?.toList() ?: emptyList())
    for (path in apks) {
      try {
        ZipFile(path).use { z ->
          val en = z.entries()
          while (en.hasMoreElements()) {
            val name = en.nextElement().name
            if (name.startsWith("lib/") && name.endsWith(".so")) {
              val file = name.substringAfterLast('/')
              libs.add(file)
              if (engine == null) engine = ENGINE_LIBS[file]
            } else if (engine == null && name.startsWith("assets/")) {
              engine = ENGINE_ASSETS.firstOrNull { name.startsWith(it.first) }?.second
            }
          }
        }
      } catch (e: Exception) {
        Store.log("scan_error", mapOf("pkg" to pkg, "path" to path, "error" to e.toString()))
      }
    }
    // Libraries extracted at install time (older apps).
    ai.nativeLibraryDir?.let { dir ->
      File(dir).list()?.forEach { f ->
        libs.add(f)
        if (engine == null) engine = ENGINE_LIBS[f]
      }
    }
    return Verdict(
        pkg = pkg,
        label = pm.getApplicationLabel(ai).toString(),
        known = KNOWN[pkg],
        declaredGame = declaredGame,
        engine = engine,
        override = Store.override(pkg),
        launcher = pm.getLaunchIntentForPackage(pkg) != null,
        system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
        scanMs = SystemClock.elapsedRealtime() - start,
        nativeLibs = libs.take(60),
    )
  }
}
