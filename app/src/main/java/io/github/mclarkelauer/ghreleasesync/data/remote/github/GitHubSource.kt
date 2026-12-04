package io.github.mclarkelauer.ghreleasesync.data.remote.github

import io.github.mclarkelauer.ghreleasesync.data.source.ReleaseSource
import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import retrofit2.HttpException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GitHubSource @Inject constructor(
    private val api: GitHubApi,
) : ReleaseSource {

    override val type = SourceType.GITHUB

    override suspend fun searchRepos(query: String, page: Int): List<RepoSummary> =
        api.searchRepos(query, page).items.map { it.toSummary() }

    override suspend fun getRepo(owner: String, name: String): RepoSummary? =
        try {
            // Owner and name come from the response, so a renamed repo (GitHub redirects) and
            // differently cased input resolve to the canonical owner/name.
            api.getRepo(owner, name).toSummary()
        } catch (e: HttpException) {
            if (e.code() == 404) null else throw e
        }

    override suspend fun listReleases(owner: String, name: String, page: Int): List<Release> =
        api.listReleases(owner, name, page).filterNot { it.draft }.map { it.toDomain() }

    override suspend fun latestRelease(owner: String, name: String, includePrereleases: Boolean): Release? =
        if (includePrereleases) {
            // /releases/latest skips pre-releases, so take the newest from the list instead.
            listReleases(owner, name).firstOrNull()
        } else {
            try {
                api.latestRelease(owner, name).toDomain()
            } catch (e: HttpException) {
                // 404 means the repo has no published (non-pre-release) release yet. Other errors
                // (rate limit, network) propagate so callers such as the background check can react.
                if (e.code() == 404) null else throw e
            }
        }
}

private fun RepoDto.toSummary() =
    RepoSummary(SourceType.GITHUB, owner.login, name, description, stars)

private fun ReleaseDto.toDomain() = Release(
    tag = tagName,
    name = name,
    publishedAt = publishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
    isPrerelease = prerelease,
    notes = body,
    assets = assets.map { Asset(it.name, it.size, it.downloadUrl, it.contentType) },
)
