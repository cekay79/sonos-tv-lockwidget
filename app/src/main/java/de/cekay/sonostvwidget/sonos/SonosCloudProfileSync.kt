package de.cekay.sonostvwidget.sonos

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import de.cekay.sonostvwidget.logging.LogLevel
import de.cekay.sonostvwidget.logging.RemoteDebugLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

object SonosCloudProfileSync {

    private const val PROFILE_DOC_ID = "primary_tv"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun pushInBackground(config: SonosConfig) {
        val user = try {
            FirebaseAuth.getInstance().currentUser
        } catch (_: Throwable) {
            null
        } ?: return

        if (!config.isConfigured || config.speakerIp.length < 7) return

        scope.launch {
            pushProfile(user, config)
        }
    }

    suspend fun pullOrPushOnSignIn(context: Context, user: FirebaseUser) {
        val local = SonosPreferences.getConfig(context)
        if (local.isConfigured && local.speakerIp.length >= 7) {
            pushProfile(user, local)
            return
        }
        try {
            val snap = RemoteDebugLogger.firestoreDb()
                .collection("users")
                .document(user.uid)
                .collection("sonos_profiles")
                .document(PROFILE_DOC_ID)
                .get()
                .await()

            if (!snap.exists()) return
            val ip = snap.getString("speakerIp").orEmpty().trim()
            if (ip.length < 7) return

            val restored = local.copy(
                roomName = snap.getString("roomName").orEmpty().ifBlank { "TV Soundbar" },
                speakerIp = ip,
                coordinatorIp = ip,
                speakerUuid = snap.getString("speakerUuid").orEmpty(),
                modelName = snap.getString("modelName").orEmpty(),
                stepSmall = (snap.getLong("stepSmall")?.toInt() ?: local.stepSmall).coerceIn(1, 15),
                stepLarge = (snap.getLong("stepLarge")?.toInt() ?: local.stepLarge).coerceIn(2, 25),
                maxVolumeLimit = (snap.getLong("maxVolumeLimit")?.toInt() ?: local.maxVolumeLimit).coerceIn(10, 100),
                useGroupVolume = snap.getBoolean("useGroupVolume") ?: local.useGroupVolume,
                preset1 = (snap.getLong("preset1")?.toInt() ?: local.preset1).coerceIn(0, 100),
                preset2 = (snap.getLong("preset2")?.toInt() ?: local.preset2).coerceIn(0, 100),
                preset3 = (snap.getLong("preset3")?.toInt() ?: local.preset3).coerceIn(0, 100),
                preset4 = (snap.getLong("preset4")?.toInt() ?: local.preset4).coerceIn(0, 100)
            )
            SonosPreferences.saveConfig(context, restored, syncToCloud = false)
            RemoteDebugLogger.log(
                LogLevel.INFO,
                "CloudProfile",
                "Sonos-TV-Profil '${restored.roomName}' (${restored.speakerIp}) aus Cloud wiederhergestellt."
            )
        } catch (t: Throwable) {
            RemoteDebugLogger.log(
                LogLevel.WARN,
                "CloudProfile",
                "Konnte Sonos-Profil nicht aus Cloud laden: ${t.message}"
            )
        }
    }

    private suspend fun pushProfile(user: FirebaseUser, config: SonosConfig) {
        val cleanIp = config.speakerIp.trim().take(64)
        if (cleanIp.length < 7) return
        val cleanRoom = config.roomName.trim().ifBlank { "Sonos TV" }.take(80)

        val payload = mapOf(
            "ownerId" to user.uid.take(128),
            "roomName" to cleanRoom,
            "speakerIp" to cleanIp,
            "speakerUuid" to config.speakerUuid.trim().take(80),
            "modelName" to config.modelName.trim().take(100),
            "stepSmall" to config.stepSmall.coerceIn(1, 15),
            "stepLarge" to config.stepLarge.coerceIn(2, 25),
            "maxVolumeLimit" to config.maxVolumeLimit.coerceIn(10, 100),
            "useGroupVolume" to config.useGroupVolume,
            "preset1" to config.preset1.coerceIn(0, 100),
            "preset2" to config.preset2.coerceIn(0, 100),
            "preset3" to config.preset3.coerceIn(0, 100),
            "preset4" to config.preset4.coerceIn(0, 100),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        try {
            RemoteDebugLogger.firestoreDb()
                .collection("users")
                .document(user.uid)
                .collection("sonos_profiles")
                .document(PROFILE_DOC_ID)
                .set(payload)
                .await()
        } catch (t: Throwable) {
            RemoteDebugLogger.log(
                LogLevel.WARN,
                "CloudProfile",
                "Sonos-Profil Cloud-Backup Warnung: ${t.message}"
            )
        }
    }
}
