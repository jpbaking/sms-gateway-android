package io.github.jpbaking.smsgateway.companion.ui

import android.Manifest
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.backup.BackupManager
import io.github.jpbaking.smsgateway.companion.BuildConfig
import io.github.jpbaking.smsgateway.companion.CompanionApp
import io.github.jpbaking.smsgateway.updater.ApkInstaller
import io.github.jpbaking.smsgateway.updater.InstallLaunchResult
import io.github.jpbaking.smsgateway.updater.ReleaseInfo
import io.github.jpbaking.smsgateway.updater.UpdateFrequency
import io.github.jpbaking.smsgateway.updater.UpdateState
import java.text.DateFormat
import java.util.Date

@Composable
internal fun UpdateCard(app: CompanionApp) {
    val context = LocalContext.current
    val state by app.updater.state.collectAsStateWithLifecycle()
    val config by app.updater.config.collectAsStateWithLifecycle()
    var installError by remember { mutableStateOf<String?>(null) }
    var permissionRefresh by remember { mutableIntStateOf(0) }
    var resumeInstallAfterPermission by remember { mutableStateOf(false) }
    var folderDialogFor by remember { mutableStateOf<String?>(null) } // "install" or "auto_update"
    var pendingFolderAction by remember { mutableStateOf<String?>(null) }

    val canInstall = remember(permissionRefresh) { ApkInstaller.canRequestPackageInstalls(context) }

    fun openRelease(ctx: Context, release: ReleaseInfo? = null) {
        if (!app.updater.openReleasePage(ctx, release)) {
            Toast.makeText(ctx, "No browser found to open the GitHub release page.", Toast.LENGTH_LONG).show()
        }
    }

    fun triggerInstall(ctx: Context, release: ReleaseInfo) {
        installError = null
        when (val result = app.updater.install(ctx)) {
            InstallLaunchResult.Committed -> {
                resumeInstallAfterPermission = false
            }
            is InstallLaunchResult.NeedsPermission -> {
                // Default to opening the latest release page when install permission isn't granted.
                openRelease(ctx, release)
            }
            InstallLaunchResult.NeedsBackupFolder -> {
                folderDialogFor = "install"
            }
            is InstallLaunchResult.Failed -> {
                installError = result.message
            }
        }
    }

    // Android 13+ asks before an app may notify. Updates work without it, only silently.
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    fun enableAutoUpdate() {
        app.updater.setAutoUpdateEnabled(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val backupFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val action = pendingFolderAction
        pendingFolderAction = null
        if (uri == null) return@rememberLauncherForActivityResult
        app.backupManager.setBackupFolder(uri)
            .onSuccess {
                when (action) {
                    "install" -> (app.updater.state.value as? UpdateState.ReadyToInstall)?.let {
                        triggerInstall(context, it.release)
                    }
                    "auto_update" -> enableAutoUpdate()
                }
            }
            .onFailure { installError = it.message ?: "Could not use selected backup folder." }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, resumeInstallAfterPermission) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionRefresh++
                app.updater.refreshFromDisk()
                if (resumeInstallAfterPermission && ApkInstaller.canRequestPackageInstalls(context)) {
                    resumeInstallAfterPermission = false
                    (app.updater.state.value as? UpdateState.ReadyToInstall)?.let {
                        triggerInstall(context, it.release)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Updates", style = MaterialTheme.typography.titleSmall)
            Text(
                "Checks GitHub for the latest published release (drafts and pre-releases are ignored). " +
                    "By default, updates open the release page in your browser.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (BuildConfig.DEBUG) {
                Text(
                    "This is a debug build. Installing a published release installs it alongside this app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when (val s = state) {
                UpdateState.Idle -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            installError = null
                            app.updater.checkForUpdates()
                        }) { Text("Check for updates") }
                        TextButton(onClick = { openRelease(context) }) { Text("Release page") }
                    }
                }

                UpdateState.Checking -> {
                    Text("Checking GitHub for the latest published release…", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                UpdateState.NoPublishedRelease -> {
                    Text("No published release on GitHub yet.", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { app.updater.checkForUpdates() }) { Text("Check again") }
                        TextButton(onClick = { openRelease(context) }) { Text("Release page") }
                    }
                }

                is UpdateState.UpToDate -> {
                    Text(
                        "Up to date (${s.currentVersion}; latest published is ${s.latestTag}).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { app.updater.checkForUpdates() }) { Text("Check again") }
                        TextButton(onClick = { openRelease(context) }) { Text("Release page") }
                    }
                }

                is UpdateState.UpdateAvailable -> {
                    val heading = if (s.isMajorUpgrade) {
                        "Major upgrade ${s.release.tagName} is available (installed: ${s.currentVersion}). " +
                            "Major upgrades require manual confirmation."
                    } else {
                        "Version ${s.release.tagName} is available (installed: ${s.currentVersion})."
                    }
                    Text(heading, style = MaterialTheme.typography.bodyMedium)
                    if (s.release.notes.isNotBlank()) {
                        Text(
                            s.release.notes.take(400),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { openRelease(context, s.release) }) { Text("Open release page") }
                        OutlinedButton(onClick = {
                            installError = null
                            app.updater.download(s.release)
                        }) { Text("Download in app") }
                    }
                }

                is UpdateState.Downloading -> {
                    val progressText = if (s.totalBytes > 0L) {
                        "Downloading ${s.release.tagName} (${formatUpdateBytes(s.bytesDownloaded)} / ${formatUpdateBytes(s.totalBytes)})…"
                    } else {
                        "Downloading ${s.release.tagName} (${formatUpdateBytes(s.bytesDownloaded)})…"
                    }
                    Text(progressText, style = MaterialTheme.typography.bodyMedium)
                    if (s.totalBytes > 0L) {
                        val fraction = (s.bytesDownloaded.toFloat() / s.totalBytes.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    OutlinedButton(onClick = { app.updater.cancelDownload() }) { Text("Cancel") }
                }

                is UpdateState.ReadyToInstall -> {
                    val summary = buildString {
                        append("${s.release.tagName} is downloaded.")
                        if (s.verifiedSha256) append(" SHA-256 verified.")
                    }
                    Text(summary, style = MaterialTheme.typography.bodyMedium)
                    if (!canInstall) {
                        Text(
                            "Install permission is not granted, so the default action opens the GitHub release page. " +
                                "Or allow in-app installs to install directly.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (canInstall) {
                            Button(onClick = { triggerInstall(context, s.release) }) { Text("Install update") }
                            OutlinedButton(onClick = { openRelease(context, s.release) }) { Text("Release page") }
                        } else {
                            Button(onClick = { openRelease(context, s.release) }) { Text("Open release page") }
                            OutlinedButton(onClick = {
                                resumeInstallAfterPermission = true
                                context.startActivity(ApkInstaller.unknownSourcesSettingsIntent(context))
                            }) { Text("Allow installs") }
                        }
                    }
                }

                is UpdateState.BackingUpBeforeInstall -> {
                    Text(
                        "Backing up data before installing ${s.release.tagName}…",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                is UpdateState.Installing -> {
                    Text(
                        "Installing ${s.release.tagName}… The app will close while updating.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                is UpdateState.Error -> {
                    Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { app.updater.checkForUpdates() }) { Text("Check again") }
                        TextButton(onClick = { openRelease(context, s.release) }) { Text("Release page") }
                    }
                }
            }

            installError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            HorizontalDivider()

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-update (non-major)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Periodically checks GitHub and installs minor/patch updates automatically on Android 12+ " +
                            "(when install permission is granted). Major upgrades always need manual action.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = config.autoUpdateEnabled,
                    onCheckedChange = { enable ->
                        if (enable && !app.backupManager.hasWritableFolder()) {
                            folderDialogFor = "auto_update"
                        } else if (enable) {
                            enableAutoUpdate()
                        } else {
                            app.updater.setAutoUpdateEnabled(false)
                        }
                    },
                )
            }

            if (config.autoUpdateEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UpdateFrequency.entries.forEach { freq ->
                        FilterChip(
                            selected = config.frequency == freq,
                            onClick = { app.updater.setFrequency(freq) },
                            label = { Text(freq.label) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Only on Wi-Fi", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Auto-update waits for Wi-Fi that isn't set as metered. Turn off to also use mobile data.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = config.wifiOnly, onCheckedChange = app.updater::setWifiOnly)
                }
                if (!canInstall) {
                    Text(
                        "In-app install permission is off, so updates will default to opening the release page.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = {
                        context.startActivity(ApkInstaller.unknownSourcesSettingsIntent(context))
                    }) { Text("Allow in-app installs") }
                }
            }

            if (config.lastCheckedAtMs > 0L) {
                Text(
                    "Last checked: ${formatCheckedTime(config.lastCheckedAtMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    folderDialogFor?.let { action ->
        AlertDialog(
            onDismissRequest = { folderDialogFor = null },
            title = { Text("Select backup folder first") },
            text = {
                Text(
                    "A backup is created automatically before installing updates. If backup fails, " +
                        "the update is aborted.\n\n" + BackupManager.UNENCRYPTED_WARNING,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    folderDialogFor = null
                    pendingFolderAction = action
                    backupFolderPicker.launch(null)
                }) { Text("Choose folder") }
            },
            dismissButton = { TextButton(onClick = { folderDialogFor = null }) { Text("Cancel") } },
        )
    }
}

@Composable
internal fun UpdateBanner(app: CompanionApp, openSettings: () -> Unit) {
    val context = LocalContext.current
    val state by app.updater.state.collectAsStateWithLifecycle()
    when (val s = state) {
        is UpdateState.ReadyToInstall -> {
            val canInstall = ApkInstaller.canRequestPackageInstalls(context)
            Banner(
                text = "Update ${s.release.tagName} is downloaded and ready.",
                error = false,
                action = if (canInstall) "Install" else "Release page",
                onAction = {
                    if (canInstall) {
                        when (app.updater.install(context)) {
                            is InstallLaunchResult.NeedsPermission -> app.updater.openReleasePage(context, s.release)
                            InstallLaunchResult.NeedsBackupFolder -> openSettings()
                            else -> Unit
                        }
                    } else {
                        app.updater.openReleasePage(context, s.release)
                    }
                },
            )
        }
        is UpdateState.UpdateAvailable -> {
            val text = if (s.isMajorUpgrade) {
                "Major upgrade ${s.release.tagName} available (manual update required)."
            } else {
                "Update ${s.release.tagName} is available."
            }
            Banner(
                text = text,
                error = false,
                action = "Release page",
                onAction = {
                    if (!app.updater.openReleasePage(context, s.release)) openSettings()
                },
            )
        }
        else -> Unit
    }
}

private fun formatUpdateBytes(bytes: Long): String = when {
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}

private fun formatCheckedTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
