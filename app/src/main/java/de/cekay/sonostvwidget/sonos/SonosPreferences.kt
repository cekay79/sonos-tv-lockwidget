package de.cekay.sonostvwidget.sonos

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object SonosPreferences {

    private const val PREFS_NAME = "sonos_tv_lockwidget_prefs"

    private const val KEY_ROOM_NAME = "room_name"
    private const val KEY_SPEAKER_IP = "speaker_ip"
    private const val KEY_COORDINATOR_IP = "coordinator_ip"
    private const val KEY_SPEAKER_UUID = "speaker_uuid"
    private const val KEY_MODEL_NAME = "model_name"
    private const val KEY_IS_TV_SOUNDBAR = "is_tv_soundbar"
    private const val KEY_STEP_SMALL = "step_small"
    private const val KEY_STEP_LARGE = "step_large"
    private const val KEY_MAX_VOLUME_LIMIT = "max_volume_limit"
    private const val KEY_USE_GROUP_VOLUME = "use_group_volume"
    private const val KEY_PRESET_1 = "preset_1"
    private const val KEY_PRESET_2 = "preset_2"
    private const val KEY_PRESET_3 = "preset_3"
    private const val KEY_PRESET_4 = "preset_4"
    private const val KEY_LOCK_NOTIFICATION = "lock_notification_enabled"
    private const val KEY_HW_VOLUME_SERVICE = "hw_volume_service_enabled"
    private const val KEY_HAPTIC_FEEDBACK = "haptic_feedback_enabled"

    private const val KEY_CACHED_VOLUME = "cached_volume"
    private const val KEY_CACHED_MUTED = "cached_muted"
    private const val KEY_CACHED_NIGHT_MODE = "cached_night_mode"
    private const val KEY_CACHED_SPEECH_ENHANCE = "cached_speech_enhance"
    private const val KEY_CACHED_TV_INPUT = "cached_tv_input"
    private const val KEY_CACHED_TRANSPORT = "cached_transport"
    private const val KEY_CACHED_REACHABLE = "cached_reachable"
    private const val KEY_CACHED_UPDATED_MS = "cached_updated_ms"

    private val _configFlow = MutableStateFlow(SonosConfig())
    val configFlow: StateFlow<SonosConfig> = _configFlow.asStateFlow()

    private val _liveStateFlow = MutableStateFlow(SonosLiveState())
    val liveStateFlow: StateFlow<SonosLiveState> = _liveStateFlow.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            _configFlow.value = readConfigFromDisk(context)
            _liveStateFlow.value = readLiveStateFromDisk(context)
            initialized = true
        }
    }

    fun getConfig(context: Context): SonosConfig {
        init(context)
        return _configFlow.value
    }

    fun getLiveState(context: Context): SonosLiveState {
        init(context)
        return _liveStateFlow.value
    }

    fun saveConfig(context: Context, config: SonosConfig, syncToCloud: Boolean = true) {
        init(context)
        val normalized = config.copy(
            roomName = config.roomName.trim().take(80),
            speakerIp = config.speakerIp.trim().take(64),
            coordinatorIp = config.coordinatorIp.trim().ifBlank { config.speakerIp.trim() }.take(64),
            speakerUuid = config.speakerUuid.trim().take(80),
            modelName = config.modelName.trim().take(100),
            stepSmall = config.stepSmall.coerceIn(1, 15),
            stepLarge = config.stepLarge.coerceIn(2, 25),
            maxVolumeLimit = config.maxVolumeLimit.coerceIn(10, 100),
            preset1 = config.preset1.coerceIn(0, 100),
            preset2 = config.preset2.coerceIn(0, 100),
            preset3 = config.preset3.coerceIn(0, 100),
            preset4 = config.preset4.coerceIn(0, 100)
        )
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ROOM_NAME, normalized.roomName)
            .putString(KEY_SPEAKER_IP, normalized.speakerIp)
            .putString(KEY_COORDINATOR_IP, normalized.coordinatorIp)
            .putString(KEY_SPEAKER_UUID, normalized.speakerUuid)
            .putString(KEY_MODEL_NAME, normalized.modelName)
            .putBoolean(KEY_IS_TV_SOUNDBAR, normalized.isTvSoundbar)
            .putInt(KEY_STEP_SMALL, normalized.stepSmall)
            .putInt(KEY_STEP_LARGE, normalized.stepLarge)
            .putInt(KEY_MAX_VOLUME_LIMIT, normalized.maxVolumeLimit)
            .putBoolean(KEY_USE_GROUP_VOLUME, normalized.useGroupVolume)
            .putInt(KEY_PRESET_1, normalized.preset1)
            .putInt(KEY_PRESET_2, normalized.preset2)
            .putInt(KEY_PRESET_3, normalized.preset3)
            .putInt(KEY_PRESET_4, normalized.preset4)
            .putBoolean(KEY_LOCK_NOTIFICATION, normalized.lockNotificationEnabled)
            .putBoolean(KEY_HW_VOLUME_SERVICE, normalized.hardwareVolumeServiceEnabled)
            .putBoolean(KEY_HAPTIC_FEEDBACK, normalized.hapticFeedbackEnabled)
            .apply()

        _configFlow.value = normalized
        if (syncToCloud && normalized.isConfigured) {
            SonosCloudProfileSync.pushInBackground(normalized)
        }
    }

    fun saveLiveState(context: Context, state: SonosLiveState) {
        init(context)
        val normalized = state.copy(volume = state.volume.coerceIn(0, 100))
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_CACHED_VOLUME, normalized.volume)
            .putBoolean(KEY_CACHED_MUTED, normalized.isMuted)
            .putInt(KEY_CACHED_NIGHT_MODE, boolToTriInt(normalized.nightMode))
            .putInt(KEY_CACHED_SPEECH_ENHANCE, boolToTriInt(normalized.speechEnhance))
            .putBoolean(KEY_CACHED_TV_INPUT, normalized.isTvInputActive)
            .putString(KEY_CACHED_TRANSPORT, normalized.transportLabel)
            .putBoolean(KEY_CACHED_REACHABLE, normalized.reachable)
            .putLong(KEY_CACHED_UPDATED_MS, normalized.lastUpdatedEpochMs)
            .apply()

        _liveStateFlow.value = normalized
    }

    private fun readConfigFromDisk(context: Context): SonosConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ip = prefs.getString(KEY_SPEAKER_IP, "").orEmpty()
        return SonosConfig(
            roomName = prefs.getString(KEY_ROOM_NAME, "").orEmpty(),
            speakerIp = ip,
            coordinatorIp = prefs.getString(KEY_COORDINATOR_IP, ip).orEmpty().ifBlank { ip },
            speakerUuid = prefs.getString(KEY_SPEAKER_UUID, "").orEmpty(),
            modelName = prefs.getString(KEY_MODEL_NAME, "").orEmpty(),
            isTvSoundbar = prefs.getBoolean(KEY_IS_TV_SOUNDBAR, true),
            stepSmall = prefs.getInt(KEY_STEP_SMALL, 2).coerceIn(1, 15),
            stepLarge = prefs.getInt(KEY_STEP_LARGE, 5).coerceIn(2, 25),
            maxVolumeLimit = prefs.getInt(KEY_MAX_VOLUME_LIMIT, 75).coerceIn(10, 100),
            useGroupVolume = prefs.getBoolean(KEY_USE_GROUP_VOLUME, false),
            preset1 = prefs.getInt(KEY_PRESET_1, 12).coerceIn(0, 100),
            preset2 = prefs.getInt(KEY_PRESET_2, 22).coerceIn(0, 100),
            preset3 = prefs.getInt(KEY_PRESET_3, 34).coerceIn(0, 100),
            preset4 = prefs.getInt(KEY_PRESET_4, 48).coerceIn(0, 100),
            lockNotificationEnabled = prefs.getBoolean(KEY_LOCK_NOTIFICATION, false),
            hardwareVolumeServiceEnabled = prefs.getBoolean(KEY_HW_VOLUME_SERVICE, false),
            hapticFeedbackEnabled = prefs.getBoolean(KEY_HAPTIC_FEEDBACK, true)
        )
    }

    private fun readLiveStateFromDisk(context: Context): SonosLiveState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SonosLiveState(
            volume = prefs.getInt(KEY_CACHED_VOLUME, 20).coerceIn(0, 100),
            isMuted = prefs.getBoolean(KEY_CACHED_MUTED, false),
            nightMode = triIntToBool(prefs.getInt(KEY_CACHED_NIGHT_MODE, -1)),
            speechEnhance = triIntToBool(prefs.getInt(KEY_CACHED_SPEECH_ENHANCE, -1)),
            isTvInputActive = prefs.getBoolean(KEY_CACHED_TV_INPUT, false),
            transportLabel = prefs.getString(KEY_CACHED_TRANSPORT, "Bereit").orEmpty().ifBlank { "Bereit" },
            reachable = prefs.getBoolean(KEY_CACHED_REACHABLE, false),
            lastUpdatedEpochMs = prefs.getLong(KEY_CACHED_UPDATED_MS, 0L)
        )
    }

    private fun boolToTriInt(v: Boolean?): Int = when (v) {
        null -> -1
        false -> 0
        true -> 1
    }

    private fun triIntToBool(v: Int): Boolean? = when (v) {
        0 -> false
        1 -> true
        else -> null
    }
}
