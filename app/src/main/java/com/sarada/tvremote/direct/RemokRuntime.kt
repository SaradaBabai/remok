package com.sarada.tvremote.direct

import android.content.Context
import android.content.SharedPreferences

/**
 * Shared singleton holding live TV / ADB / Cast instances so MainActivity,
 * Lock-Screen Media Notification, Home Widget, and Quick Settings Tile share
 * the active sockets when the app is alive and reconnect cleanly when cold-started.
 */
object RemokRuntime {
    @Volatile private var directTvInstance: DirectTvClient? = null
    @Volatile private var directAdbInstance: DirectAdbClient? = null
    @Volatile private var castServerInstance: LocalMediaCastServer? = null

    fun directTv(context: Context): DirectTvClient {
        return directTvInstance ?: synchronized(this) {
            directTvInstance ?: DirectTvClient(context.applicationContext).also { directTvInstance = it }
        }
    }

    fun directAdb(context: Context): DirectAdbClient {
        return directAdbInstance ?: synchronized(this) {
            directAdbInstance ?: DirectAdbClient(context.applicationContext).also { directAdbInstance = it }
        }
    }

    fun castServer(context: Context): LocalMediaCastServer {
        return castServerInstance ?: synchronized(this) {
            castServerInstance ?: LocalMediaCastServer(context.applicationContext).also { castServerInstance = it }
        }
    }
}

object RemokPrefs {
    private const val PREFS = "tv_remote_prefs"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isAutoTailscaleEnabled(context: Context): Boolean =
        prefs(context).getBoolean("auto_tailscale_connect", true)

    fun setAutoTailscaleEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("auto_tailscale_connect", enabled).apply()
    }

    fun isAutoTailscaleDisconnectEnabled(context: Context): Boolean =
        prefs(context).getBoolean("auto_tailscale_disconnect", false)

    fun setAutoTailscaleDisconnectEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("auto_tailscale_disconnect", enabled).apply()
    }

    fun isLockScreenControlsEnabled(context: Context): Boolean =
        prefs(context).getBoolean("lock_screen_controls", true)

    fun setLockScreenControlsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("lock_screen_controls", enabled).apply()
    }

    fun isHapticsEnabled(context: Context): Boolean =
        prefs(context).getBoolean("haptics_enabled", true)

    fun setHapticsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("haptics_enabled", enabled).apply()
    }

    fun getMovieSceneTarget(context: Context): String =
        prefs(context).getString("scene_movie_target", "https://www.youtube.com") ?: "https://www.youtube.com"

    fun setMovieSceneTarget(context: Context, target: String) {
        prefs(context).edit().putString("scene_movie_target", target.trim()).apply()
    }

    fun getBedtimeSleepMinutes(context: Context): Int =
        prefs(context).getInt("scene_bedtime_mins", 30).coerceIn(5, 180)

    fun setBedtimeSleepMinutes(context: Context, mins: Int) {
        prefs(context).edit().putInt("scene_bedtime_mins", mins.coerceIn(5, 180)).apply()
    }
}
