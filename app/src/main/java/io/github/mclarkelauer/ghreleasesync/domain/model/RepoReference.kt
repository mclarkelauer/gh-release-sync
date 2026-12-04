package io.github.mclarkelauer.ghreleasesync.domain.model

import java.util.Locale

/** A repository the user named directly, by URL or by "owner/name". */
data class RepoRef(
    val source: SourceType,
    val owner: String,
    val name: String,
    /** True for bare "owner/name" (or "owner\name") text, which also works as a search query; false for a URL. */
    val isPlainName: Boolean,
) {
    val fullName: String get() = "$owner/$name"
}

/**
 * Parses what a user types or shares into a [RepoRef]. Accepts "owner/name", "owner\name",
 * web URLs (with or without a scheme, "www.", ".git", query, fragment or deeper paths such as
 * /releases/tag/v1) and SSH remotes ("git@github.com:owner/name.git").
 *
 * Hosts map to a [SourceType] through [forges], so another forge only needs an entry there.
 * Bare "owner/name" text has no host and means GitHub.
 */
object RepoReference {

    private class Forge(
        val source: SourceType,
        val hosts: Set<String>,
        val isValidOwner: (String) -> Boolean,
        val isValidName: (String) -> Boolean,
    )

    // GitHub owners: alphanumerics and single hyphens, not at either end, at most 39 characters.
    // A few legacy accounts predate these rules (double or trailing hyphens); they don't parse, so
    // they fall back to keyword search instead of a direct match.
    private val GITHUB_OWNER = Regex("^[A-Za-z0-9](?:-?[A-Za-z0-9])*$")
    private val GITHUB_NAME = Regex("^[A-Za-z0-9._-]+$")

    // First path segments of github.com that are site pages, never users or organizations.
    private val GITHUB_RESERVED = setOf(
        "apps", "codespaces", "collections", "enterprise", "explore", "features", "issues", "login",
        "logout", "marketplace", "new", "notifications", "organizations", "orgs", "pricing", "pulls",
        "search", "settings", "sponsors", "topics", "trending",
    )

    private val github = Forge(
        source = SourceType.GITHUB,
        hosts = setOf("github.com"),
        isValidOwner = { owner ->
            owner.length <= 39 && GITHUB_OWNER.matches(owner) && owner.lowercase(Locale.ROOT) !in GITHUB_RESERVED
        },
        isValidName = { name -> name.length <= 100 && name != "." && name != ".." && GITHUB_NAME.matches(name) },
    )

    private val forges = listOf(github)

    /** Forge for bare "owner/name" text. */
    private val defaultForge = github

    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://")
    private val URL_SCHEMES = setOf("http", "https", "ssh", "git", "git+ssh")

    // scp-style SSH remote: user@host:path
    private val SCP_LIKE = Regex("^[A-Za-z0-9._-]+@([^/:]+):(.*)$")

    fun parse(input: String): RepoRef? {
        val text = input.trim().replace('\\', '/')
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null

        SCP_LIKE.matchEntire(text)?.let { match ->
            val forge = forgeFor(match.groupValues[1]) ?: return null
            return fromPath(forge, match.groupValues[2], isPlainName = false)
        }

        SCHEME.find(text)?.let { match ->
            if (match.groupValues[1].lowercase(Locale.ROOT) !in URL_SCHEMES) return null
            return fromUrlWithoutScheme(text.substring(match.range.last + 1))
        }

        val first = text.substringBefore('/')
        // Owners never contain '.', '@' or ':', so a first segment with one is a host ("github.com/...").
        if (first.any { it == '.' || it == '@' || it == ':' }) return fromUrlWithoutScheme(text)

        val parts = text.removeSuffix("/").split('/')
        if (parts.size != 2) return null
        return build(defaultForge, parts[0], parts[1], isPlainName = true)
    }

    private fun fromUrlWithoutScheme(rest: String): RepoRef? {
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':')
        val forge = forgeFor(host) ?: return null
        return fromPath(forge, rest.substring(authority.length), isPlainName = false)
    }

    private fun forgeFor(host: String): Forge? {
        val normalized = host.lowercase(Locale.ROOT).removePrefix("www.")
        return forges.firstOrNull { normalized in it.hosts }
    }

    private fun fromPath(forge: Forge, path: String, isPlainName: Boolean): RepoRef? {
        val segments = path.substringBefore('?').substringBefore('#').split('/').filter { it.isNotEmpty() }
        if (segments.size < 2) return null
        return build(forge, segments[0], segments[1], isPlainName)
    }

    private fun build(forge: Forge, owner: String, rawName: String, isPlainName: Boolean): RepoRef? {
        val name = rawName.removeSuffix(".git").ifEmpty { return null }
        if (!forge.isValidOwner(owner) || !forge.isValidName(name)) return null
        return RepoRef(forge.source, owner, name, isPlainName)
    }
}
