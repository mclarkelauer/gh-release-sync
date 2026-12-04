package io.github.mclarkelauer.ghreleasesync.data.repository

import io.github.mclarkelauer.ghreleasesync.data.local.TrackedRepoDao
import io.github.mclarkelauer.ghreleasesync.data.local.toDomain
import io.github.mclarkelauer.ghreleasesync.data.local.toEntity
import io.github.mclarkelauer.ghreleasesync.data.source.ReleaseSource
import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Single entry point the UI and workers use for repos and releases. */
@Singleton
class RepoRepository @Inject constructor(
    private val dao: TrackedRepoDao,
    private val sources: Map<SourceType, @JvmSuppressWildcards ReleaseSource>,
) {
    private fun source(type: SourceType) = sources.getValue(type)

    val trackedRepos: Flow<List<TrackedRepo>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun allTracked(): List<TrackedRepo> = dao.getAll().map { it.toDomain() }

    suspend fun getTracked(id: Long): TrackedRepo? = dao.getById(id)?.toDomain()

    suspend fun search(type: SourceType, query: String, page: Int = 1): List<RepoSummary> =
        source(type).searchRepos(query, page)

    /** Looks up one repository by owner and name; null if it does not exist. */
    suspend fun getRepo(type: SourceType, owner: String, name: String): RepoSummary? =
        source(type).getRepo(owner, name)

    suspend fun track(summary: RepoSummary): Long =
        dao.insert(TrackedRepo(source = summary.source, owner = summary.owner, name = summary.name).toEntity())

    suspend fun update(repo: TrackedRepo) = dao.update(repo.toEntity())

    /** Saves only the per-repo settings of [repo] (filter, pre-releases, auto-download, retention). */
    suspend fun updateSettings(repo: TrackedRepo) =
        dao.updateSettings(repo.id, repo.assetFilter, repo.includePrereleases, repo.autoDownload, repo.retention.name)

    /** Saves only the result of a release check: the latest tag seen and when the check ran. */
    suspend fun updateCheckResult(id: Long, lastSeenTag: String?, checkedAt: Instant) =
        dao.updateCheckResult(id, lastSeenTag, checkedAt.toEpochMilli())

    suspend fun untrack(repo: TrackedRepo) = dao.delete(repo.toEntity())

    suspend fun releases(repo: TrackedRepo, page: Int = 1): List<Release> =
        source(repo.source).listReleases(repo.owner, repo.name, page)

    /** Finds release [tag] in the first [maxPages] pages of the repo's releases, or null. */
    suspend fun findRelease(repo: TrackedRepo, tag: String, maxPages: Int = 5): Release? {
        for (page in 1..maxPages) {
            val list = releases(repo, page)
            list.firstOrNull { it.tag == tag }?.let { return it }
            if (list.isEmpty()) break
        }
        return null
    }

    suspend fun latestRelease(repo: TrackedRepo): Release? =
        source(repo.source).latestRelease(repo.owner, repo.name, repo.includePrereleases)
}
