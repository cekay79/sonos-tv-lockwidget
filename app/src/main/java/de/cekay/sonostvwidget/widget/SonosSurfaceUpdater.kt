package de.cekay.sonostvwidget.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import de.cekay.sonostvwidget.R
import de.cekay.sonostvwidget.sonos.SonosConfig
import de.cekay.sonostvwidget.sonos.SonosLiveState
import de.cekay.sonostvwidget.sonos.SonosPreferences

object SonosSurfaceUpdater {

    fun refreshAllSurfaces(context: Context) {
        val appContext = context.applicationContext
        val config = SonosPreferences.getConfig(appContext)
        val state = SonosPreferences.getLiveState(appContext)

        updateFullWidgets(appContext, config, state)
        updateCompactWidgets(appContext, config, state)
        SonosLockNotificationManager.syncWithConfig(appContext, config, state)
        SonosMediaVolumeService.syncWithConfig(appContext, config, state)

        try {
            TileService.requestListeningState(
                appContext,
                ComponentName(appContext, SonosVolumeTileService::class.java)
            )
        } catch (_: Throwable) {
        }
    }

    fun updateFullWidgets(
        context: Context,
        config: SonosConfig = SonosPreferences.getConfig(context),
        state: SonosLiveState = SonosPreferences.getLiveState(context)
    ) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, SonosVolumeWidgetProvider::class.java)
        )
        if (ids.isEmpty()) return

        for (widgetId in ids) {
            val views = buildFullWidgetRemoteViews(context, config, state)
            manager.updateAppWidget(widgetId, views)
        }
    }

    fun updateCompactWidgets(
        context: Context,
        config: SonosConfig = SonosPreferences.getConfig(context),
        state: SonosLiveState = SonosPreferences.getLiveState(context)
    ) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, SonosCompactLockWidgetProvider::class.java)
        )
        if (ids.isEmpty()) return

        for (widgetId in ids) {
            val views = buildCompactWidgetRemoteViews(context, config, state)
            manager.updateAppWidget(widgetId, views)
        }
    }

    fun buildFullWidgetRemoteViews(
        context: Context,
        config: SonosConfig,
        state: SonosLiveState
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_sonos_full)

        val title = if (config.isConfigured) {
            config.displayTitle
        } else {
            "Sonos TV verbinden"
        }

        val badges = buildList {
            if (!config.isConfigured) {
                add("Tippe zum Einrichten im WLAN")
            } else {
                if (state.isMuted) add("Stumm")
                else if (state.reachable) add(state.transportLabel)
                else add("Standby / WLAN prüfen")
                if (state.nightMode == true) add("Nacht")
                if (state.speechEnhance == true) add("Sprache+")
                if (config.useGroupVolume) add("Gruppe")
            }
        }.joinToString(" · ")

        val volDisplay = if (!config.isConfigured) {
            "--%"
        } else if (state.isMuted) {
            "MUTE"
        } else {
            "${state.volume}%"
        }

        views.setTextViewText(R.id.widget_room_title, title)
        views.setTextViewText(R.id.widget_status_subtitle, badges)
        views.setTextViewText(R.id.widget_volume_text, volDisplay)
        views.setTextColor(
            R.id.widget_volume_text,
            if (state.isMuted) 0xFFEF4444.toInt() else 0xFFF59E0B.toInt()
        )

        views.setProgressBar(R.id.widget_volume_bar, 100, state.volume.coerceIn(0, 100), false)

        views.setImageViewResource(
            R.id.img_widget_mute,
            if (state.isMuted) R.drawable.ic_vol_mute else R.drawable.ic_vol_up
        )
        views.setInt(
            R.id.btn_widget_mute,
            "setBackgroundResource",
            if (state.isMuted) R.drawable.bg_widget_btn_muted else R.drawable.bg_widget_btn
        )

        views.setTextViewText(R.id.btn_widget_down_large, "−${config.stepLarge}")
        views.setTextViewText(
            R.id.btn_widget_down_small,
            if (config.stepSmall == 1) "−1" else "−"
        )
        views.setTextViewText(
            R.id.btn_widget_up_small,
            if (config.stepSmall == 1) "+1" else "+"
        )
        views.setTextViewText(R.id.btn_widget_up_large, "+${config.stepLarge}")

        val overlayPending = SonosActionReceiver.overlayOrSetupPendingIntent(context, 100)
        views.setOnClickPendingIntent(R.id.widget_header_area, overlayPending)
        views.setOnClickPendingIntent(R.id.btn_widget_overlay, overlayPending)

        if (config.isConfigured) {
            views.setOnClickPendingIntent(
                R.id.btn_widget_refresh,
                SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_REFRESH, 101)
            )
            views.setOnClickPendingIntent(
                R.id.btn_widget_mute,
                SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_TOGGLE_MUTE, 102)
            )
            views.setOnClickPendingIntent(
                R.id.btn_widget_down_large,
                SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_DOWN_LARGE, 103)
            )
            views.setOnClickPendingIntent(
                R.id.btn_widget_down_small,
                SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_DOWN_SMALL, 104)
            )
            views.setOnClickPendingIntent(
                R.id.btn_widget_up_small,
                SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_UP_SMALL, 105)
            )
            views.setOnClickPendingIntent(
                R.id.btn_widget_up_large,
                SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_UP_LARGE, 106)
            )
        } else {
            views.setOnClickPendingIntent(R.id.btn_widget_refresh, overlayPending)
            views.setOnClickPendingIntent(R.id.btn_widget_mute, overlayPending)
            views.setOnClickPendingIntent(R.id.btn_widget_down_large, overlayPending)
            views.setOnClickPendingIntent(R.id.btn_widget_down_small, overlayPending)
            views.setOnClickPendingIntent(R.id.btn_widget_up_small, overlayPending)
            views.setOnClickPendingIntent(R.id.btn_widget_up_large, overlayPending)
        }

        return views
    }

    fun buildCompactWidgetRemoteViews(
        context: Context,
        config: SonosConfig,
        state: SonosLiveState
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_sonos_compact)

        val volText = if (!config.isConfigured) {
            "TV --%"
        } else if (state.isMuted) {
            "STUMM"
        } else {
            "${state.volume}%"
        }
        val roomLabel = if (config.isConfigured) config.displayTitle else "Einrichten"

        views.setTextViewText(R.id.compact_volume_text, volText)
        views.setTextColor(
            R.id.compact_volume_text,
            if (state.isMuted) 0xFFEF4444.toInt() else 0xFFF59E0B.toInt()
        )
        views.setTextViewText(R.id.compact_room_text, roomLabel)

        val overlayPending = SonosActionReceiver.overlayOrSetupPendingIntent(context, 200)
        views.setOnClickPendingIntent(R.id.btn_compact_center, overlayPending)

        if (config.isConfigured) {
            views.setOnClickPendingIntent(
                R.id.btn_compact_down,
                SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_DOWN_SMALL, 201)
            )
            views.setOnClickPendingIntent(
                R.id.btn_compact_up,
                SonosActionReceiver.broadcastPendingIntent(context, SonosActionReceiver.ACTION_VOL_UP_SMALL, 202)
            )
        } else {
            views.setOnClickPendingIntent(R.id.btn_compact_down, overlayPending)
            views.setOnClickPendingIntent(R.id.btn_compact_up, overlayPending)
        }

        return views
    }
}
