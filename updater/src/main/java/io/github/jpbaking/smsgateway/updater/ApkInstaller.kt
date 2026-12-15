package io.github.jpbaking.smsgateway.updater

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

sealed interface InstallLaunchResult {
    /**
     * PackageInstaller session was committed. On Android 12+ when updating self with
     * `REQUEST_INSTALL_PACKAGES` granted, installation proceeds silently; otherwise Android
     * delivers `STATUS_PENDING_USER_ACTION` to [InstallStatusReceiver].
     */
    data object Committed : InstallLaunchResult

    /** The user must first grant "Install unknown apps" permission for this app. */
    data class NeedsPermission(val settingsIntent: Intent) : InstallLaunchResult

    /** A writable backup folder must be selected so a pre-update backup can run before installing. */
    data object NeedsBackupFolder : InstallLaunchResult

    /** Preparing or committing the install session failed. */
    data class Failed(val message: String) : InstallLaunchResult
}

/**
 * Installs a downloaded APK via Android's [PackageInstaller] session API, requesting unattended
 * self-updates (`USER_ACTION_NOT_REQUIRED`) on Android 12+ when `REQUEST_INSTALL_PACKAGES` is
 * granted, and falling back to opening the GitHub release page otherwise.
 */
object ApkInstaller {
    const val UPDATES_SUBDIR = "updates"
    const val LATEST_RELEASE_URL = "https://github.com/jpbaking/sms-gateway-android/releases/latest"

    fun updatesDir(context: Context): File = File(context.cacheDir, UPDATES_SUBDIR)

    fun canRequestPackageInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun unknownSourcesSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Opens [url] (or the repository's latest release page if blank) in the user's browser. */
    fun openReleasePage(context: Context, url: String = LATEST_RELEASE_URL): Boolean {
        val target = url.ifBlank { LATEST_RELEASE_URL }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /**
     * Streams [apkFile] into a [PackageInstaller.Session] and commits it.
     *
     * On Android 12+ (API 31+) with `REQUEST_INSTALL_PACKAGES` granted and
     * `UPDATE_PACKAGES_WITHOUT_USER_ACTION` declared, setting [requireUserAction] to `false`
     * allows unattended self-installation when updating the same package. If user confirmation is
     * still required (Android 9–11, OEM policy, or a debug build installing a release package
     * side-by-side), [InstallStatusReceiver] handles `STATUS_PENDING_USER_ACTION`.
     */
    suspend fun commitInstallSession(
        context: Context,
        apkFile: File,
        requireUserAction: Boolean = false,
        interactive: Boolean = true,
        appName: String = "App",
        releaseTag: String = "",
        releaseUrl: String = LATEST_RELEASE_URL,
    ): InstallLaunchResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!apkFile.isFile) {
            return@withContext InstallLaunchResult.Failed(
                "Downloaded APK is no longer available. Download it again.",
            )
        }
        if (!canRequestPackageInstalls(appContext)) {
            return@withContext InstallLaunchResult.NeedsPermission(
                unknownSourcesSettingsIntent(appContext),
            )
        }

        val installer = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(apkFile.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(
                    if (requireUserAction) {
                        PackageInstaller.SessionParams.USER_ACTION_REQUIRED
                    } else {
                        PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                    },
                )
            }
        }

        var sessionId = -1
        var session: PackageInstaller.Session? = null
        try {
            sessionId = installer.createSession(params)
            session = installer.openSession(sessionId)

            apkFile.inputStream().use { input ->
                session.openWrite("base.apk", 0L, apkFile.length()).use { output ->
                    input.copyTo(output)
                    session.fsync(output)
                }
            }

            // Explicit intent + FLAG_MUTABLE is required so PackageInstaller can attach
            // EXTRA_STATUS / EXTRA_INTENT on Android 12+ (and explicit is required on API 34+).
            val callbackIntent = Intent(appContext, InstallStatusReceiver::class.java).apply {
                putExtra(InstallStatusReceiver.EXTRA_INTERACTIVE, interactive)
                putExtra(InstallStatusReceiver.EXTRA_APP_NAME, appName)
                putExtra(InstallStatusReceiver.EXTRA_RELEASE_TAG, releaseTag)
                putExtra(InstallStatusReceiver.EXTRA_RELEASE_URL, releaseUrl)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(appContext, sessionId, callbackIntent, flags)

            session.commit(pendingIntent.intentSender)
            InstallLaunchResult.Committed
        } catch (e: Exception) {
            if (sessionId >= 0) {
                runCatching { installer.abandonSession(sessionId) }
            }
            InstallLaunchResult.Failed("Could not start install: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { session?.close() }
        }
    }

    /** Deletes any previously downloaded APK or temp files from the updates cache directory. */
    fun clearCache(context: Context) {
        val dir = updatesDir(context)
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { it.delete() }
    }
}
