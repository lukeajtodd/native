package dev.obiente.nextcloudnative.app

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HawkzOtaControllerTest {
    @Test
    fun skipsUpdateCheckWhenManifestUrlIsBlank(): Unit = runBlocking {
        assertNull(createDesktopHawkzOtaController(osName = "Windows 11", manifestUrl = "") {})

        val controller = JvmHawkzOtaController(
            platform = HawkzOtaPlatform.Windows,
            currentBuild = 5L,
            manifestUrl = "",
            resolveTargetFile = { error("Should not resolve target file when manifest URL is blank") },
            launchInstaller = { _, _ -> error("Should not launch installer when manifest URL is blank") },
        )

        assertIs<HawkzOtaStatus.Idle>(controller.checkForUpdate(automatic = true))
        assertIs<HawkzOtaStatus.Idle>(controller.checkForUpdate(automatic = false))
    }

    @Test
    fun checksManifestDownloadsVerifiesSha256AndLaunchesInstaller(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("hawkz-ota-test").toFile()
        try {
            val payloadText = "synthetic-installer-payload"
            val payload = payloadText.encodeToByteArray()
            val sha256 = MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }

            val ca = syntheticTrustAuthority("Hawkz Test CA")
            val leaf = syntheticLeaf("localhost", ca)
            val serverCerts = HandshakeCertificates.Builder().heldCertificate(leaf).build()
            val clientCerts = HandshakeCertificates.Builder()
                .addTrustedCertificate(ca.certificate)
                .build()

            MockWebServer().use { server ->
                server.useHttps(serverCerts.sslSocketFactory())
                server.start()
                val baseUrl = "https://localhost:${server.port}"
                val manifestBody = """
                    {
                      "windows": {
                        "version": "1.0.0-hawkz.7",
                        "build": 7,
                        "url": "$baseUrl/NativeCloud-hawkz-Setup.msi",
                        "sha256": "$sha256",
                        "size": ${payload.size}
                      }
                    }
                """.trimIndent()
                server.enqueue(MockResponse.Builder().code(200).body(manifestBody).build())
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body(payloadText)
                        .build(),
                )

                val httpClient = OkHttpClient.Builder()
                    .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
                    .build()
                var launchedFile: File? = null
                val controller = JvmHawkzOtaController(
                    platform = HawkzOtaPlatform.Windows,
                    currentBuild = 5L,
                    manifestUrl = "$baseUrl/native-version.json",
                    client = httpClient,
                    resolveTargetFile = { File(tempDir, "NativeCloud-hawkz-Setup.msi") },
                    launchInstaller = { file, _ -> launchedFile = file },
                )

                val checked = controller.checkForUpdate(automatic = true)
                val available = assertIs<HawkzOtaStatus.Available>(checked)
                assertEquals(7L, available.update.buildOrVersionCode)

                controller.installUpdate(available.update)
                assertEquals(File(tempDir, "NativeCloud-hawkz-Setup.msi"), launchedFile)
                assertTrue(launchedFile!!.isFile)
                assertIs<HawkzOtaStatus.Installing>(controller.observeStatus().first())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun rejectsTamperedDownloadBeforeLaunchingInstaller(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("hawkz-ota-bad-sha").toFile()
        try {
            val payloadText = "tampered-installer-payload"
            val payload = payloadText.encodeToByteArray()
            val expectedSha = "0".repeat(64)

            val ca = syntheticTrustAuthority("Hawkz Test CA")
            val leaf = syntheticLeaf("localhost", ca)
            val serverCerts = HandshakeCertificates.Builder().heldCertificate(leaf).build()
            val clientCerts = HandshakeCertificates.Builder()
                .addTrustedCertificate(ca.certificate)
                .build()

            MockWebServer().use { server ->
                server.useHttps(serverCerts.sslSocketFactory())
                server.start()
                val baseUrl = "https://localhost:${server.port}"
                val manifestBody = """
                    {
                      "windows": {
                        "version": "1.0.0-hawkz.8",
                        "build": 8,
                        "url": "$baseUrl/NativeCloud-hawkz-Setup.msi",
                        "sha256": "$expectedSha",
                        "size": ${payload.size}
                      }
                    }
                """.trimIndent()
                server.enqueue(MockResponse.Builder().code(200).body(manifestBody).build())
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body(payloadText)
                        .build(),
                )

                val httpClient = OkHttpClient.Builder()
                    .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
                    .build()
                var launched = false
                val target = File(tempDir, "NativeCloud-hawkz-Setup.msi")
                val controller = JvmHawkzOtaController(
                    platform = HawkzOtaPlatform.Windows,
                    currentBuild = 5L,
                    manifestUrl = "$baseUrl/native-version.json",
                    client = httpClient,
                    resolveTargetFile = { target },
                    launchInstaller = { _, _ -> launched = true },
                )

                val checked = controller.checkForUpdate(automatic = false)
                val available = assertIs<HawkzOtaStatus.Available>(checked)
                controller.installUpdate(available.update)

                assertFalse(launched)
                assertFalse(target.exists())
                val errorState = assertIs<HawkzOtaStatus.Error>(controller.observeStatus().first())
                assertTrue("SHA-256" in errorState.message)

                controller.dismissUpdate(8L)
                assertIs<HawkzOtaStatus.Idle>(controller.observeStatus().first())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
