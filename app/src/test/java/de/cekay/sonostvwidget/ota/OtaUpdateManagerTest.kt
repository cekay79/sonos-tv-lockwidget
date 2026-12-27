package de.cekay.sonostvwidget.ota

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaUpdateManagerTest {

    @Test
    fun `parses orphan ota-manifest json and detects newer build`() {
        val manifest = """
            {
              "versionCode": 2,
              "versionName": "1.1.0",
              "title": "Build #2 (v1.1.0)",
              "notes": "Lock Screen Slider Verbesserungen",
              "apkFileName": "sonos-tv-lockwidget.apk",
              "apkSizeBytes": 2650000,
              "apkDownloadUrl": "https://github.com/cekay79/sonos-tv-lockwidget/raw/ota/sonos-tv-lockwidget.apk",
              "publishedAt": "2026-12-27T10:00:00Z"
            }
        """.trimIndent()

        val info = OtaUpdateManager.parseManifestOrReleaseJson(manifest, currentVersionCode = 1)
        assertTrue(info.isUpdateAvailable)
        assertEquals(2, info.remoteVersionCode)
        assertEquals("1.1.0", info.remoteVersionName)
        assertEquals("sonos-tv-lockwidget.apk", info.apkFileName)

        val same = OtaUpdateManager.parseManifestOrReleaseJson(manifest, currentVersionCode = 2)
        assertFalse(same.isUpdateAvailable)
    }
}
