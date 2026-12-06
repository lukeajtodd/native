package dev.obiente.nextcloudnative.app

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Shared JVM/Android implementation for fetching `native-version.json`, downloading the update
 * artifact, verifying its SHA-256 digest, and delegating installer launch to platform hooks.
 */
class JvmHawkzOtaController(
    private val platform: HawkzOtaPlatform?,
    override val currentBuild: Long,
    private val manifestUrl: String = HAWKZ_VERSION_MANIFEST_URL,
    private val client: OkHttpClient = buildHawkzOtaHttpClient(),
    private val resolveTargetFile: (HawkzOtaAvailableUpdate) -> File,
    private val preflightInstall: suspend (HawkzOtaAvailableUpdate) -> String? = { null },
    private val launchInstaller: suspend (File, HawkzOtaAvailableUpdate) -> Unit,
) : HawkzOtaController {
    override val platformLabel: String = platform?.label ?: "Unsupported"
    private val statusFlow = MutableStateFlow<HawkzOtaStatus>(HawkzOtaStatus.Idle)
    private val mutex = Mutex()
    @Volatile private var dismissedBuild: Long? = null

    override fun observeStatus(): Flow<HawkzOtaStatus> = statusFlow.asStateFlow()

    override suspend fun checkForUpdate(automatic: Boolean): HawkzOtaStatus = withContext(Dispatchers.IO) {
        val activePlatform = platform ?: return@withContext HawkzOtaStatus.Idle
        if (manifestUrl.isBlank()) {
            return@withContext statusFlow.value
        }
        // Automatic startup checks stay quiet on local dev builds that have no injected build number.
        if (automatic && currentBuild <= 0L) {
            return@withContext statusFlow.value
        }
        val current = statusFlow.value
        if (
            current is HawkzOtaStatus.Downloading ||
            current is HawkzOtaStatus.Verifying ||
            current is HawkzOtaStatus.Installing
        ) {
            return@withContext current
        }
        if (!automatic) {
            dismissedBuild = null
            statusFlow.value = HawkzOtaStatus.Checking
        }

        val outcome = try {
            val manifestBytes = fetchBoundedBytes(client, manifestUrl, HAWKZ_MAX_MANIFEST_BYTES)
            val manifest = parseHawkzVersionManifest(manifestBytes)
            val update = selectHawkzOtaUpdate(manifest, activePlatform, currentBuild)
            when {
                update == null -> HawkzOtaStatus.UpToDate(currentBuild)
                automatic && dismissedBuild == update.buildOrVersionCode -> HawkzOtaStatus.Idle
                else -> HawkzOtaStatus.Available(update)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (automatic) {
                HawkzOtaStatus.Idle
            } else {
                HawkzOtaStatus.Error(failure.message ?: "Could not check for updates.")
            }
        }

        if (!automatic || outcome is HawkzOtaStatus.Available) {
            statusFlow.value = outcome
        }
        outcome
    }

    override suspend fun installUpdate(update: HawkzOtaAvailableUpdate) {
        if (!mutex.tryLock()) return
        try {
            validateHawkzOtaCandidate(update)
            val blockedMessage = preflightInstall(update)
            if (blockedMessage != null) {
                statusFlow.value = HawkzOtaStatus.Error(blockedMessage, update)
                return
            }
            withContext(Dispatchers.IO) {
                val targetFile = resolveTargetFile(update)
                val parentDir = requireNotNull(targetFile.parentFile) {
                    "Update download directory is unavailable."
                }
                check(parentDir.isDirectory || parentDir.mkdirs()) {
                    "Could not create update download directory."
                }
                val partFile = File(parentDir, "${targetFile.name}.part")
                partFile.delete()
                try {
                    val reusable = targetFile.isFile &&
                        (update.size == null || targetFile.length() == update.size) &&
                        sha256Hex(targetFile) == update.sha256
                    if (!reusable) {
                        targetFile.delete()
                        statusFlow.value = HawkzOtaStatus.Downloading(update, 0L, update.size)
                        downloadUpdateFile(
                            client = client,
                            url = update.url,
                            expectedSize = update.size,
                            destination = partFile,
                            onProgress = { downloaded, total ->
                                statusFlow.value = HawkzOtaStatus.Downloading(update, downloaded, total)
                            },
                        )
                        statusFlow.value = HawkzOtaStatus.Verifying(update)
                        val actualSha = sha256Hex(partFile)
                        check(actualSha == update.sha256) {
                            "SHA-256 verification failed for update download."
                        }
                        Files.move(
                            partFile.toPath(),
                            targetFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    } else {
                        statusFlow.value = HawkzOtaStatus.Verifying(update)
                    }
                    statusFlow.value = HawkzOtaStatus.Installing(update)
                    launchInstaller(targetFile, update)
                    if (platform == HawkzOtaPlatform.Android) {
                        statusFlow.value = HawkzOtaStatus.Available(update)
                    }
                } finally {
                    partFile.delete()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            statusFlow.value = HawkzOtaStatus.Error(
                message = failure.message ?: "Update installation failed.",
                update = update,
            )
        } finally {
            mutex.unlock()
        }
    }

    override fun dismissUpdate(buildOrVersionCode: Long) {
        dismissedBuild = buildOrVersionCode
        val current = statusFlow.value
        val currentBuildCode = when (current) {
            is HawkzOtaStatus.Available -> current.update.buildOrVersionCode
            is HawkzOtaStatus.Error -> current.update?.buildOrVersionCode
            else -> null
        }
        if (currentBuildCode == buildOrVersionCode) {
            statusFlow.value = HawkzOtaStatus.Idle
        }
    }

    override fun clearError() {
        if (statusFlow.value is HawkzOtaStatus.Error) {
            statusFlow.value = HawkzOtaStatus.Idle
        }
    }
}

fun buildHawkzOtaHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .callTimeout(10, TimeUnit.MINUTES)
    .followRedirects(true)
    .followSslRedirects(true)
    .build()

fun sanitizeHawkzDownloadFileName(url: String, fallbackName: String): String {
    val rawName = url.substringAfterLast('/').substringBefore('?').substringBefore('#')
    if (rawName.isBlank() || rawName == "." || rawName == ".." || '/' in rawName || '\\' in rawName) {
        return fallbackName
    }
    return rawName.filter { it.isLetterOrDigit() || it in setOf('.', '-', '_') }
        .ifBlank { fallbackName }
}

private fun fetchBoundedBytes(client: OkHttpClient, url: String, maxBytes: Long): ByteArray {
    val request = Request.Builder()
        .url(url)
        .header("Cache-Control", "no-cache")
        .get()
        .build()
    client.newCall(request).execute().use { response ->
        check(response.isSuccessful) { "Update manifest request failed (HTTP ${response.code})." }
        val body = requireNotNull(response.body) { "Update manifest response was empty." }
        val contentLength = body.contentLength()
        check(contentLength == -1L || contentLength <= maxBytes) {
            "Update manifest exceeds the allowed size."
        }
        body.byteStream().use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                check(output.size().toLong() + read <= maxBytes) {
                    "Update manifest exceeds the allowed size."
                }
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }
}

private fun downloadUpdateFile(
    client: OkHttpClient,
    url: String,
    expectedSize: Long?,
    destination: File,
    onProgress: (Long, Long?) -> Unit,
) {
    val request = Request.Builder().url(url).get().build()
    client.newCall(request).execute().use { response ->
        check(response.isSuccessful) { "Update download failed (HTTP ${response.code})." }
        val body = requireNotNull(response.body) { "Update download returned no body." }
        val contentLength = body.contentLength().takeIf { it > 0L }
        val totalBytes = expectedSize ?: contentLength
        check(totalBytes == null || totalBytes <= HAWKZ_MAX_INSTALLER_BYTES) {
            "Update installer exceeds the allowed size."
        }
        if (expectedSize != null && contentLength != null) {
            check(contentLength == expectedSize) {
                "Update download size ($contentLength) does not match manifest ($expectedSize)."
            }
        }
        FileOutputStream(destination).use { output ->
            body.byteStream().use { input ->
                val buffer = ByteArray(32 * 1024)
                var downloaded = 0L
                var lastReported = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    downloaded += read
                    check(downloaded <= (expectedSize ?: HAWKZ_MAX_INSTALLER_BYTES)) {
                        "Update download exceeded its expected size."
                    }
                    output.write(buffer, 0, read)
                    if (downloaded - lastReported >= 256L * 1024L) {
                        lastReported = downloaded
                        onProgress(downloaded, totalBytes)
                    }
                }
                if (expectedSize != null) {
                    check(downloaded == expectedSize) {
                        "Update download ended early ($downloaded of $expectedSize bytes)."
                    }
                }
                onProgress(downloaded, totalBytes ?: downloaded)
            }
            output.fd.sync()
        }
    }
}

private fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
    }
}
