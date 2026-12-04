package io.github.mclarkelauer.ghreleasesync.ui.search

import io.github.mclarkelauer.ghreleasesync.domain.model.RepoReference
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import retrofit2.HttpException
import java.io.IOException
import java.util.Locale

/** Identity used to tell whether a search result is already tracked. GitHub names are case-insensitive. */
internal fun repoKey(source: SourceType, owner: String, name: String): String =
    "${source.name}:${owner.lowercase(Locale.ROOT)}/${name.lowercase(Locale.ROOT)}"

internal fun RepoSummary.key(): String = repoKey(source, owner, name)

/** Compact star count: 999, 1.2k, 15k, 1.3M. */
internal fun formatStars(stars: Int): String = when {
    stars < 1_000 -> stars.toString()
    stars < 10_000 -> trimDecimal(stars / 1_000.0) + "k"
    stars < 1_000_000 -> (stars / 1_000).toString() + "k"
    else -> trimDecimal(stars / 1_000_000.0) + "M"
}

private fun trimDecimal(value: Double): String {
    // Round down to one decimal so 1999 shows as 1.9k, never 2.0k.
    val tenths = (value * 10).toLong()
    return if (tenths % 10 == 0L) (tenths / 10).toString() else "${tenths / 10}.${tenths % 10}"
}

/** A user-facing message for a failed search. */
internal fun searchErrorMessage(error: Throwable): String = when (error) {
    is HttpException -> when (error.code()) {
        403, 429 -> "GitHub rate limit reached. Wait a minute, or sign in under Settings for a higher limit."
        422 -> "GitHub could not process that search query. Try different words."
        401 -> "GitHub rejected the sign-in. Sign in again under Settings."
        in 500..599 -> "GitHub is having trouble (HTTP ${error.code()}). Try again later."
        else -> "Search failed (HTTP ${error.code()})."
    }
    is IOException -> "Network error. Check your connection and try again."
    else -> error.message?.takeIf { it.isNotBlank() } ?: "Search failed."
}

// A web address in free text: starts at a word boundary, ends at whitespace or a bracket/quote.
private val URL_IN_TEXT = Regex("""(?i)(?<![\w.@-])(?:https?://|www\.|github\.com/)[^\s<>"'()\[\]{}]+""")
private val WHITESPACE = Regex("\\s+")
private const val MAX_SHARED_QUERY = 256

/**
 * The search text for text shared into the app: the first URL in it that names a repository
 * (shares often wrap the link in a title or a sentence), otherwise the whole text on one line.
 */
internal fun searchQueryForSharedText(text: String): String {
    val repoUrl = URL_IN_TEXT.findAll(text)
        .map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }
        .firstOrNull { RepoReference.parse(it) != null }
    return repoUrl ?: text.trim().replace(WHITESPACE, " ").take(MAX_SHARED_QUERY)
}
