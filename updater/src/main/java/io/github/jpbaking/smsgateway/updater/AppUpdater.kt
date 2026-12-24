package io.github.jpbaking.smsgateway.updater

import android.content.Context
import io.github.jpbaking.smsgateway.backup.BackupHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object NoPublishedRelease : UpdateState
    data class UpToDate(val currentVersion: String, val latestTag: String) : UpdateState
    data class UpdateAvailable(
        val release: ReleaseInfo,
        val currentVersion: String,
        val isMajorUpgrade: Boolean,
    ) : UpdateState
    data class Downloading(
        val release: ReleaseInfo,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val isMajorUpgrade: Boolean,
    ) : UpdateState
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val apkFile: File,
        val verifiedSha256: Boolean,
        val isMajorUpgrade: Boolean,
    ) : UpdateState
    data class BackingUpBeforeInstall(val release: ReleaseInfo) : UpdateState
    data class Installing(val release: ReleaseInfo) : UpdateState
    data class Error(val message: String, val release: ReleaseInfo? = null) : UpdateState
}

/**
 * Coordinates update checks, opt-in scheduled auto-updates (non-major only), APK downloads,
 * SHA-256 verification, and installer/browser handoff against the latest published GitHub release.
 *
 * Default behavior opens the latest GitHub release page in the browser (no extra install
 * permission required). In-app APK download/install is optional and automatically falls back to
 * opening the release page when install permission is not granted.
 */
class AppUpdater(
    context: Context,
    private val currentVersion: String,
    private val apkAssetPrefix: String,
    private val appName: String,
    private val owner: String = DEFAULT_REPO_OWNER,
    private val repo: String = DEFAULT_REPO_NAME,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val client: GitHubReleaseClient = GitHubReleaseClient("$repo/$currentVersion"),
) {
    private val appContext = context.applicationContext
    private val prefs = UpdatePreferences(appContext)

    private val _config = MutableStateFlow(prefs.loadConfig())
    val config: StateFlow<UpdateConfig> = _config.asStateFlow()

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var activeJob: Job? = null
    private var lastReady: UpdateState.ReadyToInstall? = null

    init {
        syncSchedule(_config.value)
        refreshFromDisk()
        scope.launch {
            InstallStatusReceiver.outcomes.collect { outcome ->
                val ready = lastReady
                when (outcome) {
                    InstallOutcome.PendingUserAction, InstallOutcome.Aborted -> {
                        if (_state.value is UpdateState.Installing && ready != null) {
                            _state.value = ready
                        }
                    }
                    InstallOutcome.Succeeded -> {
                        prefs.savePendingUpdate(null)
                        ApkInstaller.clearCache(appContext)
                        if (ready != null) {
                            _state.value = UpdateState.UpToDate(currentVersion, ready.release.tagName)
                        }
                    }
                    is InstallOutcome.Failed -> {
                        // Back to ReadyToInstall while Android asks the user to confirm.
                        if (_state.value is UpdateState.Installing || (ready != null && _state.value == ready)) {
                            _state.value = UpdateState.Error(outcome.message, ready?.release)
                        }
                    }
                }
            }
        }
    }

    /** Reloads any pending update written by [UpdateCheckWorker] in the background. */
    fun refreshFromDisk() {
        _config.value = prefs.loadConfig()
        if (_state.value is UpdateState.Checking ||
            _state.value is UpdateState.Downloading ||
            _state.value is UpdateState.BackingUpBeforeInstall ||
            _state.value is UpdateState.Installing
        ) return

        val pending = prefs.loadPendingUpdate() ?: return
        if (!SemVer.isNewer(pending.release.versionName, currentVersion)) {
            prefs.savePendingUpdate(null)
            ApkInstaller.clearCache(appContext)
            if (_state.value is UpdateState.UpdateAvailable || _state.value is UpdateState.ReadyToInstall) {
                _state.value = UpdateState.Idle
            }
            return
        }

        val apkFile = pending.downloadedFilePath?.let(::File)?.takeIf { it.isFile }
        val isMajor = SemVer.isMajorUpgrade(pending.release.versionName, currentVersion)
        _state.value = if (apkFile != null && !isMajor) {
            UpdateState.ReadyToInstall(pending.release, apkFile, pending.verifiedSha256, isMajorUpgrade = false)
        } else {
            UpdateState.UpdateAvailable(pending.release, currentVersion, isMajorUpgrade = isMajor)
        }
    }

    fun setAutoUpdateEnabled(enabled: Boolean) {
        prefs.setAutoUpdateEnabled(enabled)
        val updated = prefs.loadConfig()
        _config.value = updated
        syncSchedule(updated)
    }

    fun setFrequency(frequency: UpdateFrequency) {
        prefs.setFrequency(frequency)
        val updated = prefs.loadConfig()
        _config.value = updated
        syncSchedule(updated)
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        prefs.setWifiOnly(wifiOnly)
        val updated = prefs.loadConfig()
        _config.value = updated
        syncSchedule(updated)
    }

    fun checkForUpdates() {
        if (_state.value is UpdateState.Downloading) return
        activeJob?.cancel()
        _state.value = UpdateState.Checking
        activeJob = scope.launch {
            try {
                val result = client.fetchLatestRelease(owner, repo, apkAssetPrefix)
                prefs.setLastCheckedAtMs(System.currentTimeMillis())
                _config.value = prefs.loadConfig()

                when (result) {
                    LatestReleaseResult.NoPublishedRelease -> {
                        prefs.savePendingUpdate(null)
                        _state.value = UpdateState.NoPublishedRelease
                    }
                    is LatestReleaseResult.Found -> {
                        val release = result.release
                        if (!SemVer.isNewer(release.versionName, currentVersion)) {
                            prefs.savePendingUpdate(null)
                            ApkInstaller.clearCache(appContext)
                            _state.value = UpdateState.UpToDate(currentVersion, release.tagName)
                            return@launch
                        }

                        val isMajor = SemVer.isMajorUpgrade(release.versionName, currentVersion)
                        val existing = prefs.loadPendingUpdate()
                        val existingFile = existing?.downloadedFilePath?.let(::File)?.takeIf { it.isFile }
                        if (existing != null &&
                            existing.release.tagName == release.tagName &&
                            existingFile != null
                        ) {
                            _state.value = UpdateState.ReadyToInstall(
                                release = release,
                                apkFile = existingFile,
                                verifiedSha256 = existing.verifiedSha256,
                                isMajorUpgrade = isMajor,
                            )
                        } else {
                            prefs.savePendingUpdate(
                                PendingUpdate(
                                    release = release,
                                    isMajorUpgrade = isMajor,
                                ),
                            )
                            _state.value = UpdateState.UpdateAvailable(release, currentVersion, isMajor)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = UpdateState.Error(e.message ?: "Could not check for updates.")
            }
        }
    }

    fun download(release: ReleaseInfo) {
        if (_state.value is UpdateState.Downloading) return
        val previous = activeJob
        val isMajor = SemVer.isMajorUpgrade(release.versionName, currentVersion)
        _state.value = UpdateState.Downloading(release, 0L, release.assetSizeBytes, isMajor)
        activeJob = scope.launch {
            // A cancelled download may still be deleting its files, which have the same names.
            previous?.cancelAndJoin()
            try {
                ApkInstaller.clearCache(appContext)
                val dest = File(ApkInstaller.updatesDir(appContext), release.assetName)
                var lastReportMs = 0L
                val verified = client.downloadApk(
                    url = release.assetUrl,
                    destination = dest,
                    expectedSha256 = release.expectedSha256,
                    fallbackTotalBytes = release.assetSizeBytes,
                ) { downloaded, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastReportMs >= 100L || (total > 0L && downloaded >= total)) {
                        lastReportMs = now
                        // Progress can still come in after a cancel, which must keep its state.
                        _state.update {
                            if (it is UpdateState.Downloading) {
                                UpdateState.Downloading(release, downloaded, total, isMajor)
                            } else {
                                it
                            }
                        }
                    }
                }
                prefs.savePendingUpdate(
                    PendingUpdate(
                        release = release,
                        isMajorUpgrade = isMajor,
                        downloadedFilePath = dest.absolutePath,
                        verifiedSha256 = verified,
                    ),
                )
                _state.value = UpdateState.ReadyToInstall(release, dest, verified, isMajor)
            } catch (e: CancellationException) {
                throw e // cancelDownload() has already updated the state.
            } catch (e: Exception) {
                _state.value = UpdateState.Error(e.message ?: "Download failed.", release)
            }
        }
    }

    fun cancelDownload() {
        val downloading = _state.value as? UpdateState.Downloading ?: return
        activeJob?.cancel()
        _state.value = UpdateState.UpdateAvailable(
            release = downloading.release,
            currentVersion = currentVersion,
            isMajorUpgrade = downloading.isMajorUpgrade,
        )
    }

    fun openReleasePage(context: Context, release: ReleaseInfo? = null): Boolean {
        val url = release?.htmlUrl?.takeIf { it.isNotBlank() } ?: ApkInstaller.LATEST_RELEASE_URL
        return ApkInstaller.openReleasePage(context, url)
    }

    /**
     * Starts an in-app [PackageInstaller] session if install permission is granted.
     *
     * On Android 12+ when updating the same package, this installs unattended without a user tap
     * (and triggers `MY_PACKAGE_REPLACED` on the new version). On Android 9–11 or side-by-side
     * debug builds, [InstallStatusReceiver] opens the system confirmation prompt.
     *
     * If install permission is not granted, returns [InstallLaunchResult.NeedsPermission] so the
     * caller can default to [openReleasePage].
     */
    fun install(context: Context): InstallLaunchResult {
        val ready = _state.value as? UpdateState.ReadyToInstall
            ?: return InstallLaunchResult.Failed("No downloaded update is ready to install.")
        if (!ready.apkFile.isFile) {
            return InstallLaunchResult.Failed("Downloaded APK is no longer available. Download it again.")
        }
        if (!ApkInstaller.canRequestPackageInstalls(context)) {
            return InstallLaunchResult.NeedsPermission(ApkInstaller.unknownSourcesSettingsIntent(context))
        }
        val backupHost = appContext as? BackupHost
        if (backupHost != null && !backupHost.backupManager.hasWritableFolder()) {
            return InstallLaunchResult.NeedsBackupFolder
        }
        lastReady = ready
        // Before the coroutine starts, so that a second tap finds nothing left to install.
        _state.value = UpdateState.BackingUpBeforeInstall(ready.release)
        scope.launch {
            if (backupHost != null) {
                val backupResult = backupHost.backupManager.runBackupNow(reason = "preupdate")
                if (backupResult.isFailure) {
                    val reason = backupResult.exceptionOrNull()?.message ?: "Backup failed."
                    _state.value = UpdateState.Error("Pre-update backup failed: $reason Update aborted.", ready.release)
                    return@launch
                }
            }
            _state.value = UpdateState.Installing(ready.release)
            backupHost?.beforeSelfUpdate()
            val result = ApkInstaller.commitInstallSession(
                context = context,
                apkFile = ready.apkFile,
                requireUserAction = false,
                interactive = true,
                appName = appName,
                releaseTag = ready.release.tagName,
                releaseUrl = ready.release.htmlUrl,
            )
            if (result is InstallLaunchResult.Failed) {
                _state.value = UpdateState.Error(result.message, ready.release)
            } else if (result is InstallLaunchResult.NeedsPermission) {
                _state.value = ready
            }
        }
        return InstallLaunchResult.Committed
    }

    private fun syncSchedule(cfg: UpdateConfig) {
        if (cfg.autoUpdateEnabled) {
            UpdateCheckWorker.schedule(
                context = appContext,
                frequency = cfg.frequency,
                wifiOnly = cfg.wifiOnly,
                apkAssetPrefix = apkAssetPrefix,
                owner = owner,
                repo = repo,
                appName = appName,
            )
        } else {
            UpdateCheckWorker.cancel(appContext)
        }
    }

    companion object {
        const val DEFAULT_REPO_OWNER = "jpbaking"
        const val DEFAULT_REPO_NAME = "sms-gateway-android"
        const val GATEWAY_APK_PREFIX = "sms-gateway-"
        const val COMPANION_APK_PREFIX = "gateway-sms-companion-"
    }
}
