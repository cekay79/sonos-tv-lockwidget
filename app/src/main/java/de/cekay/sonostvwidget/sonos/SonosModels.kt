package de.cekay.sonostvwidget.sonos

data class SonosSpeaker(
    val uuid: String,
    val roomName: String,
    val ip: String,
    val coordinatorIp: String = ip,
    val coordinatorUuid: String = uuid,
    val modelName: String = "Sonos Speaker",
    val isTvSoundbar: Boolean = false,
    val groupMemberCount: Int = 1
) {
    val targetControlIp: String
        get() = ip

    companion object {
        private val TV_MODEL_KEYWORDS = listOf(
            "arc", "beam", "ray", "playbar", "playbase", "amp"
        )

        fun detectTvCapableModel(
            modelName: String,
            roomName: String = "",
            hasHomeTheaterMap: Boolean = false,
            currentUri: String = ""
        ): Boolean {
            if (hasHomeTheaterMap) return true
            if (currentUri.startsWith("x-sonos-htastream:", ignoreCase = true)) return true
            val lowerModel = modelName.lowercase()
            if (TV_MODEL_KEYWORDS.any { lowerModel.contains(it) }) return true
            val lowerRoom = roomName.lowercase()
            return lowerRoom.contains("tv") ||
                lowerRoom.contains("fernseh") ||
                lowerRoom.contains("wohnzimmer") ||
                lowerRoom.contains("heimkino")
        }
    }
}

data class SonosLiveState(
    val volume: Int = 20,
    val isMuted: Boolean = false,
    val nightMode: Boolean? = null,
    val speechEnhance: Boolean? = null,
    val isTvInputActive: Boolean = false,
    val transportLabel: String = "Bereit",
    val reachable: Boolean = false,
    val lastUpdatedEpochMs: Long = 0L,
    val lastError: String? = null
)

data class SonosConfig(
    val roomName: String = "",
    val speakerIp: String = "",
    val coordinatorIp: String = "",
    val speakerUuid: String = "",
    val modelName: String = "",
    val isTvSoundbar: Boolean = true,
    val stepSmall: Int = 2,
    val stepLarge: Int = 5,
    val maxVolumeLimit: Int = 75,
    val useGroupVolume: Boolean = false,
    val preset1: Int = 12,
    val preset2: Int = 22,
    val preset3: Int = 34,
    val preset4: Int = 48,
    val lockNotificationEnabled: Boolean = false,
    val hardwareVolumeServiceEnabled: Boolean = false,
    val hapticFeedbackEnabled: Boolean = true
) {
    val isConfigured: Boolean
        get() = speakerIp.isNotBlank()

    val displayTitle: String
        get() = roomName.ifBlank {
            if (speakerIp.isNotBlank()) "Sonos ($speakerIp)" else "Sonos TV einrichten"
        }

    val effectiveTargetIp: String
        get() = if (useGroupVolume && coordinatorIp.isNotBlank()) coordinatorIp else speakerIp
}
