package dev.obiente.nextcloudnative.app

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

const val HAWKZ_VERSION_MANIFEST_URL = HawkzBuildConfig.OTA_MANIFEST_URL
const val HAWKZ_MAX_MANIFEST_BYTES = 64 * 1024L
const val HAWKZ_MAX_INSTALLER_BYTES = 512L * 1024L * 1024L

enum class HawkzOtaPlatform(val label: String) {
    Windows("Windows"),
    Android("Android"),
}

@Serializable
data class HawkzVersionManifest(
    val windows: HawkzWindowsRelease? = null,
    val android: HawkzAndroidRelease? = null,
    @SerialName("updated_at") val updatedAt: Long? = null,
)

@Serializable
data class HawkzWindowsRelease(
    val version: String,
    val build: Long,
    val url: String,
    val sha256: String,
    val size: Long? = null,
)

@Serializable
data class HawkzAndroidRelease(
    val version: String,
    @SerialName("version_code") val versionCode: Long,
    val url: String,
    val sha256: String,
    val size: Long? = null,
)

data class HawkzOtaAvailableUpdate(
    val version: String,
    val buildOrVersionCode: Long,
    val url: String,
    val sha256: String,
    val size: Long?,
)

sealed interface HawkzOtaStatus {
    data object Idle : HawkzOtaStatus
    data object Checking : HawkzOtaStatus
    data class UpToDate(val currentBuild: Long) : HawkzOtaStatus
    data class Available(val update: HawkzOtaAvailableUpdate) : HawkzOtaStatus
    data class Downloading(
        val update: HawkzOtaAvailableUpdate,
        val downloadedBytes: Long,
        val totalBytes: Long?,
    ) : HawkzOtaStatus
    data class Verifying(val update: HawkzOtaAvailableUpdate) : HawkzOtaStatus
    data class Installing(val update: HawkzOtaAvailableUpdate) : HawkzOtaStatus
    data class Error(
        val message: String,
        val update: HawkzOtaAvailableUpdate? = null,
    ) : HawkzOtaStatus
}

/** Platform hook for checking, downloading, verifying, and installing self-hosted HawkZ updates. */
interface HawkzOtaController {
    val currentBuild: Long
    val platformLabel: String
    fun observeStatus(): Flow<HawkzOtaStatus>
    suspend fun checkForUpdate(automatic: Boolean = false): HawkzOtaStatus
    suspend fun installUpdate(update: HawkzOtaAvailableUpdate)
    fun dismissUpdate(buildOrVersionCode: Long)
    fun clearError()
}

private val hawkzManifestJson = Json {
    ignoreUnknownKeys = true
    isLenient = false
}

/** Parses and validates a self-hosted `native-version.json` manifest. */
fun parseHawkzVersionManifest(bytes: ByteArray): HawkzVersionManifest {
    require(bytes.isNotEmpty() && bytes.size <= HAWKZ_MAX_MANIFEST_BYTES) {
        "Version manifest is empty or exceeds the size limit."
    }
    return hawkzManifestJson.decodeFromString<HawkzVersionManifest>(bytes.decodeToString())
}

/** Returns an update candidate if the manifest advertises a newer build for [platform] than [currentBuild]. */
fun selectHawkzOtaUpdate(
    manifest: HawkzVersionManifest,
    platform: HawkzOtaPlatform,
    currentBuild: Long,
): HawkzOtaAvailableUpdate? {
    val candidate = when (platform) {
        HawkzOtaPlatform.Windows -> manifest.windows?.let { win ->
            HawkzOtaAvailableUpdate(
                version = win.version.trim(),
                buildOrVersionCode = win.build,
                url = win.url.trim(),
                sha256 = win.sha256.trim().lowercase(),
                size = win.size,
            )
        }
        HawkzOtaPlatform.Android -> manifest.android?.let { apk ->
            HawkzOtaAvailableUpdate(
                version = apk.version.trim(),
                buildOrVersionCode = apk.versionCode,
                url = apk.url.trim(),
                sha256 = apk.sha256.trim().lowercase(),
                size = apk.size,
            )
        }
    } ?: return null

    validateHawkzOtaCandidate(candidate)
    return candidate.takeIf { it.buildOrVersionCode > currentBuild }
}

fun validateHawkzOtaCandidate(candidate: HawkzOtaAvailableUpdate) {
    require(candidate.version.isNotBlank() && candidate.version.length <= 64) {
        "Update version string is invalid."
    }
    require(candidate.buildOrVersionCode > 0L) {
        "Update build number must be positive."
    }
    require(candidate.url.startsWith("https://")) {
        "Update download URL must use HTTPS."
    }
    require(candidate.sha256.length == 64 && candidate.sha256.all { it in '0'..'9' || it in 'a'..'f' }) {
        "Update SHA-256 digest is invalid."
    }
    val size = candidate.size
    if (size != null) {
        require(size in 1L..HAWKZ_MAX_INSTALLER_BYTES) {
            "Update size is out of bounds."
        }
    }
}
