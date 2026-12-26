package com.sarada.tvremote.system

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import android.widget.Toast
import com.sarada.tvremote.MainActivity
import com.sarada.tvremote.R
import com.sarada.tvremote.direct.RemokPrefs
import com.sarada.tvremote.direct.RemokRuntime
import com.sarada.tvremote.direct.TailscaleHelper
import com.sarada.tvremote.direct.WakeOnLan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object RemokActions {
    const val ACTION_SEND_KEY = "com.sarada.tvremote.action.SEND_KEY"
    const val EXTRA_KEYCODE = "keycode"
}

/**
 * Handles TV key presses from the Lock-Screen Media Notification, Home Screen Widget,
 * and Android Quick Settings Tile without requiring the main UI to be open.
 */
class TvRemoteActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RemokActions.ACTION_SEND_KEY) return
        val keycode = intent.getStringExtra(RemokActions.EXTRA_KEYCODE) ?: return
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val tv = RemokRuntime.directTv(appCtx)
                if (tv.state.value.state != "connected") {
                    val snap = TailscaleHelper.inspect(appCtx)
                    if (snap.lanIp == null && snap.tailscaleIp == null && snap.tailscaleInstalled &&
                        RemokPrefs.isAutoTailscaleEnabled(appCtx)
                    ) {
                        TailscaleHelper.connectVpn(appCtx)
                    }
                    if (keycode == "KEYCODE_POWER") {
                        val mac = WakeOnLan.savedMac(appCtx)
                        if (mac.isNotBlank()) {
                            runCatching { WakeOnLan.sendMagicPacket(mac, tv.savedHost) }
                        }
                    }
                    runCatching { tv.connectIfSaved() }
                }
                tv.sendKey(keycode)
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Persistent Lock-Screen & Notification Shade TV Media Controller using native Notification.MediaStyle.
 */
object TvMediaNotifier {
    private const val CHANNEL_ID = "remok_media_controls"
    private const val NOTIF_ID = 4201

    fun canPost(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun update(
        context: Context,
        enabled: Boolean,
        tvName: String,
        isConnectedOrDemo: Boolean,
        isOn: Boolean?,
        isPlaying: Boolean,
        mediaTitle: String?,
        appName: String?,
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (!enabled || !isConnectedOrDemo || !canPost(context)) {
            nm.cancel(NOTIF_ID)
            return
        }

        val ch = NotificationChannel(
            CHANNEL_ID,
            "TV Media & Lock-Screen Controls",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Quick Play/Pause, Next, Volume, and Power controls for your TV"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = mediaTitle?.takeIf { it.isNotBlank() }
            ?: appName?.takeIf { it.isNotBlank() }
            ?: if (isOn == false) "TV Standby" else tvName
        val subtitle = buildString {
            append(tvName)
            if (!appName.isNullOrBlank() && appName != title) append(" • $appName")
            if (isOn == false) append(" • Standby")
        }

        val prevAction = keyAction(context, 1, android.R.drawable.ic_media_previous, "Previous", "KEYCODE_MEDIA_PREVIOUS")
        val playIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playLabel = if (isPlaying) "Pause" else "Play"
        val playAction = keyAction(context, 2, playIcon, playLabel, "KEYCODE_MEDIA_PLAY_PAUSE")
        val nextAction = keyAction(context, 3, android.R.drawable.ic_media_next, "Next", "KEYCODE_MEDIA_NEXT")
        val muteAction = keyAction(context, 4, android.R.drawable.ic_lock_silent_mode, "Mute", "KEYCODE_MUTE")
        val powerAction = keyAction(context, 5, android.R.drawable.ic_lock_power_off, "Power", "KEYCODE_POWER")

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_remok)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openPi)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(prevAction)
            .addAction(playAction)
            .addAction(nextAction)
            .addAction(muteAction)
            .addAction(powerAction)
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2))

        nm.notify(NOTIF_ID, builder.build())
    }

    fun dismiss(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIF_ID)
    }

    private fun keyAction(
        context: Context,
        reqCode: Int,
        iconRes: Int,
        label: String,
        keycode: String,
    ): Notification.Action {
        val intent = Intent(context, TvRemoteActionReceiver::class.java).apply {
            action = RemokActions.ACTION_SEND_KEY
            putExtra(RemokActions.EXTRA_KEYCODE, keycode)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(Icon.createWithResource(context, iconRes), label, pi).build()
    }
}

/**
 * 4x1 Dark NOX Home Screen Widget for 1-tap Power, Volume, Mute & Play/Pause.
 */
class RemokWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.remok_widget)

            val launchIntent = Intent(context, MainActivity::class.java)
            val launchPi = PendingIntent.getActivity(
                context,
                100,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_open_app, launchPi)
            views.setOnClickPendingIntent(R.id.widget_btn_power, keyPendingIntent(context, 101, "KEYCODE_POWER"))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_down, keyPendingIntent(context, 102, "KEYCODE_VOLUME_DOWN"))
            views.setOnClickPendingIntent(R.id.widget_btn_mute, keyPendingIntent(context, 103, "KEYCODE_MUTE"))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_up, keyPendingIntent(context, 104, "KEYCODE_VOLUME_UP"))
            views.setOnClickPendingIntent(R.id.widget_btn_play, keyPendingIntent(context, 105, "KEYCODE_MEDIA_PLAY_PAUSE"))

            appWidgetManager.updateAppWidget(id, views)
        }
    }

    private fun keyPendingIntent(context: Context, reqCode: Int, keycode: String): PendingIntent {
        val intent = Intent(context, TvRemoteActionReceiver::class.java).apply {
            action = RemokActions.ACTION_SEND_KEY
            putExtra(RemokActions.EXTRA_KEYCODE, keycode)
        }
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/**
 * Android Quick Settings Tile for 1-swipe TV Power / Wake from anywhere.
 */
class RemokTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tv = RemokRuntime.directTv(applicationContext).state.value
        val tile = qsTile ?: return
        tile.label = tv.tvName?.takeIf { it.isNotBlank() } ?: "Remok TV"
        tile.subtitle = when {
            tv.state == "connected" && tv.isOn == true -> "TV ON"
            tv.state == "connected" && tv.isOn == false -> "Standby"
            else -> "Tap Power"
        }
        tile.state = if (tv.state == "connected" && tv.isOn == true) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val appCtx = applicationContext
        Toast.makeText(appCtx, "Sending TV Power / Wake...", Toast.LENGTH_SHORT).show()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val tv = RemokRuntime.directTv(appCtx)
                if (tv.state.value.state != "connected") {
                    val mac = WakeOnLan.savedMac(appCtx)
                    if (mac.isNotBlank()) {
                        runCatching { WakeOnLan.sendMagicPacket(mac, tv.savedHost) }
                    }
                    runCatching { tv.connectIfSaved() }
                }
                tv.sendKey("KEYCODE_POWER")
            } catch (_: Exception) {}
        }
    }
}
