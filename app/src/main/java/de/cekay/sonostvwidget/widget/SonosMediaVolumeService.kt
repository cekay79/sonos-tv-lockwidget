package de.cekay.sonostvwidget.widget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.core.content.ContextCompat
import de.cekay.sonostvwidget.R
import de.cekay.sonostvwidget.logging.LogLevel
import de.cekay.sonostvwidget.logging.RemoteDebugLogger
import de.cekay.sonostvwidget.sonos.SonosConfig
import de.cekay.sonostvwidget.sonos.SonosController
import de.cekay.sonostvwidget.sonos.SonosLiveState
import de.cekay.sonostvwidget.sonos.SonosPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Optional Lock Screen Media / Samsung Now Bar & Hardware Volume Rocker service.
 * When enabled by the user, exposes an active remote [MediaSession] with [VolumeProvider]
 * so physical smartphone volume buttons and Android's native Lock Screen Media Card
 * control the Sonos TV Soundbar directly without unlocking.
 */
class SonosMediaVolumeService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var mediaSession: MediaSession? = null
    private var volumeProvider: VolumeProvider? = null
    private var currentMaxVol: Int = 75

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannel()
        initMediaSession()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopSelf()
            return START_NOT_STICKY
        }

        val config = SonosPreferences.getConfig(this)
        val state = SonosPreferences.getLiveState(this)

        if (!config.isConfigured || !config.hardwareVolumeServiceEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }

        updateSessionAndForeground(config, state)
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Throwable) {
        }
        mediaSession = null
        volumeProvider = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun initMediaSession() {
        val session = MediaSession(this, "SonosTVLockVolumeSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    serviceScope.launch { SonosController.toggleMute(applicationContext) }
                }

                override fun onPause() {
                    serviceScope.launch { SonosController.toggleMute(applicationContext) }
                }

                override fun onSkipToPrevious() {
                    val step = SonosPreferences.getConfig(applicationContext).stepSmall
                    serviceScope.launch { SonosController.adjustVolumeByDelta(applicationContext, -step) }
                }

                override fun onSkipToNext() {
                    val step = SonosPreferences.getConfig(applicationContext).stepSmall
                    serviceScope.launch { SonosController.adjustVolumeByDelta(applicationContext, +step) }
                }

                override fun onCustomAction(action: String, extras: Bundle?) {
                    val cfg = SonosPreferences.getConfig(applicationContext)
                    serviceScope.launch {
                        when (action) {
                            CUSTOM_DOWN_LARGE -> SonosController.adjustVolumeByDelta(applicationContext, -cfg.stepLarge)
                            CUSTOM_DOWN_SMALL -> SonosController.adjustVolumeByDelta(applicationContext, -cfg.stepSmall)
                            CUSTOM_MUTE -> SonosController.toggleMute(applicationContext)
                            CUSTOM_UP_SMALL -> SonosController.adjustVolumeByDelta(applicationContext, +cfg.stepSmall)
                            CUSTOM_UP_LARGE -> SonosController.adjustVolumeByDelta(applicationContext, +cfg.stepLarge)
                        }
                    }
                }
            })
            setSessionActivity(SonosActionReceiver.overlayOrSetupPendingIntent(this@SonosMediaVolumeService, 500))
            isActive = true
        }
        mediaSession = session
    }

    private fun updateSessionAndForeground(config: SonosConfig, state: SonosLiveState) {
        val session = mediaSession ?: return
        val maxLimit = config.maxVolumeLimit.coerceIn(10, 100)
        val clampedVol = state.volume.coerceIn(0, maxLimit)

        if (volumeProvider == null || currentMaxVol != maxLimit) {
            currentMaxVol = maxLimit
            val vp = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, maxLimit, clampedVol) {
                override fun onAdjustVolume(direction: Int) {
                    if (direction == 0) return
                    val step = SonosPreferences.getConfig(applicationContext).stepSmall
                    val delta = if (direction > 0) +step else -step
                    serviceScope.launch {
                        val updated = SonosController.adjustVolumeByDelta(applicationContext, delta)
                        currentVolume = updated.volume.coerceIn(0, maxLimit)
                    }
                }

                override fun onSetVolumeTo(volume: Int) {
                    serviceScope.launch {
                        val updated = SonosController.setExactVolume(applicationContext, volume)
                        currentVolume = updated.volume.coerceIn(0, maxLimit)
                    }
                }
            }
            volumeProvider = vp
            session.setPlaybackToRemote(vp)
        } else {
            volumeProvider?.currentVolume = clampedVol
        }

        val volBadge = if (state.isMuted) "STUMM" else "${state.volume}%"
        val titleText = "${config.displayTitle} · Lautstärke $volBadge"
        val subtitleText = buildList {
            add(if (state.isMuted) "Ton stummgeschaltet" else state.transportLabel)
            if (state.nightMode == true) add("Nachtmodus")
            if (state.speechEnhance == true) add("Sprache+")
            add("Handy-Lautstärketasten aktiv")
        }.joinToString(" · ")

        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, titleText)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitleText)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, -1L)
            .build()
        session.setMetadata(metadata)

        val playbackState = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SKIP_TO_NEXT
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(
                    CUSTOM_DOWN_LARGE,
                    "−${config.stepLarge}",
                    R.drawable.ic_vol_down
                ).build()
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(
                    CUSTOM_MUTE,
                    if (state.isMuted) "Ton an" else "Stumm",
                    if (state.isMuted) R.drawable.ic_vol_mute else R.drawable.ic_vol_up
                ).build()
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(
                    CUSTOM_UP_LARGE,
                    "+${config.stepLarge}",
                    R.drawable.ic_vol_up
                ).build()
            )
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f)
            .build()
        session.setPlaybackState(playbackState)

        val downAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_vol_down),
            "−",
            SonosActionReceiver.broadcastPendingIntent(this, SonosActionReceiver.ACTION_VOL_DOWN_SMALL, 501)
        ).build()

        val muteAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(
                this,
                if (state.isMuted) R.drawable.ic_vol_mute else R.drawable.ic_vol_up
            ),
            if (state.isMuted) "Ton an" else "Stumm",
            SonosActionReceiver.broadcastPendingIntent(this, SonosActionReceiver.ACTION_TOGGLE_MUTE, 502)
        ).build()

        val upAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_vol_up),
            "+",
            SonosActionReceiver.broadcastPendingIntent(this, SonosActionReceiver.ACTION_VOL_UP_SMALL, 503)
        ).build()

        val notification = Notification.Builder(this, MEDIA_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tv_speaker)
            .setContentTitle(titleText)
            .setContentText(subtitleText)
            .setContentIntent(SonosActionReceiver.overlayOrSetupPendingIntent(this, 504))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(downAction)
            .addAction(muteAction)
            .addAction(upAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    MEDIA_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(MEDIA_NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            RemoteDebugLogger.log(
                LogLevel.WARN,
                "MediaVolumeService",
                "Konnte Foreground-Service nicht starten: ${t.message}"
            )
            stopSelf()
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(MEDIA_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            MEDIA_CHANNEL_ID,
            "Sonos TV Lock-Screen Media & Lautstärketasten",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Lock-Screen Media-Player / Now Bar und Steuerung per physischer Lautstärketasten."
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val MEDIA_CHANNEL_ID = "sonos_tv_media_session_channel"
        const val MEDIA_NOTIFICATION_ID = 4102
        const val ACTION_REFRESH_SESSION = "de.cekay.sonostvwidget.ACTION_REFRESH_MEDIA_SESSION"
        const val ACTION_STOP_SERVICE = "de.cekay.sonostvwidget.ACTION_STOP_MEDIA_SESSION"

        private const val CUSTOM_DOWN_LARGE = "CUSTOM_DOWN_LARGE"
        private const val CUSTOM_DOWN_SMALL = "CUSTOM_DOWN_SMALL"
        private const val CUSTOM_MUTE = "CUSTOM_MUTE"
        private const val CUSTOM_UP_SMALL = "CUSTOM_UP_SMALL"
        private const val CUSTOM_UP_LARGE = "CUSTOM_UP_LARGE"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun syncWithConfig(context: Context, config: SonosConfig, state: SonosLiveState) {
            val appContext = context.applicationContext
            if (config.hardwareVolumeServiceEnabled && config.isConfigured) {
                try {
                    val intent = Intent(appContext, SonosMediaVolumeService::class.java).apply {
                        action = ACTION_REFRESH_SESSION
                    }
                    ContextCompat.startForegroundService(appContext, intent)
                } catch (t: Throwable) {
                    // Android 12+ blocks starting FGS from certain background receivers if not already running;
                    // safe to ignore when service isn't running yet.
                    if (isRunning) {
                        RemoteDebugLogger.log(
                            LogLevel.WARN,
                            "MediaVolumeService",
                            "MediaSession-Refresh Hinweis: ${t.message}"
                        )
                    }
                }
            } else if (isRunning) {
                try {
                    appContext.stopService(Intent(appContext, SonosMediaVolumeService::class.java))
                } catch (_: Throwable) {
                }
            }
        }
    }
}
