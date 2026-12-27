package de.cekay.sonostvwidget.widget

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import de.cekay.sonostvwidget.R
import de.cekay.sonostvwidget.sonos.SonosConfig
import de.cekay.sonostvwidget.sonos.SonosLiveState

object SonosLockNotificationManager {

    const val CHANNEL_ID = "sonos_tv_lockscreen_widget_channel"
    const val NOTIFICATION_ID = 4101

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sonos TV Sperrbildschirm-Steuerleiste",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Zeigt den direkten Sonos-TV-Lautstärkeregler lautlos auf dem Sperrbildschirm an."
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun syncWithConfig(context: Context, config: SonosConfig, state: SonosLiveState) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        if (!config.lockNotificationEnabled || !config.isConfigured || !hasNotificationPermission(context)) {
            nm.cancel(NOTIFICATION_ID)
            return
        }

        ensureChannel(context)
        val notification = buildLockScreenWidgetNotification(context, config, state)
        nm.notify(NOTIFICATION_ID, notification)
    }

    private fun buildLockScreenWidgetNotification(
        context: Context,
        config: SonosConfig,
        state: SonosLiveState
    ): Notification {
        val volLabel = if (state.isMuted) "STUMM" else "${state.volume}%"
        val compactTitle = "${config.displayTitle} · $volLabel"
        val subtitle = buildList {
            if (state.isMuted) add("Ton stummgeschaltet")
            else add(state.transportLabel)
            if (state.nightMode == true) add("Nacht")
            if (state.speechEnhance == true) add("Sprache+")
        }.joinToString(" · ")

        val overlayIntent = SonosActionReceiver.overlayOrSetupPendingIntent(context, 300)
        val muteIntent = SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_TOGGLE_MUTE, 301)
        val downSmallIntent = SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_DOWN_SMALL, 302)
        val upSmallIntent = SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_UP_SMALL, 303)
        val downLargeIntent = SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_DOWN_LARGE, 304)
        val upLargeIntent = SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_UP_LARGE, 305)
        val nightIntent = SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_TOGGLE_NIGHT, 306)
        val dismissIntent = SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_LOCK_NOTIF_DISMISSED, 307)

        val compactViews = RemoteViews(context.packageName, R.layout.notification_sonos_compact).apply {
            setTextViewText(R.id.notif_room_title, compactTitle)
            setTextViewText(R.id.notif_subtitle, subtitle)
            setImageViewResource(
                R.id.img_notif_mute,
                if (state.isMuted) R.drawable.ic_vol_mute else R.drawable.ic_vol_up
            )
            setInt(
                R.id.btn_notif_mute,
                "setBackgroundResource",
                if (state.isMuted) R.drawable.bg_widget_btn_muted else R.drawable.bg_widget_btn
            )
            setOnClickPendingIntent(R.id.notif_header_tap, overlayIntent)
            setOnClickPendingIntent(R.id.btn_notif_mute, muteIntent)
            setOnClickPendingIntent(R.id.btn_notif_down, downSmallIntent)
            setOnClickPendingIntent(R.id.btn_notif_up, upSmallIntent)
            setOnClickPendingIntent(R.id.btn_notif_slider, overlayIntent)
        }

        val expandedViews = RemoteViews(context.packageName, R.layout.notification_sonos_expanded).apply {
            setTextViewText(R.id.notif_exp_title, config.displayTitle)
            setTextViewText(R.id.notif_exp_subtitle, subtitle)
            setTextViewText(R.id.notif_exp_volume, volLabel)
            setTextColor(
                R.id.notif_exp_volume,
                if (state.isMuted) 0xFFEF4444.toInt() else 0xFFF59E0B.toInt()
            )
            setProgressBar(R.id.notif_exp_bar, 100, state.volume.coerceIn(0, 100), false)
            setImageViewResource(
                R.id.img_notif_exp_mute,
                if (state.isMuted) R.drawable.ic_vol_mute else R.drawable.ic_vol_up
            )
            setInt(
                R.id.btn_notif_exp_mute,
                "setBackgroundResource",
                if (state.isMuted) R.drawable.bg_widget_btn_muted else R.drawable.bg_widget_btn
            )
            setInt(
                R.id.btn_notif_exp_night,
                "setBackgroundResource",
                if (state.nightMode == true) R.drawable.bg_widget_btn_accent else R.drawable.bg_widget_btn
            )
            setTextViewText(R.id.btn_notif_exp_down_large, "−${config.stepLarge}")
            setTextViewText(R.id.btn_notif_exp_up_large, "+${config.stepLarge}")

            setOnClickPendingIntent(R.id.notif_exp_header, overlayIntent)
            setOnClickPendingIntent(R.id.btn_notif_exp_slider, overlayIntent)
            setOnClickPendingIntent(R.id.btn_notif_exp_mute, muteIntent)
            setOnClickPendingIntent(R.id.btn_notif_exp_down_large, downLargeIntent)
            setOnClickPendingIntent(R.id.btn_notif_exp_down_small, downSmallIntent)
            setOnClickPendingIntent(R.id.btn_notif_exp_up_small, upSmallIntent)
            setOnClickPendingIntent(R.id.btn_notif_exp_up_large, upLargeIntent)
            setOnClickPendingIntent(R.id.btn_notif_exp_night, nightIntent)
        }

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tv_speaker)
            .setContentTitle(compactTitle)
            .setContentText(subtitle)
            .setContentIntent(overlayIntent)
            .setDeleteIntent(dismissIntent)
            .setCustomContentView(compactViews)
            .setCustomBigContentView(expandedViews)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
    }
}
