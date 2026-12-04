package io.github.mclarkelauer.ghreleasesync.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import io.github.mclarkelauer.ghreleasesync.domain.model.matchingAssets
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Starts and observes release downloads. Each (repo, tag) is one unique WorkManager job, so
 * downloads keep running after the user leaves the screen. Enqueueing a release that is already
 * queued or running is a no-op (ExistingWorkPolicy.KEEP).
 */
@Singleton
class DownloadScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    /**
     * Downloads [assets] of [release] (default: every asset matching the repo's filter).
     * Asset URLs travel with the job, so the worker does not need to look the release up again.
     */
    fun enqueue(repo: TrackedRepo, release: Release, assets: List<Asset> = release.matchingAssets(repo.assetFilter)) {
        if (assets.isEmpty()) return
        val names = assets.map { it.name }
        val urls = assets.map { it.downloadUrl }
        val estimated = names.sumOf { it.length } + urls.sumOf { it.length } + 8 * assets.size
        val input = if (estimated <= MAX_INPUT_CHARS) {
            Data.Builder()
                .putLong(DownloadWorker.KEY_REPO_ID, repo.id)
                .putString(DownloadWorker.KEY_TAG, release.tag)
                .putStringArray(DownloadWorker.KEY_ASSET_NAMES, names.toTypedArray())
                .putStringArray(DownloadWorker.KEY_ASSET_URLS, urls.toTypedArray())
                .putLongArray(DownloadWorker.KEY_ASSET_SIZES, assets.map { it.sizeBytes }.toLongArray())
                .build()
        } else {
            nameOnlyInput(repo.id, release.tag, names)
        }
        submit(repo.id, release.tag, names, input)
    }

    /**
     * Downloads the named assets of release [tag]. The worker looks the release up by tag first.
     * An empty [assetNames] list means "every asset matching the repo's filter".
     */
    fun enqueue(repoId: Long, tag: String, assetNames: List<String>) {
        submit(repoId, tag, assetNames, nameOnlyInput(repoId, tag, assetNames))
    }

    /** Cancels the job for release [tag] of repo [repoId]. Partial files are removed by the worker. */
    fun cancel(repoId: Long, tag: String) {
        workManager.cancelUniqueWork(uniqueWorkName(repoId, tag))
    }

    /** State of the job for one release, or null when there is none (or it was cancelled). */
    fun observe(repoId: Long, tag: String): Flow<DownloadState?> =
        workManager.getWorkInfosForUniqueWorkFlow(uniqueWorkName(repoId, tag))
            .map { infos -> pickRelevant(infos) { it.state }?.toDownloadState() }

    /** Every download job of one repo, keyed by release tag. Cancelled jobs are left out. */
    fun observeRepo(repoId: Long): Flow<Map<String, DownloadJob>> =
        workManager.getWorkInfosByTagFlow(repoWorkTag(repoId)).map { infos ->
            infos.mapNotNull { info -> parseJobTags(info.tags)?.let { (tag, assets) -> Triple(tag, assets, info) } }
                .groupBy { it.first }
                .mapNotNull { (tag, entries) ->
                    val (_, assets, info) = pickRelevant(entries) { it.third.state } ?: return@mapNotNull null
                    info.toDownloadState()?.let { tag to DownloadJob(tag, assets, it) }
                }
                .toMap()
        }

    private fun nameOnlyInput(repoId: Long, tag: String, assetNames: List<String>): Data {
        val fits = assetNames.sumOf { it.length } <= MAX_INPUT_CHARS
        return Data.Builder()
            .putLong(DownloadWorker.KEY_REPO_ID, repoId)
            .putString(DownloadWorker.KEY_TAG, tag)
            .apply {
                // Too many names to carry: fall back to "every matching asset".
                if (fits) putStringArray(DownloadWorker.KEY_ASSET_NAMES, assetNames.toTypedArray())
            }
            .build()
    }

    private fun submit(repoId: Long, tag: String, assetNames: List<String>, input: Data) {
        val tagNames = if (assetNames.sumOf { it.length } <= MAX_INPUT_CHARS) assetNames else emptyList()
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(input)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .apply { jobTags(repoId, tag, tagNames).forEach { addTag(it) } }
            .build()
        workManager.enqueueUniqueWork(uniqueWorkName(repoId, tag), ExistingWorkPolicy.KEEP, request)
    }

    private fun WorkInfo.toDownloadState(): DownloadState? {
        val running = if (state == WorkInfo.State.RUNNING) DownloadWorker.readProgress(this.progress) else null
        return downloadStateOf(state, running, outputData.getString(DownloadWorker.KEY_ERROR))
    }

    private companion object {
        /** WorkManager input is capped at 10 KB; stay well below it. */
        const val MAX_INPUT_CHARS = 8_000
        const val BACKOFF_SECONDS = 30L
    }
}
