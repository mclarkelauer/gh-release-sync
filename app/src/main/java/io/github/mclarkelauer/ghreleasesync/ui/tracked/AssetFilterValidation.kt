package io.github.mclarkelauer.ghreleasesync.ui.tracked

import java.util.regex.PatternSyntaxException

/**
 * Checks an asset filter regex. Returns null when it is usable, otherwise a short message
 * suitable for an inline field error.
 */
internal fun validateAssetFilter(pattern: String): String? {
    if (pattern.isBlank()) return "Enter a pattern. Use .* to match every file."
    return try {
        Regex(pattern)
        null
    } catch (e: PatternSyntaxException) {
        val reason = e.description?.takeIf { it.isNotBlank() } ?: "invalid syntax"
        "Not a valid regex: $reason"
    } catch (e: IllegalArgumentException) {
        "Not a valid regex: ${e.message ?: "invalid syntax"}"
    }
}
