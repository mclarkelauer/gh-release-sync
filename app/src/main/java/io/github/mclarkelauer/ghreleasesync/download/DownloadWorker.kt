package io.github.mclarkelauer.ghreleasesync.download

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import io.github.mclarkelauer.ghreleasesync.R
import io.github.mclarkelauer.ghreleasesync.data.repository.RepoRepository
import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import io.github.mclarkelauer.ghreleasesync.domain.model.VersionRetention
import io.github.mclarkelauer.ghreleasesync.domain.model.matchingAssets
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.io.IOException

/**
 * Downloads some assets of one release. Started only through [DownloadScheduler].
 * Runs as a foreground (dataSync) worker when the download is large.
 */
@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val repository: RepoRepository,
    private val downloader: AssetDownloader,
    private val scheduler: DownloadScheduler,
) : CoroutineWorker(appContext, params) {

    private var foreground = false
    private var lastNotificationAt = 0L

    override suspend fun doWork(): Result {
        val repoId = inputData.getLong(KEY_REPO_ID, -1L)
        val tag = inputData.getString(KEY_TAG) ?: return fail("The download request is missing its release.")

        return try {
            val repo = repository.getTracked(repoId) ?: return fail("This repository is no longer tracked.")
            val assets = resolveAssets(repo, tag)
            if (assets.isEmpty()) return fail("No matching files in release $tag.")

            val total = assets.sumOf { it.sizeBytes.coerceAtLeast(0) }
            if (total >= FOREGROUND_THRESHOLD_BYTES) {
                ensureChannel(applicationContext)
                goForeground(repo, tag, DownloadProgress(0, total, assets.first().name, 0, assets.size))
            }

            downloader.download(repo, tag, assets) { progress ->
                setProgress(progressData(progress))
                if (foreground) updateNotification(repo, tag, progress)
            }
            applyRetention(repo, tag)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: DownloadException) {
            fail(e.message ?: DEFAULT_FAILURE_MESSAGE)
        } catch (e: HttpException) {
            // Looking the release up through the API failed.
            if (e.code() >= 500 && runAttemptCount < MAX_RETRIES) {
                Result.retry()
            } else {
                fail("Could not load release $tag (HTTP ${e.code()}).")
            }
        } catch (e: IOException) {
            if (runAttemptCount < MAX_RETRIES) {
                Result.retry()
            } else {
                fail(e.message?.takeIf { it.isNotBlank() } ?: "Network error while downloading.")
            }
        } catch (e: SecurityException) {
            fail(ACCESS_LOST_MESSAGE)
        } catch (e: IllegalArgumentException) {
            // Bad URL or a provider rejecting a document operation.
            fail(e.message ?: DEFAULT_FAILURE_MESSAGE)
        }
    }

    /** Assets from the job input, or looked up by tag when only names (or nothing) were passed. */
    private suspend fun resolveAssets(repo: TrackedRepo, tag: String): List<Asset> {
        val names = inputData.getStringArray(KEY_ASSET_NAMES)?.toList()
        val urls = inputData.getStringArray(KEY_ASSET_URLS)
        val sizes = inputData.getLongArray(KEY_ASSET_SIZES)
        if (names != null && urls != null && sizes != null && names.size == urls.size && names.size == sizes.size) {
            return names.indices.map { Asset(names[it], sizes[it], urls[it], null) }
        }
        val release = repository.findRelease(repo, tag)
            ?: throw DownloadException("Release $tag was not found on ${repo.fullName}.")
        if (names.isNullOrEmpty()) return release.matchingAssets(repo.assetFilter)
        val wanted = names.toSet()
        return release.assets.filter { it.name in wanted }
    }

    /**
     * REPLACE_WITH_LATEST cleanup after a successful job. Runs only when this job's tag is the repo's
     * latest release (respecting the pre-release setting) and every matching asset of it is on disk.
     * Folders of this repo's queued or running jobs are kept. Any failure here skips the cleanup;
     * the download itself already succeeded.
     */
    private suspend fun applyRetention(repo: TrackedRepo, tag: String) {
        if (repo.retention != VersionRetention.REPLACE_WITH_LATEST) return
        try {
            val latest = repository.latestRelease(repo) ?: return
            val matching = latest.matchingAssets(repo.assetFilter)
            val onDisk = downloader.downloadedFiles(repo).downloadedNames(latest.tag, matching)
            val apply = shouldApplyRetention(
                retention = repo.retention,
                jobTag = tag,
                latestTag = latest.tag,
                matchingNames = matching.mapTo(HashSet()) { it.name },
                onDiskNames = onDisk,
            )
            if (!apply) return
            downloader.removeOtherTagFolders(repo, keepTag = tag) { scheduler.activeTags(repo.id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Skipped cleanup of old releases for ${repo.fullName}", e)
        }
    }

    private fun fail(message: String): Result = Result.failure(workDataOf(KEY_ERROR to message))

    private suspend fun goForeground(repo: TrackedRepo, tag: String, progress: DownloadProgress) {
        try {
            setForeground(foregroundInfo(repo, tag, progress))
            foreground = true
        } catch (e: IllegalStateException) {
            // Not allowed to start a foreground service right now (app in background on Android 12+).
            // The download still runs as normal background work.
            foreground = false
        }
    }

    private suspend fun updateNotification(repo: TrackedRepo, tag: String, progress: DownloadProgress) {
        val now = System.currentTimeMillis()
        if (now - lastNotificationAt < NOTIFICATION_INTERVAL_MS) return
        lastNotificationAt = now
        goForeground(repo, tag, progress)
    }

    private fun foregroundInfo(repo: TrackedRepo, tag: String, progress: DownloadProgress): ForegroundInfo {
        val notification = buildNotification(repo, tag, progress)
        val notificationId = NOTIFICATION_ID_BASE + (id.hashCode() and 0xFFFF)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun buildNotification(repo: TrackedRepo, tag: String, progress: DownloadProgress): Notification {
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val percent = progress.fraction?.let { (it * 100).toInt() }
        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading ${repo.fullName} $tag")
            .setContentText(progress.currentFile ?: "${progress.filesDone} of ${progress.filesTotal} files")
            .setProgress(100, percent ?: 0, percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancel)
            .build()
    }

    companion object {
        const val KEY_REPO_ID = "repo_id"
        const val KEY_TAG = "tag"
        const val KEY_ASSET_NAMES = "asset_names"
        const val KEY_ASSET_URLS = "asset_urls"
        const val KEY_ASSET_SIZES = "asset_sizes"
        const val KEY_ERROR = "error"

        private const val KEY_BYTES_DONE = "bytes_done"
        private const val KEY_BYTES_TOTAL = "bytes_total"
        private const val KEY_CURRENT_FILE = "current_file"
        private const val KEY_FILES_DONE = "files_done"
        private const val KEY_FILES_TOTAL = "files_total"

        const val CHANNEL_ID = "downloads"
        private const val TAG = "DownloadWorker"
        private const val NOTIFICATION_ID_BASE = 0x10000
        private const val NOTIFICATION_INTERVAL_MS = 1_000L
        private const val MAX_RETRIES = 3
        /** Downloads at least this big run as a foreground service. */
        private const val FOREGROUND_THRESHOLD_BYTES = 5L * 1024 * 1024

        /** Creates the downloads notification channel. Safe to call repeatedly. */
        fun ensureChannel(context: Context) {
            val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.channel_downloads))
                .build()
            NotificationManagerCompat.from(context).createNotificationChannel(channel)
        }

        internal fun progressData(p: DownloadProgress): Data = Data.Builder()
            .putLong(KEY_BYTES_DONE, p.bytesDone)
            .putLong(KEY_BYTES_TOTAL, p.bytesTotal)
            .putString(KEY_CURRENT_FILE, p.currentFile)
            .putInt(KEY_FILES_DONE, p.filesDone)
            .putInt(KEY_FILES_TOTAL, p.filesTotal)
            .build()

        /** Progress from a running job's progress data, or null before the first report. */
        internal fun readProgress(data: Data): DownloadProgress? {
            if (!data.keyValueMap.containsKey(KEY_BYTES_TOTAL)) return null
            return DownloadProgress(
                bytesDone = data.getLong(KEY_BYTES_DONE, 0),
                bytesTotal = data.getLong(KEY_BYTES_TOTAL, 0),
                currentFile = data.getString(KEY_CURRENT_FILE),
                filesDone = data.getInt(KEY_FILES_DONE, 0),
                filesTotal = data.getInt(KEY_FILES_TOTAL, 0),
            )
        }
    }
}
