package de.cekay.sonostvwidget.sonos

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import de.cekay.sonostvwidget.logging.LogLevel
import de.cekay.sonostvwidget.logging.RemoteDebugLogger
import de.cekay.sonostvwidget.widget.SonosSurfaceUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object SonosController {

    private val commandMutex = Mutex()

    suspend fun refreshState(context: Context): SonosLiveState = withContext(Dispatchers.IO) {
        val config = SonosPreferences.getConfig(context)
        if (!config.isConfigured) {
            val unconfigured = SonosLiveState(
                reachable = false,
                transportLabel = "Tippe zum Einrichten"
            )
            SonosPreferences.saveLiveState(context, unconfigured)
            SonosSurfaceUpdater.refreshAllSurfaces(context)
            return@withContext unconfigured
        }

        return@withContext executeWithAutoHeal(context, config) { activeConfig ->
            val targetIp = activeConfig.effectiveTargetIp
            val vol = SonosSoapClient.getVolume(targetIp, useGroup = activeConfig.useGroupVolume)
            val muted = SonosSoapClient.getMute(targetIp, useGroup = activeConfig.useGroupVolume)
            val night = if (activeConfig.isTvSoundbar) SonosSoapClient.getNightMode(activeConfig.speakerIp) else null
            val speech = if (activeConfig.isTvSoundbar) SonosSoapClient.getSpeechEnhancement(activeConfig.speakerIp) else null
            val uri = SonosSoapClient.getCurrentTransportUri(activeConfig.coordinatorIp.ifBlank { activeConfig.speakerIp })
            val (tvActive, label) = SonosSoapClient.classifyTransportLabel(uri, activeConfig.isTvSoundbar)

            SonosLiveState(
                volume = vol,
                isMuted = muted,
                nightMode = night,
                speechEnhance = speech,
                isTvInputActive = tvActive,
                transportLabel = label,
                reachable = true,
                lastUpdatedEpochMs = System.currentTimeMillis(),
                lastError = null
            )
        }
    }

    suspend fun adjustVolumeByDelta(
        context: Context,
        delta: Int,
        triggerHaptic: Boolean = true
    ): SonosLiveState = withContext(Dispatchers.IO) {
        val config = SonosPreferences.getConfig(context)
        if (!config.isConfigured) return@withContext SonosPreferences.getLiveState(context)

        if (triggerHaptic && config.hapticFeedbackEnabled) {
            performTickHaptic(context)
        }

        // Optimistic UI update so Lock Screen widget responds in <15ms even on rapid multi-taps
        val previous = SonosPreferences.getLiveState(context)
        val optimisticVol = (previous.volume + delta).coerceIn(0, config.maxVolumeLimit)
        val optimisticState = previous.copy(
            volume = optimisticVol,
            isMuted = if (delta > 0) false else previous.isMuted,
            reachable = true,
            lastError = null
        )
        SonosPreferences.saveLiveState(context, optimisticState)
        SonosSurfaceUpdater.refreshAllSurfaces(context)

        commandMutex.withLock {
            executeWithAutoHeal(context, config) { activeConfig ->
                val targetIp = activeConfig.effectiveTargetIp
                if (delta > 0 && previous.isMuted) {
                    try {
                        SonosSoapClient.setMute(targetIp, desiredMute = false, useGroup = activeConfig.useGroupVolume)
                    } catch (_: Throwable) {
                    }
                }
                val newVol = SonosSoapClient.adjustRelativeVolume(
                    ip = targetIp,
                    delta = delta,
                    maxLimit = activeConfig.maxVolumeLimit,
                    useGroup = activeConfig.useGroupVolume
                )
                SonosPreferences.getLiveState(context).copy(
                    volume = newVol,
                    isMuted = if (delta > 0) false else previous.isMuted,
                    reachable = true,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                    lastError = null
                )
            }
        }
    }

    suspend fun setExactVolume(
        context: Context,
        desiredVolume: Int,
        triggerHaptic: Boolean = false
    ): SonosLiveState = withContext(Dispatchers.IO) {
        val config = SonosPreferences.getConfig(context)
        if (!config.isConfigured) return@withContext SonosPreferences.getLiveState(context)

        if (triggerHaptic && config.hapticFeedbackEnabled) {
            performTickHaptic(context)
        }

        val clamped = desiredVolume.coerceIn(0, config.maxVolumeLimit)
        val previous = SonosPreferences.getLiveState(context)
        SonosPreferences.saveLiveState(
            context,
            previous.copy(volume = clamped, isMuted = false, reachable = true, lastError = null)
        )
        SonosSurfaceUpdater.refreshAllSurfaces(context)

        commandMutex.withLock {
            executeWithAutoHeal(context, config) { activeConfig ->
                val targetIp = activeConfig.effectiveTargetIp
                if (previous.isMuted && clamped > 0) {
                    try {
                        SonosSoapClient.setMute(targetIp, desiredMute = false, useGroup = activeConfig.useGroupVolume)
                    } catch (_: Throwable) {
                    }
                }
                val applied = SonosSoapClient.setVolume(
                    ip = targetIp,
                    desiredVolume = clamped,
                    maxLimit = activeConfig.maxVolumeLimit,
                    useGroup = activeConfig.useGroupVolume
                )
                SonosPreferences.getLiveState(context).copy(
                    volume = applied,
                    isMuted = false,
                    reachable = true,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                    lastError = null
                )
            }
        }
    }

    suspend fun toggleMute(
        context: Context,
        triggerHaptic: Boolean = true
    ): SonosLiveState = withContext(Dispatchers.IO) {
        val config = SonosPreferences.getConfig(context)
        if (!config.isConfigured) return@withContext SonosPreferences.getLiveState(context)

        if (triggerHaptic && config.hapticFeedbackEnabled) {
            performTickHaptic(context)
        }

        val previous = SonosPreferences.getLiveState(context)
        val targetMute = !previous.isMuted
        SonosPreferences.saveLiveState(
            context,
            previous.copy(isMuted = targetMute, reachable = true, lastError = null)
        )
        SonosSurfaceUpdater.refreshAllSurfaces(context)

        commandMutex.withLock {
            executeWithAutoHeal(context, config) { activeConfig ->
                val appliedMute = SonosSoapClient.setMute(
                    ip = activeConfig.effectiveTargetIp,
                    desiredMute = targetMute,
                    useGroup = activeConfig.useGroupVolume
                )
                SonosPreferences.getLiveState(context).copy(
                    isMuted = appliedMute,
                    reachable = true,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                    lastError = null
                )
            }
        }
    }

    suspend fun toggleNightMode(context: Context): SonosLiveState = withContext(Dispatchers.IO) {
        val config = SonosPreferences.getConfig(context)
        if (!config.isConfigured) return@withContext SonosPreferences.getLiveState(context)
        if (config.hapticFeedbackEnabled) performTickHaptic(context)

        val previous = SonosPreferences.getLiveState(context)
        val desired = !(previous.nightMode ?: false)
        commandMutex.withLock {
            executeWithAutoHeal(context, config) { activeConfig ->
                val applied = SonosSoapClient.setNightMode(activeConfig.speakerIp, desired)
                SonosPreferences.getLiveState(context).copy(
                    nightMode = applied,
                    reachable = true,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                    lastError = null
                )
            }
        }
    }

    suspend fun toggleSpeechEnhancement(context: Context): SonosLiveState = withContext(Dispatchers.IO) {
        val config = SonosPreferences.getConfig(context)
        if (!config.isConfigured) return@withContext SonosPreferences.getLiveState(context)
        if (config.hapticFeedbackEnabled) performTickHaptic(context)

        val previous = SonosPreferences.getLiveState(context)
        val desired = !(previous.speechEnhance ?: false)
        commandMutex.withLock {
            executeWithAutoHeal(context, config) { activeConfig ->
                val applied = SonosSoapClient.setSpeechEnhancement(activeConfig.speakerIp, desired)
                SonosPreferences.getLiveState(context).copy(
                    speechEnhance = applied,
                    reachable = true,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                    lastError = null
                )
            }
        }
    }

    suspend fun switchToTvAudio(context: Context): SonosLiveState = withContext(Dispatchers.IO) {
        val config = SonosPreferences.getConfig(context)
        if (!config.isConfigured) return@withContext SonosPreferences.getLiveState(context)
        if (config.hapticFeedbackEnabled) performTickHaptic(context)

        commandMutex.withLock {
            executeWithAutoHeal(context, config) { activeConfig ->
                var uuid = activeConfig.speakerUuid
                if (uuid.isBlank()) {
                    uuid = SonosSoapClient.fetchDeviceDescription(activeConfig.speakerIp)?.uuid.orEmpty()
                    if (uuid.isNotBlank()) {
                        SonosPreferences.saveConfig(context, activeConfig.copy(speakerUuid = uuid))
                    }
                }
                SonosSoapClient.switchToTvInput(activeConfig.speakerIp, uuid)
                SonosPreferences.getLiveState(context).copy(
                    isTvInputActive = true,
                    transportLabel = "TV-Ton aktiv (HDMI / Optisch)",
                    reachable = true,
                    lastUpdatedEpochMs = System.currentTimeMillis(),
                    lastError = null
                )
            }
        }
    }

    fun selectSpeaker(context: Context, speaker: SonosSpeaker) {
        val current = SonosPreferences.getConfig(context)
        val updated = current.copy(
            roomName = speaker.roomName,
            speakerIp = speaker.ip,
            coordinatorIp = speaker.coordinatorIp.ifBlank { speaker.ip },
            speakerUuid = speaker.uuid,
            modelName = speaker.modelName,
            isTvSoundbar = speaker.isTvSoundbar
        )
        SonosPreferences.saveConfig(context, updated)
        RemoteDebugLogger.log(
            LogLevel.INFO,
            "SonosSelect",
            "Sonos-Lautsprecher verbunden: ${speaker.roomName} (${speaker.modelName}) @ ${speaker.ip}"
        )
    }

    private suspend fun executeWithAutoHeal(
        context: Context,
        initialConfig: SonosConfig,
        block: (SonosConfig) -> SonosLiveState
    ): SonosLiveState {
        try {
            val state = block(initialConfig)
            SonosPreferences.saveLiveState(context, state)
            SonosSurfaceUpdater.refreshAllSurfaces(context)
            return state
        } catch (firstError: Throwable) {
            // Attempt automatic IP re-discovery if router DHCP reassigned the Sonos IP
            val healedConfig = tryHealSpeakerIp(context, initialConfig)
            if (healedConfig != null) {
                try {
                    val state = block(healedConfig)
                    SonosPreferences.saveLiveState(context, state)
                    SonosSurfaceUpdater.refreshAllSurfaces(context)
                    return state
                } catch (_: Throwable) {
                }
            }

            RemoteDebugLogger.log(
                LogLevel.WARN,
                "SonosControl",
                "Sonos '${initialConfig.displayTitle}' (${initialConfig.speakerIp}) nicht erreichbar: ${firstError.message}"
            )
            val fallback = SonosPreferences.getLiveState(context).copy(
                reachable = false,
                lastError = "Nicht im WLAN erreichbar (${initialConfig.speakerIp})"
            )
            SonosPreferences.saveLiveState(context, fallback)
            SonosSurfaceUpdater.refreshAllSurfaces(context)
            return fallback
        }
    }

    private suspend fun tryHealSpeakerIp(context: Context, config: SonosConfig): SonosConfig? {
        if (config.speakerUuid.isBlank() && config.roomName.isBlank()) return null
        return try {
            val discovered = SonosDiscovery.discoverSpeakers(context)
            val match = discovered.firstOrNull {
                (config.speakerUuid.isNotBlank() && it.uuid == config.speakerUuid) ||
                    (config.roomName.isNotBlank() && it.roomName.equals(config.roomName, ignoreCase = true))
            } ?: return null

            if (match.ip == config.speakerIp && match.coordinatorIp == config.coordinatorIp) {
                return null
            }
            val healed = config.copy(
                speakerIp = match.ip,
                coordinatorIp = match.coordinatorIp.ifBlank { match.ip },
                speakerUuid = match.uuid.ifBlank { config.speakerUuid },
                modelName = match.modelName.ifBlank { config.modelName }
            )
            SonosPreferences.saveConfig(context, healed)
            RemoteDebugLogger.log(
                LogLevel.INFO,
                "SonosAutoHeal",
                "Neue Sonos-IP für '${healed.roomName}' automatisch erkannt: ${healed.speakerIp}"
            )
            healed
        } catch (_: Throwable) {
            null
        }
    }

    private fun performTickHaptic(context: Context) {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
                } else {
                    vibrator.vibrate(VibrationEffect.createOneShot(14L, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }
        } catch (_: Throwable) {
        }
    }
}
