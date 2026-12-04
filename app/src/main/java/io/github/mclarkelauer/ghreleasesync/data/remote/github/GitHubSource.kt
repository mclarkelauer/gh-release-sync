package io.github.mclarkelauer.ghreleasesync.data.remote.github

import io.github.mclarkelauer.ghreleasesync.data.source.ReleaseSource
import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GitHubSource @Inject constructor(
    private val api: GitHubApi,
) : ReleaseSource {

    override val type = SourceType.GITHUB

    override suspend fun searchRepos(query: String, page: Int): List<RepoSummary> =
        api.searchRepos(query, page).items.map {
            RepoSummary(SourceType.GITHUB, it.owner.login, it.name, it.description, it.stars)
        }

    override suspend fun listReleases(owner: String, name: String, page: Int): List<Release> =
        api.listReleases(owner, name, page).filterNot { it.draft }.map { it.toDomain() }

    override suspend fun latestRelease(owner: String, name: String, includePrereleases: Boolean): Release? =
        if (includePrereleases) {
            // /releases/latest skips pre-releases, so take the newest from the list instead.
            listReleases(owner, name).firstOrNull()
        } else {
            runCatching { api.latestRelease(owner, name).toDomain() }.getOrNull()
        }
}

private fun ReleaseDto.toDomain() = Release(
    tag = tagName,
    name = name,
    publishedAt = publishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
    isPrerelease = prerelease,
    notes = body,
    assets = assets.map { Asset(it.name, it.size, it.downloadUrl, it.contentType) },
)
