package io.github.mclarkelauer.ghreleasesync.data.source

import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType

/**
 * One forge (GitHub, later GitLab, Codeberg, ...). Everything above the data layer talks to
 * this interface, so adding a source means adding one implementation and registering it.
 */
interface ReleaseSource {
    val type: SourceType
    suspend fun searchRepos(query: String, page: Int = 1): List<RepoSummary>
    /** One repository by owner and name, or null if it does not exist (or is not visible). */
    suspend fun getRepo(owner: String, name: String): RepoSummary?
    suspend fun listReleases(owner: String, name: String, page: Int = 1): List<Release>
    suspend fun latestRelease(owner: String, name: String, includePrereleases: Boolean): Release?
}
