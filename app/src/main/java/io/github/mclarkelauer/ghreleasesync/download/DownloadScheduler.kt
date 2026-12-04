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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Starts and observes release downloads. Each (repo, tag) is one unique WorkManager chain, so
 * downloads keep running after the user leaves the screen. Enqueueing a release that already has a
 * queued or running job appends the new job after it (ExistingWorkPolicy.APPEND_OR_REPLACE): nothing
 * is dropped, and the second job skips files the first one finished. A failed or cancelled chain is replaced.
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
        val estimated = estimatedInputBytes(listOf(release.tag) + names + urls, longCount = assets.size + 1)
        val full = if (estimated <= MAX_INPUT_BYTES) {
            try {
                Data.Builder()
                    .putLong(DownloadWorker.KEY_REPO_ID, repo.id)
                    .putString(DownloadWorker.KEY_TAG, release.tag)
                    .putStringArray(DownloadWorker.KEY_ASSET_NAMES, names.toTypedArray())
                    .putStringArray(DownloadWorker.KEY_ASSET_URLS, urls.toTypedArray())
                    .putLongArray(DownloadWorker.KEY_ASSET_SIZES, assets.map { it.sizeBytes }.toLongArray())
                    .build()
            } catch (e: IllegalStateException) {
                null // Over WorkManager's 10 KB limit after all.
            }
        } else {
            null
        }
        submit(repo.id, release.tag, names, full ?: nameOnlyInput(repo.id, release.tag, names))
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

    /**
     * Release tags of this repo's jobs that are queued, blocked or running. Retention never deletes
     * their folders. Includes the calling job's own tag when called from a worker.
     */
    suspend fun activeTags(repoId: Long): Set<String> =
        workManager.getWorkInfosByTagFlow(repoWorkTag(repoId)).first()
            .filter { !it.state.isFinished }
            .mapNotNullTo(HashSet()) { parseJobTags(it.tags)?.first }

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
        fun base() = Data.Builder()
            .putLong(DownloadWorker.KEY_REPO_ID, repoId)
            .putString(DownloadWorker.KEY_TAG, tag)
        if (namesFit(tag, assetNames)) {
            try {
                return base().putStringArray(DownloadWorker.KEY_ASSET_NAMES, assetNames.toTypedArray()).build()
            } catch (e: IllegalStateException) {
                // Over the limit after all; fall through.
            }
        }
        // Too many names to carry: the worker downloads "every matching asset" instead.
        return base().build()
    }

    private fun namesFit(tag: String, assetNames: List<String>): Boolean =
        estimatedInputBytes(listOf(tag) + assetNames, longCount = 1) <= MAX_INPUT_BYTES

    private fun submit(repoId: Long, tag: String, assetNames: List<String>, input: Data) {
        // Tags must describe what the worker will really do: no names means "every matching asset".
        val tagNames = if (input.getStringArray(DownloadWorker.KEY_ASSET_NAMES) != null) assetNames else emptyList()
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(input)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .apply { jobTags(repoId, tag, tagNames).forEach { addTag(it) } }
            .build()
        workManager.enqueueUniqueWork(uniqueWorkName(repoId, tag), ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    private fun WorkInfo.toDownloadState(): DownloadState? {
        val running = if (state == WorkInfo.State.RUNNING) DownloadWorker.readProgress(this.progress) else null
        return downloadStateOf(state, running, outputData.getString(DownloadWorker.KEY_ERROR))
    }

    private companion object {
        const val BACKOFF_SECONDS = 30L
    }
}

/** WorkManager input is capped at 10 KB (10,240 serialized bytes); stay well below it. */
internal const val MAX_INPUT_BYTES = 8_000

/**
 * Upper estimate of the serialized size of job input holding [strings] and [longCount] longs.
 * Strings count their encoded bytes ([encodedLength]) plus per-entry overhead.
 */
internal fun estimatedInputBytes(strings: List<String>, longCount: Int): Int =
    strings.sumOf { encodedLength(it) + STRING_OVERHEAD_BYTES } + longCount * LONG_BYTES + KEYS_OVERHEAD_BYTES

/**
 * Bytes [s] takes in Java's modified UTF-8 (what DataOutputStream.writeUTF writes): 1 byte for
 * U+0001..U+007F, 2 for U+0000 and up to U+07FF, 3 otherwise (each half of a surrogate pair counts 3).
 * Never less than the standard UTF-8 size, so it is a safe bound either way.
 */
internal fun encodedLength(s: String): Int {
    var bytes = 0
    for (c in s) {
        bytes += when {
            c.code in 0x0001..0x007F -> 1
            c.code <= 0x07FF -> 2
            else -> 3
        }
    }
    return bytes
}

private const val STRING_OVERHEAD_BYTES = 8
private const val LONG_BYTES = 8
private const val KEYS_OVERHEAD_BYTES = 256
