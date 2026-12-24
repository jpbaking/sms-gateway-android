package io.github.jpbaking.smsgateway.updater

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface InstallOutcome {
    data object Succeeded : InstallOutcome
    data object PendingUserAction : InstallOutcome
    data object Aborted : InstallOutcome
    data class Failed(val message: String) : InstallOutcome
}

/**
 * Receives the commit result of a [PackageInstaller] session.
 *
 * - On Android 12+ silent self-updates, the old process is replaced before `STATUS_SUCCESS`
 *   arrives, and [PackageReplacedReceiver] cleans up after replacement.
 * - When Android still requires confirmation (`STATUS_PENDING_USER_ACTION`, e.g. Android 9–11 or
 *   side-by-side debug installs), launches the confirmation intent immediately if interactive, or
 *   posts a notification if triggered from the background worker.
 */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val interactive = intent.getBooleanExtra(EXTRA_INTERACTIVE, true)
        val appName = intent.getStringExtra(EXTRA_APP_NAME) ?: "App"
        val releaseTag = intent.getStringExtra(EXTRA_RELEASE_TAG).orEmpty()
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java,
                )
                _outcomes.tryEmit(InstallOutcome.PendingUserAction)
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (interactive) {
                        runCatching { context.startActivity(confirmIntent) }
                    } else {
                        postNotification(
                            context,
                            title = "${listOf(appName, releaseTag).filter { it.isNotBlank() }.joinToString(" ")} ready",
                            text = "Tap to confirm installation.",
                            tapIntent = confirmIntent,
                        )
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                _outcomes.tryEmit(InstallOutcome.Succeeded)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _outcomes.tryEmit(InstallOutcome.Aborted)
            }

            else -> {
                val detail = when (status) {
                    PackageInstaller.STATUS_FAILURE_CONFLICT ->
                        "Could not install: package conflicts with an existing app (signing key mismatch)."
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "Could not install: APK is not compatible with this device."
                    PackageInstaller.STATUS_FAILURE_INVALID ->
                        "Could not install: APK appears invalid or corrupted."
                    PackageInstaller.STATUS_FAILURE_STORAGE ->
                        "Could not install: not enough storage space."
                    PackageInstaller.STATUS_FAILURE_BLOCKED ->
                        "Installation was blocked by the system."
                    else -> message?.takeIf { it.isNotBlank() } ?: "Installation failed (status $status)."
                }
                _outcomes.tryEmit(InstallOutcome.Failed(detail))
                if (!interactive) {
                    val prefs = UpdatePreferences(context)
                    prefs.loadPendingUpdate()?.let { prefs.savePendingUpdate(it.copy(autoInstallFailed = true)) }
                    context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                        postNotification(
                            context,
                            title = "$appName was not updated".trim(),
                            text = detail,
                            tapIntent = it,
                        )
                    }
                }
            }
        }
    }

    private fun postNotification(context: Context, title: String, text: String, tapIntent: Intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            UpdateCheckWorker.CHANNEL_ID,
            "App updates",
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        manager.createNotificationChannel(channel)

        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, UpdateCheckWorker.CHANNEL_ID)
            .setSmallIcon(context.applicationInfo.icon)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val EXTRA_INTERACTIVE = "updater_interactive"
        const val EXTRA_APP_NAME = "updater_app_name"
        const val EXTRA_RELEASE_TAG = "updater_release_tag"
        const val EXTRA_RELEASE_URL = "updater_release_url"
        private const val NOTIFICATION_ID = 41002

        private val _outcomes = MutableSharedFlow<InstallOutcome>(extraBufferCapacity = 4)
        val outcomes: SharedFlow<InstallOutcome> = _outcomes.asSharedFlow()
    }
}
