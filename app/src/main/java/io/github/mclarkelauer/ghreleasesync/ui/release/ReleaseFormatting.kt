package io.github.mclarkelauer.ghreleasesync.ui.release

import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import retrofit2.HttpException
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Human-readable size: 512 B, 1.5 KB, 12.3 MB, 2.0 GB. */
internal fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "${bytes.coerceAtLeast(0)} B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes / 1024.0
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return String.format(Locale.US, "%.1f %s", value, units[unit])
}

internal fun formatDate(instant: Instant, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).withZone(zone).format(instant)

/** Releases to show: pre-releases only when the repo includes them, newest first (undated last). */
internal fun visibleReleases(releases: List<Release>, includePrereleases: Boolean): List<Release> =
    releases
        .filter { includePrereleases || !it.isPrerelease }
        .distinctBy { it.tag }
        .sortedWith(compareByDescending<Release, Instant?>(nullsFirst<Instant>()) { it.publishedAt })

/** User-facing text for a failure to load the release list. */
internal fun releaseLoadErrorMessage(error: Throwable): String = when (error) {
    is IOException -> "Network error. Check your connection and try again."
    is HttpException -> when (error.code()) {
        403, 429 -> "GitHub rate limit reached. Sign in or wait a while, then try again."
        404 -> "Repository not found on GitHub. It may have been renamed or made private."
        in 500..599 -> "GitHub is having trouble (HTTP ${error.code()}). Try again later."
        else -> "Could not load releases (HTTP ${error.code()})."
    }
    else -> error.message?.takeIf { it.isNotBlank() } ?: "Could not load releases."
}
