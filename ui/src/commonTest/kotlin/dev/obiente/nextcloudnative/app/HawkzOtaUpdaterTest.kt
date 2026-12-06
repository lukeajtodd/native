package dev.obiente.nextcloudnative.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HawkzOtaUpdaterTest {
    private val validSha = "a".repeat(64)

    @Test
    fun parsesManifestAndSelectsNewerWindowsBuild() {
        val json = """
            {
              "windows": {
                "version": "1.0.0-hawkz.5",
                "build": 5,
                "url": "https://updates.example.com/downloads/NativeCloud-hawkz-Setup.msi",
                "sha256": "$validSha",
                "size": 1024
              },
              "android": {
                "version": "1.0.0-hawkz.4",
                "version_code": 4,
                "url": "https://updates.example.com/downloads/native-hawkz-android.apk",
                "sha256": "$validSha",
                "size": 2048
              },
              "updated_at": 1733400000
            }
        """.trimIndent().encodeToByteArray()

        val manifest = parseHawkzVersionManifest(json)
        val winUpdate = assertNotNull(selectHawkzOtaUpdate(manifest, HawkzOtaPlatform.Windows, currentBuild = 4L))
        assertEquals("1.0.0-hawkz.5", winUpdate.version)
        assertEquals(5L, winUpdate.buildOrVersionCode)

        assertNull(selectHawkzOtaUpdate(manifest, HawkzOtaPlatform.Windows, currentBuild = 5L))
        assertNull(selectHawkzOtaUpdate(manifest, HawkzOtaPlatform.Android, currentBuild = 4L))
        val apkUpdate = assertNotNull(selectHawkzOtaUpdate(manifest, HawkzOtaPlatform.Android, currentBuild = 3L))
        assertEquals(4L, apkUpdate.buildOrVersionCode)
    }

    @Test
    fun rejectsPlainHttpDownloadUrlsAndInvalidSha256() {
        val httpManifest = HawkzVersionManifest(
            windows = HawkzWindowsRelease(
                version = "1.0.0-hawkz.2",
                build = 2L,
                url = "http://updates.example.com/downloads/NativeCloud-hawkz-Setup.msi",
                sha256 = validSha,
            ),
        )
        assertFailsWith<IllegalArgumentException> {
            selectHawkzOtaUpdate(httpManifest, HawkzOtaPlatform.Windows, currentBuild = 1L)
        }

        val badShaManifest = HawkzVersionManifest(
            android = HawkzAndroidRelease(
                version = "1.0.0-hawkz.2",
                versionCode = 2L,
                url = "https://updates.example.com/downloads/native-hawkz-android.apk",
                sha256 = "not-hex",
            ),
        )
        assertFailsWith<IllegalArgumentException> {
            selectHawkzOtaUpdate(badShaManifest, HawkzOtaPlatform.Android, currentBuild = 1L)
        }
    }
}
