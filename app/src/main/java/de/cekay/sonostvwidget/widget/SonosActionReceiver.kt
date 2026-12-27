package de.cekay.sonostvwidget.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.cekay.sonostvwidget.MainActivity
import de.cekay.sonostvwidget.sonos.SonosController
import de.cekay.sonostvwidget.sonos.SonosPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class SonosActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext
        SonosPreferences.init(appContext)

        if (action == ACTION_LOCK_NOTIF_DISMISSED) {
            val current = SonosPreferences.getConfig(appContext)
            if (current.lockNotificationEnabled) {
                SonosPreferences.saveConfig(appContext, current.copy(lockNotificationEnabled = false))
            }
            return
        }

        val pendingResult = goAsync()
        receiverScope.launch {
            try {
                withTimeoutOrNull(4500L) {
                    val config = SonosPreferences.getConfig(appContext)
                    when (action) {
                        ACTION_VOL_DOWN_LARGE ->
                            SonosController.adjustVolumeByDelta(appContext, -config.stepLarge)
                        ACTION_VOL_DOWN_SMALL ->
                            SonosController.adjustVolumeByDelta(appContext, -config.stepSmall)
                        ACTION_VOL_UP_SMALL ->
                            SonosController.adjustVolumeByDelta(appContext, +config.stepSmall)
                        ACTION_VOL_UP_LARGE ->
                            SonosController.adjustVolumeByDelta(appContext, +config.stepLarge)
                        ACTION_TOGGLE_MUTE ->
                            SonosController.toggleMute(appContext)
                        ACTION_TOGGLE_NIGHT ->
                            SonosController.toggleNightMode(appContext)
                        ACTION_TOGGLE_SPEECH ->
                            SonosController.toggleSpeechEnhancement(appContext)
                        ACTION_REFRESH,
                        Intent.ACTION_BOOT_COMPLETED,
                        Intent.ACTION_MY_PACKAGE_REPLACED -> {
                            SonosSurfaceUpdater.refreshAllSurfaces(appContext)
                            if (config.isConfigured) {
                                SonosController.refreshState(appContext)
                            }
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        const val ACTION_VOL_DOWN_LARGE = "de.cekay.sonostvwidget.ACTION_VOL_DOWN_LARGE"
        const val ACTION_VOL_DOWN_SMALL = "de.cekay.sonostvwidget.ACTION_VOL_DOWN_SMALL"
        const val ACTION_VOL_UP_SMALL = "de.cekay.sonostvwidget.ACTION_VOL_UP_SMALL"
        const val ACTION_VOL_UP_LARGE = "de.cekay.sonostvwidget.ACTION_VOL_UP_LARGE"
        const val ACTION_TOGGLE_MUTE = "de.cekay.sonostvwidget.ACTION_TOGGLE_MUTE"
        const val ACTION_TOGGLE_NIGHT = "de.cekay.sonostvwidget.ACTION_TOGGLE_NIGHT"
        const val ACTION_TOGGLE_SPEECH = "de.cekay.sonostvwidget.ACTION_TOGGLE_SPEECH"
        const val ACTION_REFRESH = "de.cekay.sonostvwidget.ACTION_REFRESH"
        const val ACTION_LOCK_NOTIF_DISMISSED = "de.cekay.sonostvwidget.ACTION_LOCK_NOTIF_DISMISSED"

        fun broadcastPendingIntent(
            context: Context,
            action: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, SonosActionReceiver::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun overlayOrSetupPendingIntent(
            context: Context,
            requestCode: Int
        ): PendingIntent {
            val config = SonosPreferences.getConfig(context)
            val targetClass = if (config.isConfigured) {
                LockScreenOverlayActivity::class.java
            } else {
                MainActivity::class.java
            }
            val intent = Intent(context, targetClass).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
