package io.github.mclarkelauer.ghreleasesync.sync

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import io.github.mclarkelauer.ghreleasesync.data.repository.RepoRepository
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import io.github.mclarkelauer.ghreleasesync.domain.model.matchingAssets
import io.github.mclarkelauer.ghreleasesync.download.DownloadScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * Checks every tracked repo for a new release. Started only through [SyncScheduler], either on the
 * periodic schedule or by "Check now". One repo failing does not stop the others, except that a
 * rate-limit reply (403/429) ends the run: the remaining repos are checked next time, oldest first.
 */
@HiltWorker
class ReleaseCheckWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val repository: RepoRepository,
    private val downloads: DownloadScheduler,
    private val notifier: ReleaseNotifier,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        // The periodic and the one-time check may start together; run them one after the other so
        // the second sees the tags the first recorded and nothing is notified or downloaded twice.
        val result = runLock.withLock { checkAll() }
        // A manual check runs without a network constraint; do not leave it retrying in the background.
        return if (result == RunResult.RETRY && !manual) Result.retry() else Result.success()
    }

    private suspend fun checkAll(): RunResult {
        // Repos checked longest ago go first, so a rate limit never starves the same repos.
        val repos = repository.allTracked().sortedBy { it.lastCheckedAt ?: Instant.EPOCH }
        val outcomes = mutableListOf<RepoCheckOutcome>()
        val updates = mutableListOf<ReleaseUpdate>()
        for (repo in repos) {
            val outcome = try {
                checkRepo(repo)?.let(updates::add)
                RepoCheckOutcome.CHECKED
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Release check failed for ${repo.fullName}", e)
                outcomeOf(e)
            }
            outcomes += outcome
            if (outcome == RepoCheckOutcome.RATE_LIMITED) break
        }
        notifier.notifyUpdates(updates)
        return aggregate(outcomes)
    }

    /** Checks one repo and records the result. Returns the update to notify about, if any. */
    private suspend fun checkRepo(repo: TrackedRepo): ReleaseUpdate? {
        // Taken before the fetch: a release published while it runs is newer than this and is
        // still treated as new on the next check.
        val checkedAt = Instant.now()
        val latest = repository.latestRelease(repo)
        val decision = decideCheck(
            lastSeenTag = repo.lastSeenTag,
            latestTag = latest?.tag,
            latestPublishedAt = latest?.publishedAt,
            previousCheckAt = repo.lastCheckedAt,
            autoDownload = repo.autoDownload,
            hasMatchingAssets = latest?.matchingAssets(repo.assetFilter)?.isNotEmpty() == true,
        )
        // Enqueue before saving the tag: if the process dies in between, the next run sees the
        // old tag and enqueues again (the scheduler appends to or replaces the existing job).
        if (latest != null && decision.download) downloads.enqueue(repo, latest)
        repository.updateCheckResult(repo.id, decision.tagToRecord, checkedAt)
        if (latest == null || !decision.notify) return null
        return ReleaseUpdate(
            repoId = repo.id,
            fullName = repo.fullName,
            tag = latest.tag,
            releaseName = latest.name,
            downloading = decision.download,
        )
    }

    companion object {
        const val KEY_MANUAL = "manual"
        private const val TAG = "ReleaseCheckWorker"
        private val runLock = Mutex()
    }
}
