package io.github.jpbaking.smsgateway.updater

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.jpbaking.smsgateway.backup.BackupHost
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager job for opt-in auto-updates.
 *
 * - Runs only when the user opts into auto-updates (Daily / Weekly / Monthly).
 * - Non-major upgrades (same major version): downloads and SHA-256 verifies the APK in the
 *   background so it's ready to install, and notifies if permitted.
 * - Major upgrades (major version bump): never auto-downloads; records the available release so
 *   the user can trigger it manually.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = UpdatePreferences(applicationContext)
        if (!prefs.loadConfig().autoUpdateEnabled) return Result.success()

        // The installed version, not one saved when the check was scheduled: that is out of date
        // right after an update.
        val currentVersion = applicationContext.packageManager
            .getPackageInfo(applicationContext.packageName, 0).versionName ?: return Result.success()
        val apkPrefix = inputData.getString(KEY_APK_PREFIX) ?: return Result.success()
        val owner = inputData.getString(KEY_OWNER) ?: AppUpdater.DEFAULT_REPO_OWNER
        val repo = inputData.getString(KEY_REPO) ?: AppUpdater.DEFAULT_REPO_NAME
        val appName = inputData.getString(KEY_APP_NAME) ?: "App"

        val client = GitHubReleaseClient("$repo/$currentVersion")
        val latest = try {
            client.fetchLatestRelease(owner, repo, apkPrefix)
        } catch (_: Exception) {
            return Result.retry()
        }

        prefs.setLastCheckedAtMs(System.currentTimeMillis())

        val release = when (latest) {
            LatestReleaseResult.NoPublishedRelease -> {
                prefs.savePendingUpdate(null)
                return Result.success()
            }
            is LatestReleaseResult.Found -> latest.release
        }

        if (!SemVer.isNewer(release.versionName, currentVersion)) {
            prefs.savePendingUpdate(null)
            ApkInstaller.clearCache(applicationContext)
            return Result.success()
        }

        val isMajor = SemVer.isMajorUpgrade(release.versionName, currentVersion)
        if (isMajor) {
            // Major upgrades always require manual user trigger; never auto-download.
            prefs.savePendingUpdate(
                PendingUpdate(
                    release = release,
                    isMajorUpgrade = true,
                    downloadedFilePath = null,
                    verifiedSha256 = false,
                ),
            )
            postNotification(
                appName = appName,
                title = "$appName ${release.tagName} available (major upgrade)",
                text = "Major upgrades require manual confirmation. Tap to review.",
                releaseUrl = release.htmlUrl,
            )
            return Result.success()
        }

        // Non-major upgrade: auto-download & verify if not already downloaded.
        val existing = prefs.loadPendingUpdate()
        val existingFile = existing?.downloadedFilePath?.let(::File)
        val apkFile = if (existing != null &&
            existing.release.tagName == release.tagName &&
            existingFile != null &&
            existingFile.isFile
        ) {
            existingFile
        } else {
            try {
                ApkInstaller.clearCache(applicationContext)
                val dest = File(ApkInstaller.updatesDir(applicationContext), release.assetName)
                val verified = client.downloadApk(
                    url = release.assetUrl,
                    destination = dest,
                    expectedSha256 = release.expectedSha256,
                    fallbackTotalBytes = release.assetSizeBytes,
                ) { _, _ -> }

                prefs.savePendingUpdate(
                    PendingUpdate(
                        release = release,
                        isMajorUpgrade = false,
                        downloadedFilePath = dest.absolutePath,
                        verifiedSha256 = verified,
                    ),
                )
                dest
            } catch (_: Exception) {
                // Leave the update recorded as available so the user can still open the release page.
                prefs.savePendingUpdate(
                    PendingUpdate(
                        release = release,
                        isMajorUpgrade = false,
                        downloadedFilePath = null,
                        verifiedSha256 = false,
                    ),
                )
                return Result.retry()
            }
        }

        // On Android 12+ with install permission granted, run a pre-update backup first and then
        // commit an unattended self-update session. If backup fails, abort the auto-update!
        // Don't retry one that Android refused: every try makes a backup, which pushes out older ones.
        val refusedBefore = existing?.release?.tagName == release.tagName && existing.autoInstallFailed
        if (!refusedBefore &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ApkInstaller.canRequestPackageInstalls(applicationContext)
        ) {
            val backupHost = applicationContext as? BackupHost
            if (backupHost != null) {
                val backupResult = backupHost.backupManager.runBackupNow(reason = "preupdate")
                if (backupResult.isFailure) {
                    val reason = backupResult.exceptionOrNull()?.message ?: "Backup folder not accessible."
                    postNotification(
                        appName = appName,
                        title = "$appName ${release.tagName} paused",
                        text = "Auto-update aborted because pre-update backup failed: $reason",
                        releaseUrl = release.htmlUrl,
                    )
                    return Result.success()
                }
            }
            backupHost?.beforeSelfUpdate()
            val committed = ApkInstaller.commitInstallSession(
                context = applicationContext,
                apkFile = apkFile,
                requireUserAction = false,
                interactive = false,
                appName = appName,
                releaseTag = release.tagName,
                releaseUrl = release.htmlUrl,
            )
            if (committed is InstallLaunchResult.Committed) {
                return Result.success()
            }
        }

        val detail = if (ApkInstaller.canRequestPackageInstalls(applicationContext)) {
            "Downloaded and ready to install."
        } else {
            "Tap to open the release page or enable in-app installs."
        }
        postNotification(
            appName = appName,
            title = "$appName ${release.tagName} ready",
            text = detail,
            releaseUrl = release.htmlUrl,
        )
        return Result.success()
    }

    private fun postNotification(appName: String, title: String, text: String, releaseUrl: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "App updates",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Notifications when a new published release of $appName is available."
        }
        manager.createNotificationChannel(channel)

        // Open the app if we have a launcher intent; otherwise fall back to the release page.
        val tapIntent = applicationContext.packageManager
            .getLaunchIntentForPackage(applicationContext.packageName)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl.ifBlank { ApkInstaller.LATEST_RELEASE_URL }))
        tapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val iconRes = applicationContext.applicationInfo.icon
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(iconRes)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        private const val WORK_NAME = "github_release_auto_update"
        internal const val CHANNEL_ID = "app_updates"
        private const val NOTIFICATION_ID = 41001

        private const val KEY_APK_PREFIX = "apk_prefix"
        private const val KEY_OWNER = "owner"
        private const val KEY_REPO = "repo"
        private const val KEY_APP_NAME = "app_name"

        fun schedule(
            context: Context,
            frequency: UpdateFrequency,
            wifiOnly: Boolean,
            apkAssetPrefix: String,
            owner: String,
            repo: String,
            appName: String,
        ) {
            val data = Data.Builder()
                .putString(KEY_APK_PREFIX, apkAssetPrefix)
                .putString(KEY_OWNER, owner)
                .putString(KEY_REPO, repo)
                .putString(KEY_APP_NAME, appName)
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
                frequency.intervalDays,
                TimeUnit.DAYS,
            )
                .setInputData(data)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
        }
    }
}
