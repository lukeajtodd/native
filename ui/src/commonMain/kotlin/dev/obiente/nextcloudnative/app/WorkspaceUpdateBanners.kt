package dev.obiente.nextcloudnative.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.obiente.nextcloudnative.app.design.NextcloudSpacing
import kotlinx.coroutines.launch

@Composable
internal fun SupportUpdateAvailableBanner(
    reports: List<SupportDiagnosticsSubmissionState.SubmittedReport>,
    enabled: Boolean,
    onReview: () -> Unit,
) {
    val messageCount = reports.sumOf(SupportDiagnosticsSubmissionState.SubmittedReport::unreadMaintainerMessages)
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Obiente Support updated your report", style = MaterialTheme.typography.titleSmall)
                Text(
                    when {
                        messageCount == 1 -> "You have one new private support message."
                        messageCount > 1 -> "You have $messageCount new private support messages."
                        reports.size == 1 -> "The status of your private support report changed."
                        else -> "The status of ${reports.size} private support reports changed."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onReview, enabled = enabled) { Text("View support") }
        }
    }
}

@Composable
internal fun AppUpdateAvailableBanner(
    release: AppUpdateRelease,
    enabled: Boolean = true,
    onReview: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("nati.ve ${release.versionName} is available", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (release is AndroidDirectRelease) {
                        "Review the certificate-verified APK before installing."
                    } else {
                        "Review the update before installing."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onReview, enabled = enabled) { Text("Review update") }
        }
    }
}

/** Runs startup HawkZ OTA check and renders a dismissible 1-tap update banner above [content]. */
@Composable
internal fun HawkzOtaAppHost(
    services: NextcloudPlatformServices,
    content: @Composable () -> Unit,
) {
    val controller = remember(services) { services.hawkzOtaController() }
    if (controller == null) {
        content()
        return
    }
    val scope = rememberCoroutineScope()
    val status by remember(controller) { controller.observeStatus() }.collectAsState(HawkzOtaStatus.Idle)
    LaunchedEffect(controller) {
        controller.checkForUpdate(automatic = true)
    }
    val showBanner = status is HawkzOtaStatus.Available ||
        status is HawkzOtaStatus.Downloading ||
        status is HawkzOtaStatus.Verifying ||
        status is HawkzOtaStatus.Installing ||
        status is HawkzOtaStatus.Error
    if (!showBanner) {
        content()
        return
    }
    Column(modifier = Modifier.fillMaxSize()) {
        HawkzOtaUpdateBanner(
            status = status,
            onInstall = { update -> scope.launch { controller.installUpdate(update) } },
            onDismiss = { build -> controller.dismissUpdate(build) },
            onClearError = controller::clearError,
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
    }
}

@Composable
internal fun HawkzOtaUpdateBanner(
    status: HawkzOtaStatus,
    onInstall: (HawkzOtaAvailableUpdate) -> Unit,
    onDismiss: (Long) -> Unit,
    onClearError: () -> Unit,
) {
    val topInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    val isError = status is HawkzOtaStatus.Error
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.fillMaxWidth().windowInsetsPadding(topInsets).consumeWindowInsets(topInsets),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
            when (status) {
                is HawkzOtaStatus.Available -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Update available (v${status.update.version})", style = MaterialTheme.typography.titleSmall)
                            Text("Build ${status.update.buildOrVersionCode} ready to install.", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { onDismiss(status.update.buildOrVersionCode) }) { Text("Dismiss") }
                        Button(onClick = { onInstall(status.update) }) { Text("Install") }
                    }
                }
                is HawkzOtaStatus.Downloading -> {
                    val total = status.totalBytes
                    Text(
                        if (total != null && total > 0L) {
                            val pct = ((status.downloadedBytes * 100L) / total).coerceIn(0L, 100L)
                            "Downloading update v${status.update.version} ($pct%)..."
                        } else {
                            "Downloading update v${status.update.version}..."
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (total != null && total > 0L) {
                        LinearProgressIndicator(
                            progress = { (status.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                }
                is HawkzOtaStatus.Verifying -> {
                    Text("Verifying SHA-256 for v${status.update.version}...", style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                }
                is HawkzOtaStatus.Installing -> {
                    Text("Launching installer for v${status.update.version}...", style = MaterialTheme.typography.titleSmall)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                }
                is HawkzOtaStatus.Error -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(NextcloudSpacing.Small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Update failed", style = MaterialTheme.typography.titleSmall)
                            Text(status.message, style = MaterialTheme.typography.bodySmall)
                        }
                        val retryUpdate = status.update
                        TextButton(onClick = {
                            if (retryUpdate != null) onDismiss(retryUpdate.buildOrVersionCode) else onClearError()
                        }) { Text("Dismiss") }
                        if (retryUpdate != null) {
                            Button(onClick = { onInstall(retryUpdate) }) { Text("Install") }
                        }
                    }
                }
                HawkzOtaStatus.Idle,
                HawkzOtaStatus.Checking,
                is HawkzOtaStatus.UpToDate,
                -> Unit
            }
        }
    }
}
