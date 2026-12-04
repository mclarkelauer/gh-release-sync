package io.github.mclarkelauer.ghreleasesync.domain.model

import java.time.Instant

/** Where a tracked project lives. GitHub first; more sources plug in behind [ReleaseSource]. */
enum class SourceType { GITHUB }

enum class VersionRetention {
    /** Keep every downloaded release in its own folder. */
    KEEP_ALL,
    /** Delete the previous release's files once the new one finishes downloading. */
    REPLACE_WITH_LATEST,
}

data class RepoSummary(
    val source: SourceType,
    val owner: String,
    val name: String,
    val description: String?,
    val stars: Int,
)

data class TrackedRepo(
    val id: Long = 0,
    val source: SourceType,
    val owner: String,
    val name: String,
    /** Regex matched against asset file names. Every matching asset is downloaded. */
    val assetFilter: String = ".*",
    val includePrereleases: Boolean = false,
    val autoDownload: Boolean = false,
    val retention: VersionRetention = VersionRetention.KEEP_ALL,
    val lastSeenTag: String? = null,
    val lastCheckedAt: Instant? = null,
) {
    val fullName: String get() = "$owner/$name"
}

data class Release(
    val tag: String,
    val name: String?,
    val publishedAt: Instant?,
    val isPrerelease: Boolean,
    val notes: String?,
    val assets: List<Asset>,
)

data class Asset(
    val name: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val contentType: String?,
)

fun Release.matchingAssets(filter: String): List<Asset> {
    val regex = runCatching { Regex(filter) }.getOrElse { Regex(".*") }
    return assets.filter { regex.containsMatchIn(it.name) }
}
