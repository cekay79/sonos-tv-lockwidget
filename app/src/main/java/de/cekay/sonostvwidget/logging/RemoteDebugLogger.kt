package de.cekay.sonostvwidget.logging

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import de.cekay.sonostvwidget.BuildConfig
import de.cekay.sonostvwidget.sonos.SonosCloudProfileSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class LogLevel {
    INFO, WARN, ERROR, CRASH
}

data class DebugLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val level: LogLevel,
    val tag: String,
    val message: String,
    val stackTrace: String? = null,
    val timestampLabel: String = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date()),
    val syncedToCloud: Boolean = false
)

object RemoteDebugLogger {

    private const val PREFS_NAME = "agy_debug_logger"
    private const val KEY_PENDING_CRASH = "pending_crash_json"
    private const val MAX_LOCAL_LOGS = 80

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _logs = MutableStateFlow<List<DebugLogEntry>>(emptyList())
    val logs: StateFlow<List<DebugLogEntry>> = _logs.asStateFlow()

    private val _cloudSyncedCount = MutableStateFlow(0)
    val cloudSyncedCount: StateFlow<Int> = _cloudSyncedCount.asStateFlow()

    private val _currentUser = MutableStateFlow<FirebaseUser?>(null)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    private val _cloudStatus = MutableStateFlow("Lokal aktiv (Google-Login aktiviert Cloud-Backup & Log-Sync)")
    val cloudStatus: StateFlow<String> = _cloudStatus.asStateFlow()

    private val unsentQueue = ArrayDeque<DebugLogEntry>()
    private var cloudListener: ListenerRegistration? = null
    private var initialized = false

    fun deviceModelString(): String {
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        val combined = if (model.startsWith(manufacturer, ignoreCase = true)) {
            model
        } else {
            "$manufacturer $model".trim()
        }
        return combined.ifBlank { "Android Device" }.take(120)
    }

    internal fun firestoreDb(): FirebaseFirestore {
        return FirebaseFirestore.getInstance(FirebaseApp.getInstance(), BuildConfig.FIRESTORE_DB_ID)
    }

    fun init(context: Context) {
        if (initialized) return
        initialized = true

        val appContext = context.applicationContext
        installUncaughtExceptionHandler(appContext)
        recoverPreviousCrashIfPresent(appContext)

        log(
            level = LogLevel.INFO,
            tag = "Startup",
            message = "Sonos TV LockWidget gestartet: Build #${BuildConfig.VERSION_CODE} (v${BuildConfig.VERSION_NAME}) auf ${deviceModelString()} (API ${Build.VERSION.SDK_INT})"
        )

        FirebaseAuth.getInstance().addAuthStateListener { auth ->
            val user = auth.currentUser
            _currentUser.value = user
            cloudListener?.remove()
            cloudListener = null

            if (user == null) {
                _cloudStatus.value = "Lokal aktiv (Google-Login aktiviert Cloud-Backup & Log-Sync)"
                _cloudSyncedCount.value = 0
            } else {
                _cloudStatus.value = "Verbunden mit ${BuildConfig.FIRESTORE_DB_ID}"
                scope.launch {
                    registerUserDevice(user)
                    SonosCloudProfileSync.pullOrPushOnSignIn(appContext, user)
                    flushUnsentLogs(user)
                }
                attachCloudSnapshotListener(user)
            }
        }
    }

    private fun installUncaughtExceptionHandler(context: Context) {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val payload = JSONObject().apply {
                    put("thread", thread.name)
                    put("message", (throwable.message ?: throwable.javaClass.simpleName).take(4000))
                    put("stackTrace", sw.toString().take(16000))
                    put("time", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY).format(Date()))
                }
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_PENDING_CRASH, payload.toString())
                    .commit()
            } catch (_: Throwable) {
                // Never block default crash handling
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun recoverPreviousCrashIfPresent(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PENDING_CRASH, null) ?: return
        prefs.edit().remove(KEY_PENDING_CRASH).apply()
        try {
            val json = JSONObject(raw)
            val msg = "Crash vom vorherigen Start (${json.optString("time")}): ${json.optString("message")}"
            val trace = json.optString("stackTrace").takeIf { it.isNotBlank() }
            log(LogLevel.CRASH, "CrashRecovery", msg, trace)
        } catch (_: Throwable) {
        }
    }

    fun log(
        level: LogLevel,
        tag: String,
        message: String,
        stackTrace: String? = null
    ) {
        val cleanTag = tag.ifBlank { "SonosWidget" }.take(64)
        val cleanMessage = message.ifBlank { "(leer)" }.take(4000)
        val cleanTrace = stackTrace?.takeIf { it.isNotBlank() }?.take(16000)

        when (level) {
            LogLevel.INFO -> Log.i(cleanTag, cleanMessage)
            LogLevel.WARN -> Log.w(cleanTag, cleanMessage)
            LogLevel.ERROR, LogLevel.CRASH -> Log.e(cleanTag, "$cleanMessage\n${cleanTrace.orEmpty()}")
        }

        val entry = DebugLogEntry(
            level = level,
            tag = cleanTag,
            message = cleanMessage,
            stackTrace = cleanTrace
        )

        _logs.update { current ->
            (listOf(entry) + current).take(MAX_LOCAL_LOGS)
        }

        val user = try {
            FirebaseAuth.getInstance().currentUser
        } catch (_: Throwable) {
            null
        }
        if (user != null) {
            scope.launch {
                uploadEntryToCloud(user, entry)
            }
        } else {
            synchronized(unsentQueue) {
                if (unsentQueue.size >= 30) {
                    unsentQueue.removeFirst()
                }
                unsentQueue.addLast(entry)
            }
        }
    }

    fun sendTelemetryPing(customNote: String = "") {
        val noteSuffix = if (customNote.isNotBlank()) " — Notiz: $customNote" else ""
        log(
            level = LogLevel.INFO,
            tag = "SmartphonePing",
            message = "Live-Ping vom Smartphone an Antigravity (Build #${BuildConfig.VERSION_CODE} v${BuildConfig.VERSION_NAME})$noteSuffix"
        )
    }

    private suspend fun registerUserDevice(user: FirebaseUser) {
        try {
            val payload = mapOf(
                "uid" to user.uid.take(128),
                "displayName" to (user.displayName?.takeIf { it.isNotBlank() } ?: "Sonos User").take(100),
                "deviceModel" to deviceModelString(),
                "appVersion" to BuildConfig.VERSION_NAME.take(32),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            firestoreDb()
                .collection("users")
                .document(user.uid)
                .set(payload)
                .await()
        } catch (t: Throwable) {
            _cloudStatus.value = "Geräte-Sync Warnung: ${t.message?.take(80)}"
        }
    }

    private suspend fun flushUnsentLogs(user: FirebaseUser) {
        val pending: List<DebugLogEntry> = synchronized(unsentQueue) {
            val copy = unsentQueue.toList()
            unsentQueue.clear()
            copy
        }
        for (entry in pending) {
            uploadEntryToCloud(user, entry)
        }
    }

    private suspend fun uploadEntryToCloud(user: FirebaseUser, entry: DebugLogEntry) {
        try {
            val docData = mutableMapOf<String, Any>(
                "ownerId" to user.uid.take(128),
                "level" to entry.level.name,
                "tag" to entry.tag.take(64),
                "message" to entry.message.take(4000),
                "appVersion" to BuildConfig.VERSION_NAME.take(32),
                "versionCode" to BuildConfig.VERSION_CODE,
                "deviceModel" to deviceModelString(),
                "androidSdk" to Build.VERSION.SDK_INT,
                "createdAt" to FieldValue.serverTimestamp()
            )
            if (!entry.stackTrace.isNullOrBlank()) {
                docData["stackTrace"] = entry.stackTrace.take(16000)
            }

            firestoreDb()
                .collection("users")
                .document(user.uid)
                .collection("debug_logs")
                .document(entry.id.take(128))
                .set(docData)
                .await()

            _logs.update { list ->
                list.map { if (it.id == entry.id) it.copy(syncedToCloud = true) else it }
            }
            _cloudStatus.value = "Live-Sync aktiv (${BuildConfig.FIRESTORE_DB_ID})"
        } catch (t: Throwable) {
            _cloudStatus.value = "Cloud-Log Fehler: ${t.message?.take(90)}"
        }
    }

    private fun attachCloudSnapshotListener(user: FirebaseUser) {
        cloudListener = firestoreDb()
            .collection("users")
            .document(user.uid)
            .collection("debug_logs")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(40)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    _cloudStatus.value = "Listener-Warnung: ${error.message?.take(80)}"
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    _cloudSyncedCount.value = snapshot.size()
                }
            }
    }

    suspend fun clearCloudAndLocalLogs() {
        _logs.value = emptyList()
        val user = FirebaseAuth.getInstance().currentUser ?: return
        try {
            val snap = firestoreDb()
                .collection("users")
                .document(user.uid)
                .collection("debug_logs")
                .limit(50)
                .get()
                .await()
            for (doc in snap.documents) {
                doc.reference.delete().await()
            }
            _cloudSyncedCount.value = 0
        } catch (t: Throwable) {
            log(LogLevel.WARN, "CloudClear", "Konnte Cloud-Logs nicht vollständig leeren: ${t.message}")
        }
    }

    fun formatLogsForClipboard(): String {
        val items = _logs.value
        if (items.isEmpty()) return "Keine Logs vorhanden."
        return buildString {
            appendLine("=== Sonos TV LockWidget Logs (${deviceModelString()}, Build #${BuildConfig.VERSION_CODE} v${BuildConfig.VERSION_NAME}) ===")
            for (item in items) {
                val cloudMark = if (item.syncedToCloud) " [CLOUD]" else ""
                appendLine("[${item.timestampLabel}] ${item.level}/[${item.tag}]$cloudMark: ${item.message}")
                if (!item.stackTrace.isNullOrBlank()) {
                    appendLine(item.stackTrace.take(1200))
                }
            }
        }
    }
}
