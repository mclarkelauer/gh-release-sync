package io.github.mclarkelauer.ghreleasesync.download

import androidx.work.WorkInfo

/** Progress of one release download job. */
data class DownloadProgress(
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    /** Asset being downloaded right now, if any. */
    val currentFile: String? = null,
    val filesDone: Int = 0,
    val filesTotal: Int = 0,
) {
    /** 0..1, or null when the total size is unknown. */
    val fraction: Float?
        get() = if (bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else null
}

/** What the UI needs to know about a download job. */
sealed interface DownloadState {
    data object Queued : DownloadState
    data class Running(val progress: DownloadProgress) : DownloadState
    data object Succeeded : DownloadState
    data class Failed(val message: String) : DownloadState

    val isActive: Boolean get() = this is Queued || this is Running
}

/** One release's download job for a repo, as seen through WorkManager. */
data class DownloadJob(
    val tag: String,
    /** Asset names the job was asked to download. Empty means "every matching asset". */
    val assetNames: Set<String>,
    val state: DownloadState,
)

internal const val DEFAULT_FAILURE_MESSAGE = "Download failed."

/** Maps a WorkManager state to [DownloadState]. Cancelled work maps to null (no job to show). */
internal fun downloadStateOf(state: WorkInfo.State, progress: DownloadProgress?, error: String?): DownloadState? =
    when (state) {
        WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> DownloadState.Queued
        WorkInfo.State.RUNNING -> DownloadState.Running(progress ?: DownloadProgress())
        WorkInfo.State.SUCCEEDED -> DownloadState.Succeeded
        WorkInfo.State.FAILED -> DownloadState.Failed(error?.takeIf { it.isNotBlank() } ?: DEFAULT_FAILURE_MESSAGE)
        WorkInfo.State.CANCELLED -> null
    }

/** When several jobs exist for one release, the one to show: running, then queued, then the rest. */
internal fun <T> pickRelevant(items: List<T>, stateOf: (T) -> WorkInfo.State): T? =
    items.minByOrNull {
        when (stateOf(it)) {
            WorkInfo.State.RUNNING -> 0
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> 1
            WorkInfo.State.FAILED -> 2
            WorkInfo.State.SUCCEEDED -> 3
            WorkInfo.State.CANCELLED -> 4
        }
    }

// region WorkManager names and tags

internal const val TAG_DOWNLOAD = "download"
private const val TAG_REPO_PREFIX = "download-repo:"
private const val TAG_RELEASE_PREFIX = "download-tag:"
private const val TAG_ASSET_PREFIX = "download-asset:"

internal fun uniqueWorkName(repoId: Long, tag: String): String = "download:$repoId:$tag"

internal fun repoWorkTag(repoId: Long): String = "$TAG_REPO_PREFIX$repoId"

/** Tags put on a job so its release and assets can be read back from a WorkInfo. */
internal fun jobTags(repoId: Long, tag: String, assetNames: Collection<String>): Set<String> =
    buildSet {
        add(TAG_DOWNLOAD)
        add(repoWorkTag(repoId))
        add("$TAG_RELEASE_PREFIX$tag")
        assetNames.forEach { add("$TAG_ASSET_PREFIX$it") }
    }

/** Release tag and asset names from a job's tags, or null when the tags are not ours. */
internal fun parseJobTags(tags: Set<String>): Pair<String, Set<String>>? {
    val tag = tags.firstOrNull { it.startsWith(TAG_RELEASE_PREFIX) }?.removePrefix(TAG_RELEASE_PREFIX) ?: return null
    val assets = tags.filter { it.startsWith(TAG_ASSET_PREFIX) }.mapTo(HashSet()) { it.removePrefix(TAG_ASSET_PREFIX) }
    return tag to assets
}

// endregion
