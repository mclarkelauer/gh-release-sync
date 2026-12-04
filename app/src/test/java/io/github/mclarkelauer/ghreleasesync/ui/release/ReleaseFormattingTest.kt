package io.github.mclarkelauer.ghreleasesync.ui.release

import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

class ReleaseFormattingTest {

    @Test
    fun `byte sizes`() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("512 B", formatBytes(512))
        assertEquals("1.5 KB", formatBytes(1536))
        assertEquals("12.3 MB", formatBytes((12.3 * 1024 * 1024).toLong()))
        assertEquals("2.0 GB", formatBytes(2L * 1024 * 1024 * 1024))
    }

    @Test
    fun `dates use the given zone and locale`() {
        assertEquals("Jan 5, 2024", formatDate(Instant.parse("2024-01-05T12:00:00Z"), ZoneOffset.UTC, Locale.US))
    }

    private fun release(tag: String, at: String?, pre: Boolean = false) =
        Release(tag, null, at?.let(Instant::parse), pre, null, emptyList())

    @Test
    fun `releases are newest first and hide pre-releases unless included`() {
        val list = listOf(
            release("v1", "2024-01-01T00:00:00Z"),
            release("v3-beta", "2024-03-01T00:00:00Z", pre = true),
            release("undated", null),
            release("v2", "2024-02-01T00:00:00Z"),
        )
        assertEquals(listOf("v2", "v1", "undated"), visibleReleases(list, includePrereleases = false).map { it.tag })
        assertEquals(listOf("v3-beta", "v2", "v1", "undated"), visibleReleases(list, includePrereleases = true).map { it.tag })
    }

    @Test
    fun `duplicate tags from overlapping pages are dropped`() {
        val list = listOf(release("v1", "2024-01-01T00:00:00Z"), release("v1", "2024-01-01T00:00:00Z"))
        assertEquals(1, visibleReleases(list, includePrereleases = true).size)
    }

    @Test
    fun `load errors map to messages`() {
        assertTrue(releaseLoadErrorMessage(IOException()).startsWith("Network error"))
        assertTrue(releaseLoadErrorMessage(httpError(403)).contains("rate limit"))
        assertTrue(releaseLoadErrorMessage(httpError(404)).contains("not found"))
        assertTrue(releaseLoadErrorMessage(httpError(502)).contains("HTTP 502"))
        assertEquals("Could not load releases.", releaseLoadErrorMessage(IllegalStateException()))
    }

    private fun httpError(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody(null)))
}
