package io.github.jpbaking.smsgateway.companion.ui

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.backup.BackupConfig
import io.github.jpbaking.smsgateway.backup.BackupFrequency
import io.github.jpbaking.smsgateway.backup.BackupManager
import io.github.jpbaking.smsgateway.backup.BackupUiState
import io.github.jpbaking.smsgateway.backup.ParsedBackupArchive
import io.github.jpbaking.smsgateway.companion.CompanionApp
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private enum class CompanionBackupPurpose {
    SELECT_ONLY,
    MANUAL_BACKUP,
    ENABLE_SCHEDULED,
}

@Composable
internal fun BackupCard(app: CompanionApp) {
    val config by app.backupManager.config.collectAsStateWithLifecycle()
    val uiState by app.backupManager.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var pendingPurpose by remember { mutableStateOf<CompanionBackupPurpose?>(null) }
    var warningFor by remember { mutableStateOf<CompanionBackupPurpose?>(null) }
    var pendingRestore by remember { mutableStateOf<ParsedBackupArchive?>(null) }
    var inspectError by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) app.backupManager.refreshConfig()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val purpose = pendingPurpose
        pendingPurpose = null
        if (uri == null) return@rememberLauncherForActivityResult
        app.backupManager.setBackupFolder(uri).onSuccess {
            when (purpose) {
                CompanionBackupPurpose.MANUAL_BACKUP -> app.backupManager.runManualBackup()
                CompanionBackupPurpose.ENABLE_SCHEDULED -> app.backupManager.setScheduledEnabled(true)
                else -> Unit
            }
        }
    }

    val restoreFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        inspectError = null
        scope.launch {
            app.backupManager.inspectBackup(uri)
                .onSuccess { pendingRestore = it }
                .onFailure { inspectError = it.message ?: "Could not read backup file." }
        }
    }

    val hasFolder = app.backupManager.hasWritableFolder()
    val busy = uiState is BackupUiState.Busy

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Backup & restore", style = MaterialTheme.typography.titleSmall)
            Text(
                "Saves your gateway connection settings, API key, Cloudflare Access token, and read " +
                    "states to an unencrypted .zip file in a folder you choose. A pre-update backup also " +
                    "runs before in-app APK updates.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Backup folder: ${if (hasFolder) config.folderDisplayName ?: "Selected" else "Not set"}",
                style = MaterialTheme.typography.bodySmall,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    onClick = {
                        inspectError = null
                        warningFor = CompanionBackupPurpose.MANUAL_BACKUP
                    },
                ) { Text("Back up now") }

                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        inspectError = null
                        restoreFilePicker.launch(arrayOf("application/zip", "*/*"))
                    },
                ) { Text("Restore…") }
            }

            TextButton(
                enabled = !busy,
                onClick = {
                    pendingPurpose = CompanionBackupPurpose.SELECT_ONLY
                    folderPicker.launch(null)
                },
            ) { Text(if (hasFolder) "Change backup folder" else "Choose backup folder") }

            when (val s = uiState) {
                is BackupUiState.Busy -> {
                    Text(s.message, style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is BackupUiState.Success -> {
                    Text(s.message, style = MaterialTheme.typography.bodySmall)
                }
                is BackupUiState.Error -> {
                    Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                BackupUiState.Idle -> Unit
            }

            inspectError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            HorizontalDivider()

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Scheduled backups", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Automatically saves an unencrypted .zip backup on the schedule below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = config.scheduledEnabled,
                    enabled = !busy,
                    onCheckedChange = { enable ->
                        if (enable) {
                            warningFor = CompanionBackupPurpose.ENABLE_SCHEDULED
                        } else {
                            app.backupManager.setScheduledEnabled(false)
                        }
                    },
                )
            }

            if (config.scheduledEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BackupFrequency.entries.forEach { freq ->
                        FilterChip(
                            selected = config.frequency == freq,
                            onClick = { app.backupManager.setFrequency(freq) },
                            label = { Text(freq.label) },
                        )
                    }
                }
            }

            Text("Keep last backups", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BackupConfig.KEEP_LAST_OPTIONS.forEach { count ->
                    FilterChip(
                        selected = config.keepLast == count,
                        onClick = { app.backupManager.setKeepLast(count) },
                        label = { Text(count.toString()) },
                    )
                }
            }

            if (config.lastBackupAtMs > 0L) {
                val fileNote = config.lastBackupFileName?.let { " ($it)" }.orEmpty()
                Text(
                    "Last backup: ${formatBackupTime(config.lastBackupAtMs)}$fileNote",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            config.lastBackupError?.let {
                Text(
                    "Last backup error: $it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    warningFor?.let { purpose ->
        val needsFolder = !app.backupManager.hasWritableFolder()
        val title = when (purpose) {
            CompanionBackupPurpose.MANUAL_BACKUP -> "Create unencrypted backup?"
            CompanionBackupPurpose.ENABLE_SCHEDULED -> "Enable scheduled unencrypted backups?"
            CompanionBackupPurpose.SELECT_ONLY -> "Choose backup folder"
        }
        val extra = if (needsFolder) {
            "\n\nNext, you will be asked to choose and grant access to a backup folder."
        } else {
            ""
        }
        AlertDialog(
            onDismissRequest = { warningFor = null },
            title = { Text(title) },
            text = { Text(BackupManager.UNENCRYPTED_WARNING + extra) },
            confirmButton = {
                TextButton(onClick = {
                    warningFor = null
                    if (needsFolder) {
                        pendingPurpose = purpose
                        folderPicker.launch(null)
                    } else {
                        when (purpose) {
                            CompanionBackupPurpose.MANUAL_BACKUP -> app.backupManager.runManualBackup()
                            CompanionBackupPurpose.ENABLE_SCHEDULED -> app.backupManager.setScheduledEnabled(true)
                            else -> Unit
                        }
                    }
                }) { Text(if (needsFolder) "Choose folder" else "Continue") }
            },
            dismissButton = { TextButton(onClick = { warningFor = null }) { Text("Cancel") } },
        )
    }

    pendingRestore?.let { archive ->
        val m = archive.manifest
        val details = buildString {
            append("Created: ${formatBackupTime(m.createdAtMs)}\n")
            append("App version: ${m.appVersion}\n")
            if (m.summary.isNotBlank()) append("Contents: ${m.summary}\n")
            append("\nThis will REPLACE your current gateway settings, API key, and conversation read states.")
        }
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("Restore backup?") },
            text = { Text(details) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    app.backupManager.restore(archive)
                }) { Text("Replace & restore", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("Cancel") } },
        )
    }
}

private fun formatBackupTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
