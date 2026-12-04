package io.github.mclarkelauer.ghreleasesync.sync

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.mclarkelauer.ghreleasesync.MainActivity
import io.github.mclarkelauer.ghreleasesync.R
import javax.inject.Inject
import javax.inject.Singleton

/** Posts "new release" notifications on the "Release updates" channel. */
@Singleton
class ReleaseNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /** True when the app may post notifications (permission granted on Android 13+, not blocked). */
    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /**
     * One notification per repo, grouped, plus a summary when several arrive at once.
     * Does nothing without notification permission.
     */
    @SuppressLint("MissingPermission") // Checked by canPost(); SecurityException is caught as well.
    fun notifyUpdates(updates: List<ReleaseUpdate>) {
        if (updates.isEmpty() || !canPost()) return
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        try {
            updates.forEach { update ->
                val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(updateTitle(update))
                    .setContentText(updateText(update))
                    .setContentIntent(openIntent(update.repoId))
                    .setAutoCancel(true)
                    .setGroup(GROUP_KEY)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .build()
                manager.notify(repoNotificationTag(update.repoId), NOTIFICATION_ID_RELEASE, notification)
            }
            if (updates.size > 1) {
                val inbox = NotificationCompat.InboxStyle()
                updates.forEach { inbox.addLine(updateTitle(it)) }
                val title = summaryTitle(updates.size)
                val summary = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title)
                    .setContentText(updates.joinToString(", ") { it.fullName })
                    .setStyle(inbox.setSummaryText(title))
                    .setContentIntent(openIntent(null))
                    .setAutoCancel(true)
                    .setGroup(GROUP_KEY)
                    .setGroupSummary(true)
                    .build()
                manager.notify(NOTIFICATION_ID_SUMMARY, summary)
            }
        } catch (e: SecurityException) {
            // Permission revoked between the check and the post.
            Log.w(TAG, "Could not post release notifications", e)
        }
    }

    /** Opens the app; with a repo id, MainActivity navigates to that repo's releases. */
    private fun openIntent(repoId: Long?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (repoId != null) intent.putExtra(MainActivity.EXTRA_REPO_ID, repoId)
        // A distinct request code per repo keeps each notification's extra.
        val requestCode = repoId?.toInt() ?: SUMMARY_REQUEST_CODE
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL_ID = "release_updates"
        private const val TAG = "ReleaseNotifier"
        private const val GROUP_KEY = "io.github.mclarkelauer.ghreleasesync.RELEASE_UPDATES"
        // Download progress notifications use ids from 0x10000 up; these stay well below.
        private const val NOTIFICATION_ID_RELEASE = 1
        private const val NOTIFICATION_ID_SUMMARY = 2
        private const val SUMMARY_REQUEST_CODE = -1

        private fun repoNotificationTag(repoId: Long) = "release-update:$repoId"

        /** Creates the "Release updates" channel. Safe to call repeatedly. */
        fun ensureChannel(context: Context) {
            val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.channel_updates))
                .build()
            NotificationManagerCompat.from(context).createNotificationChannel(channel)
        }
    }
}
