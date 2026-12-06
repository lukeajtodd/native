package dev.obiente.nextcloudnative

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.obiente.nextcloudnative.app.HAWKZ_VERSION_MANIFEST_URL
import dev.obiente.nextcloudnative.app.HawkzOtaController
import dev.obiente.nextcloudnative.app.HawkzOtaPlatform
import dev.obiente.nextcloudnative.app.JvmHawkzOtaController
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Creates the Android self-hosted OTA controller using `BuildConfig.VERSION_CODE` and `FileProvider`. */
internal fun createAndroidHawkzOtaController(
    context: Context,
    manifestUrl: String = HAWKZ_VERSION_MANIFEST_URL,
    activityProvider: () -> Activity?,
): HawkzOtaController? {
    if (manifestUrl.isBlank()) return null
    val appContext = context.applicationContext
    return JvmHawkzOtaController(
        platform = HawkzOtaPlatform.Android,
        currentBuild = BuildConfig.VERSION_CODE.toLong(),
        manifestUrl = manifestUrl,
        resolveTargetFile = { update ->
            File(
                File(appContext.cacheDir, "app-updates"),
                "native-hawkz-android-${update.buildOrVersionCode}.apk",
            )
        },
        preflightInstall = {
            if (appContext.packageManager.canRequestPackageInstalls()) {
                null
            } else {
                withContext(Dispatchers.Main.immediate) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${appContext.packageName}"),
                    ).apply {
                        if (activityProvider() == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    (activityProvider() ?: appContext).startActivity(intent)
                }
                "Allow installs from nati.ve in Android settings, then tap Install again."
            }
        },
        launchInstaller = { apkFile, _ ->
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
            requireNotNull(archiveInfo) { "The downloaded file is not a valid Android APK." }
            check(archiveInfo.packageName == appContext.packageName) {
                "Update APK package ID (${archiveInfo.packageName}) does not match this app."
            }
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.sharedfiles",
                apkFile,
            )
            withContext(Dispatchers.Main.immediate) {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (activityProvider() == null) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                (activityProvider() ?: appContext).startActivity(intent)
            }
        },
    )
}
