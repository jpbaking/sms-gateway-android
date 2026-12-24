package io.github.jpbaking.smsgateway.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.BuildConfig
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.backup.BackupManager
import io.github.jpbaking.smsgateway.updater.ApkInstaller
import io.github.jpbaking.smsgateway.updater.InstallLaunchResult
import io.github.jpbaking.smsgateway.updater.ReleaseInfo
import io.github.jpbaking.smsgateway.updater.UpdateFrequency
import io.github.jpbaking.smsgateway.updater.UpdateState

@Composable
internal fun UpdateSection(app: GatewayApp) {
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
                    "auto_update" -> app.updater.setAutoUpdateEnabled(true)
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

    Section("Updates") {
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
                    "Installing ${s.release.tagName}… The app will restart when finished.",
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

        SwitchRow(
            label = "Auto-update (non-major)",
            checked = config.autoUpdateEnabled,
            onCheckedChange = { enable ->
                if (enable && !app.backupManager.hasWritableFolder()) {
                    folderDialogFor = "auto_update"
                } else {
                    app.updater.setAutoUpdateEnabled(enable)
                }
            },
            detail = "Periodically checks GitHub, backs up first, and installs minor/patch updates automatically on " +
                "Android 12+ (when install permission is granted). Major upgrades always need manual action.",
        )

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
            SwitchRow(
                label = "Only on Wi-Fi",
                checked = config.wifiOnly,
                onCheckedChange = app.updater::setWifiOnly,
                detail = "Auto-update waits for Wi-Fi that isn't set as metered. Turn off to also use mobile data " +
                    "(up to about 60 MB per update).",
            )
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
                "Last checked: ${formatDateTime(config.lastCheckedAtMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    folderDialogFor?.let { action ->
        ConfirmDialog(
            title = "Select backup folder first",
            text = "A backup is created automatically before installing updates. If backup fails, " +
                "the update is aborted.\n\n" + BackupManager.UNENCRYPTED_WARNING,
            confirmLabel = "Choose folder",
            destructive = false,
            onDismiss = { folderDialogFor = null },
            onConfirm = {
                folderDialogFor = null
                pendingFolderAction = action
                backupFolderPicker.launch(null)
            },
        )
    }
}

@Composable
internal fun UpdateBannerCard(
    app: GatewayApp,
    state: UpdateState,
    canInstall: Boolean,
    openAbout: () -> Unit,
) {
    val context = LocalContext.current
    when (state) {
        is UpdateState.ReadyToInstall -> {
            Section("Update ready") {
                Text(
                    buildString {
                        append("Version ${state.release.tagName} is downloaded.")
                        if (state.verifiedSha256) append(" SHA-256 verified.")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canInstall) {
                        Button(onClick = {
                            when (app.updater.install(context)) {
                                is InstallLaunchResult.NeedsPermission -> app.updater.openReleasePage(context, state.release)
                                InstallLaunchResult.NeedsBackupFolder -> openAbout()
                                else -> Unit
                            }
                        }) { Text("Install update") }
                        OutlinedButton(onClick = { app.updater.openReleasePage(context, state.release) }) {
                            Text("Release page")
                        }
                    } else {
                        Button(onClick = { app.updater.openReleasePage(context, state.release) }) {
                            Text("Open release page")
                        }
                        TextButton(onClick = openAbout) { Text("Update settings") }
                    }
                }
            }
        }
        is UpdateState.UpdateAvailable -> {
            Section(if (state.isMajorUpgrade) "Major upgrade available" else "Update available") {
                Text(
                    if (state.isMajorUpgrade) {
                        "Version ${state.release.tagName} is a major upgrade and requires manual confirmation."
                    } else {
                        "Version ${state.release.tagName} is available on GitHub."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { app.updater.openReleasePage(context, state.release) }) {
                        Text("Open release page")
                    }
                    TextButton(onClick = openAbout) { Text("Update settings") }
                }
            }
        }
        else -> Unit
    }
}

private fun formatUpdateBytes(bytes: Long): String = when {
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
