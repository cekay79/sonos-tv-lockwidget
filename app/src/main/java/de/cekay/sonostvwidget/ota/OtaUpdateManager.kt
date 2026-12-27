package de.cekay.sonostvwidget.ota

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class OtaReleaseInfo(
    val releaseTitle: String,
    val releaseNotes: String,
    val remoteVersionCode: Int?,
    val remoteVersionName: String?,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val publishedAt: String,
    val isUpdateAvailable: Boolean
)

sealed interface InstallAttemptResult {
    data object InstallerLaunched : InstallAttemptResult
    data object NeedsInstallPermission : InstallAttemptResult
    data class Failed(val reason: String) : InstallAttemptResult
}

object OtaUpdateManager {

    private val VERSION_CODE_REGEX = Regex("""(?i)(?:build\s*#|versionCode\s*[=:]\s*)(\d+)""")
    private val VERSION_NAME_REGEX = Regex("""v(\d+\.\d+\.\d+[A-Za-z0-9._-]*)""")

    fun parseManifestOrReleaseJson(rawJson: String, currentVersionCode: Int): OtaReleaseInfo {
        val root = JSONObject(rawJson)

        // Format A: Direct ota-manifest.json on branch `ota`
        if (root.has("apkDownloadUrl")) {
            val remoteVc = if (root.has("versionCode")) root.optInt("versionCode") else null
            val remoteVn = root.optString("versionName").takeIf { it.isNotBlank() }
            val title = root.optString("title").ifBlank {
                "Build #${remoteVc ?: "?"} (v${remoteVn ?: "?"})"
            }
            val downloadUrl = root.optString("apkDownloadUrl")
            if (downloadUrl.isBlank()) {
                throw IllegalStateException("apkDownloadUrl fehlt in ota-manifest.json.")
            }
            return OtaReleaseInfo(
                releaseTitle = title,
                releaseNotes = root.optString("notes", "").trim(),
                remoteVersionCode = remoteVc,
                remoteVersionName = remoteVn,
                apkDownloadUrl = downloadUrl,
                apkFileName = root.optString("apkFileName", "sonos-tv-lockwidget.apk"),
                apkSizeBytes = root.optLong("apkSizeBytes", 0L),
                publishedAt = root.optString("publishedAt", ""),
                isUpdateAvailable = remoteVc != null && remoteVc > currentVersionCode
            )
        }

        // Format B: Standard GitHub Releases API response
        val title = root.optString("name").ifBlank { root.optString("tag_name", "ota") }
        val body = root.optString("body", "").trim()
        val publishedAt = root.optString("published_at", "")

        val assets = root.optJSONArray("assets")
            ?: throw IllegalStateException("GitHub Release enthält keine Assets.")

        var apkAsset: JSONObject? = null
        for (i in 0 until assets.length()) {
            val candidate = assets.getJSONObject(i)
            if (candidate.optString("name").endsWith(".apk", ignoreCase = true)) {
                apkAsset = candidate
                break
            }
        }

        val resolvedAsset = apkAsset
            ?: throw IllegalStateException("Keine .apk-Datei im Release '$title' gefunden.")

        val combinedText = "$title\n$body\n${resolvedAsset.optString("name")}"
        val remoteVersionCode = VERSION_CODE_REGEX.find(combinedText)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()

        val remoteVersionName = VERSION_NAME_REGEX.find(combinedText)
            ?.groupValues
            ?.getOrNull(1)

        val downloadUrl = resolvedAsset.optString("browser_download_url")
        if (downloadUrl.isBlank()) {
            throw IllegalStateException("APK-Download-URL fehlt im GitHub Release.")
        }

        return OtaReleaseInfo(
            releaseTitle = title,
            releaseNotes = body,
            remoteVersionCode = remoteVersionCode,
            remoteVersionName = remoteVersionName,
            apkDownloadUrl = downloadUrl,
            apkFileName = resolvedAsset.optString("name", "sonos-tv-lockwidget.apk"),
            apkSizeBytes = resolvedAsset.optLong("size", 0L),
            publishedAt = resolvedAsset.optString("updated_at").ifBlank { publishedAt },
            isUpdateAvailable = remoteVersionCode != null && remoteVersionCode > currentVersionCode
        )
    }

    suspend fun fetchReleaseInfo(
        githubRepo: String,
        releaseTag: String,
        currentVersionCode: Int
    ): OtaReleaseInfo = withContext(Dispatchers.IO) {
        val contentsUrl =
            "https://api.github.com/repos/$githubRepo/contents/ota-manifest.json?ref=$releaseTag"
        val rawFallbackUrl =
            "https://raw.githubusercontent.com/$githubRepo/$releaseTag/ota-manifest.json?cb=${System.currentTimeMillis()}"

        val jsonText = try {
            httpGetText(contentsUrl, acceptHeader = "application/vnd.github.raw+json")
        } catch (_: Throwable) {
            httpGetText(rawFallbackUrl, acceptHeader = "application/json")
        }
        parseManifestOrReleaseJson(jsonText, currentVersionCode)
    }

    private fun httpGetText(url: String, acceptHeader: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            useCaches = false
            setRequestProperty("Accept", acceptHeader)
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "SonosTVLockWidget-OTA")
        }
        try {
            val code = conn.responseCode
            if (code == 404) {
                throw IllegalStateException("OTA-Manifest wurde auf GitHub noch nicht veröffentlicht.")
            }
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                throw IllegalStateException("GitHub HTTP $code: ${err.take(180)}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        onProgressPercent: (Int) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val otaDir = File(context.cacheDir, "ota").apply {
            if (!exists()) mkdirs()
        }
        val targetFile = File(otaDir, "update-latest.apk")

        var currentUrl = downloadUrl
        var redirects = 0
        while (redirects < 6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "SonosTVLockWidget-OTA")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect ohne Ziel-URL beim APK-Download.")
                }
                currentUrl = location
                redirects++
                continue
            }
            try {
                if (code !in 200..299) {
                    throw IllegalStateException("APK-Download fehlgeschlagen (HTTP $code).")
                }
                val totalBytes = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                onProgressPercent(pct)
                            }
                        }
                        output.flush()
                    }
                }
                onProgressPercent(100)
                return@withContext targetFile
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("Zu viele Redirects beim APK-Download.")
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openUnknownSourcesSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun triggerApkInstall(context: Context, apkFile: File): InstallAttemptResult {
        if (!apkFile.exists() || apkFile.length() == 0L) {
            return InstallAttemptResult.Failed("Heruntergeladene APK-Datei fehlt oder ist leer.")
        }
        if (!canInstallPackages(context)) {
            openUnknownSourcesSettings(context)
            return InstallAttemptResult.NeedsInstallPermission
        }
        return try {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallAttemptResult.InstallerLaunched
        } catch (t: Throwable) {
            InstallAttemptResult.Failed(t.message ?: "Package-Installer konnte nicht gestartet werden.")
        }
    }
}
