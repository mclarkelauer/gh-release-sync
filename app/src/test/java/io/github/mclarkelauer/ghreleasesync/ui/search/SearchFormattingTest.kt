package io.github.mclarkelauer.ghreleasesync.ui.search

import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

class SearchFormattingTest {

    @Test
    fun `star counts are compact`() {
        assertEquals("0", formatStars(0))
        assertEquals("999", formatStars(999))
        assertEquals("1k", formatStars(1_000))
        assertEquals("1.2k", formatStars(1_234))
        assertEquals("1.9k", formatStars(1_999))
        assertEquals("15k", formatStars(15_678))
        assertEquals("999k", formatStars(999_999))
        assertEquals("1M", formatStars(1_000_000))
        assertEquals("2.5M", formatStars(2_512_000))
    }

    @Test
    fun `repo key ignores case but not source or name`() {
        val a = RepoSummary(SourceType.GITHUB, "Owner", "Repo", null, 0)
        assertEquals(repoKey(SourceType.GITHUB, "owner", "repo"), a.key())
        assertNotEquals(repoKey(SourceType.GITHUB, "owner", "repo2"), a.key())
    }

    private fun http(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody(null)))

    @Test
    fun `rate limit errors say so`() {
        assertTrue(searchErrorMessage(http(403)).contains("rate limit"))
        assertTrue(searchErrorMessage(http(429)).contains("rate limit"))
    }

    @Test
    fun `other errors get readable messages`() {
        assertTrue(searchErrorMessage(http(422)).contains("search query"))
        assertTrue(searchErrorMessage(http(503)).contains("503"))
        assertTrue(searchErrorMessage(IOException("boom")).startsWith("Network error"))
        assertEquals("weird", searchErrorMessage(IllegalStateException("weird")))
        assertEquals("Search failed.", searchErrorMessage(IllegalStateException()))
    }
}
