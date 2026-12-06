package dev.obiente.nextcloudnative.app

import java.io.File

internal const val HAWKZ_BUILD_NUMBER_PROPERTY = "HAWKZ_BUILD_NUMBER"
internal const val HAWKZ_BUILD_NUMBER_DOT_PROPERTY = "hawkz.buildNumber"

internal fun currentDesktopHawkzBuildNumber(): Long =
    (
        System.getProperty(HAWKZ_BUILD_NUMBER_PROPERTY)
            ?: System.getProperty(HAWKZ_BUILD_NUMBER_DOT_PROPERTY)
            ?: System.getenv(HAWKZ_BUILD_NUMBER_PROPERTY)
        )
        ?.trim()
        ?.toLongOrNull()
        ?: 0L

internal fun defaultWindowsTempUpdateDirectory(): File {
    val tempRoot = System.getenv("TEMP")?.takeIf(String::isNotBlank)
        ?: System.getenv("TMP")?.takeIf(String::isNotBlank)
        ?: System.getProperty("java.io.tmpdir", ".")
    return File(tempRoot)
}

/** Creates the desktop self-hosted OTA controller (active on Windows builds). */
internal fun createDesktopHawkzOtaController(
    osName: String = System.getProperty("os.name", ""),
    currentBuild: Long = currentDesktopHawkzBuildNumber(),
    manifestUrl: String = HAWKZ_VERSION_MANIFEST_URL,
    onWindowsExitRequested: () -> Unit,
): HawkzOtaController? {
    if (manifestUrl.isBlank()) return null
    val isWindows = osName.startsWith("Windows", ignoreCase = true)
    return JvmHawkzOtaController(
        platform = if (isWindows) HawkzOtaPlatform.Windows else null,
        currentBuild = currentBuild,
        manifestUrl = manifestUrl,
        resolveTargetFile = { update ->
            val fileName = sanitizeHawkzDownloadFileName(update.url, "NativeCloud-hawkz-Setup.msi")
            File(defaultWindowsTempUpdateDirectory(), fileName)
        },
        launchInstaller = { installerFile, _ ->
            launchWindowsHawkzInstaller(installerFile, onWindowsExitRequested)
        },
    )
}

internal fun launchWindowsHawkzInstaller(
    installerFile: File,
    onWindowsExitRequested: () -> Unit,
) {
    when (installerFile.extension.lowercase()) {
        "msi" -> {
            if (packagedDesktopLauncherPath() != null) {
                startWindowsInstallerAfterAppExit(installerFile)
            } else {
                ProcessBuilder(
                    "msiexec",
                    "/i",
                    installerFile.absolutePath,
                    "/qn",
                    "/norestart",
                ).start()
            }
        }
        "exe" -> {
            ProcessBuilder(
                installerFile.absolutePath,
                "/SILENT",
                "/CLOSEAPPLICATIONS",
                "/RESTARTAPPLICATIONS",
            ).start()
        }
        else -> error("Unsupported Windows installer format: ${installerFile.extension}")
    }
    onWindowsExitRequested()
}
