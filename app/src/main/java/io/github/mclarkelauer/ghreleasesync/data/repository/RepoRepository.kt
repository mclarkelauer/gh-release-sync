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

    suspend fun track(summary: RepoSummary): Long =
        dao.insert(TrackedRepo(source = summary.source, owner = summary.owner, name = summary.name).toEntity())

    suspend fun update(repo: TrackedRepo) = dao.update(repo.toEntity())

    suspend fun untrack(repo: TrackedRepo) = dao.delete(repo.toEntity())

    suspend fun releases(repo: TrackedRepo, page: Int = 1): List<Release> =
        source(repo.source).listReleases(repo.owner, repo.name, page)

    suspend fun latestRelease(repo: TrackedRepo): Release? =
        source(repo.source).latestRelease(repo.owner, repo.name, repo.includePrereleases)
}
