package io.github.mclarkelauer.ghreleasesync.sync

import retrofit2.HttpException
import java.io.IOException

/** What one background check should do for one repo, given what it found. */
data class CheckDecision(
    /** Tag to store as the repo's lastSeenTag. */
    val tagToRecord: String?,
    /** Post a "new release" notification. */
    val notify: Boolean,
    /** Enqueue a download of the release's matching assets. */
    val download: Boolean,
)

/**
 * Decides what to do after fetching a repo's latest release.
 *
 * - No release found: keep the stored tag, do nothing else.
 * - Same tag as last time: nothing to do.
 * - First check (no stored tag): record the tag silently; download it when auto-download is on.
 * - New tag: record it, notify, and download when auto-download is on.
 *
 * Downloads only happen when the release has at least one asset matching the repo's filter.
 */
fun decideCheck(
    lastSeenTag: String?,
    latestTag: String?,
    autoDownload: Boolean,
    hasMatchingAssets: Boolean,
): CheckDecision {
    if (latestTag == null || latestTag == lastSeenTag) {
        return CheckDecision(tagToRecord = lastSeenTag, notify = false, download = false)
    }
    return CheckDecision(
        tagToRecord = latestTag,
        notify = lastSeenTag != null,
        download = autoDownload && hasMatchingAssets,
    )
}

/** How checking one repo ended. */
enum class RepoCheckOutcome {
    /** The check ran (whether or not there was a new release). */
    CHECKED,
    /** No connection or the request broke off. Worth retrying soon. */
    NETWORK_ERROR,
    /** GitHub refused with 403 or 429. Stop checking until the next run. */
    RATE_LIMITED,
    /** Anything else (repo gone, unexpected reply). Retrying soon would not help. */
    FAILED,
}

/** Classifies an error thrown while checking one repo. */
fun outcomeOf(error: Throwable): RepoCheckOutcome = when (error) {
    is HttpException -> if (error.code() == 403 || error.code() == 429) {
        RepoCheckOutcome.RATE_LIMITED
    } else {
        RepoCheckOutcome.FAILED
    }
    is IOException -> RepoCheckOutcome.NETWORK_ERROR
    else -> RepoCheckOutcome.FAILED
}

/** Overall result of one background run. */
enum class RunResult { SUCCESS, RETRY }

/**
 * Retry only when every repo that was tried failed with a network error: then the device was most
 * likely offline and a retry with backoff is cheap. Any other mix means the run did what it could.
 */
fun aggregate(outcomes: List<RepoCheckOutcome>): RunResult =
    if (outcomes.isNotEmpty() && outcomes.all { it == RepoCheckOutcome.NETWORK_ERROR }) {
        RunResult.RETRY
    } else {
        RunResult.SUCCESS
    }

/** A new release to tell the user about. */
data class ReleaseUpdate(
    val repoId: Long,
    val fullName: String,
    val tag: String,
    val releaseName: String?,
    val downloading: Boolean,
)

internal fun updateTitle(update: ReleaseUpdate): String = "${update.fullName}: ${update.tag} released"

internal fun updateText(update: ReleaseUpdate): String {
    val name = update.releaseName?.trim()?.takeIf { it.isNotEmpty() && it != update.tag }
    return when {
        update.downloading && name != null -> "$name. Downloading matching files."
        update.downloading -> "Downloading matching files."
        name != null -> name
        else -> "Tap to see the release."
    }
}

internal fun summaryTitle(count: Int): String = if (count == 1) "1 new release" else "$count new releases"
