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

    @Test
    fun `shared text uses the first repository url in it`() {
        assertEquals(
            "https://github.com/mclarkelauer/gh-release-sync",
            searchQueryForSharedText("Check this out: https://github.com/mclarkelauer/gh-release-sync"),
        )
        assertEquals(
            "https://github.com/owner/repo/releases/tag/v1.2",
            searchQueryForSharedText("owner/repo v1.2\nhttps://github.com/owner/repo/releases/tag/v1.2"),
        )
    }

    @Test
    fun `shared text skips urls that are not repositories`() {
        assertEquals(
            "https://github.com/owner/repo",
            searchQueryForSharedText("https://example.com/post and https://github.com/owner/repo"),
        )
    }

    @Test
    fun `shared text drops trailing punctuation and brackets around the url`() {
        assertEquals("https://github.com/owner/repo", searchQueryForSharedText("See https://github.com/owner/repo."))
        assertEquals("https://github.com/owner/repo", searchQueryForSharedText("[repo](https://github.com/owner/repo)"))
        assertEquals("https://github.com/owner/repo", searchQueryForSharedText("<https://github.com/owner/repo>"))
    }

    @Test
    fun `shared text finds urls without a scheme`() {
        assertEquals("github.com/owner/repo", searchQueryForSharedText("try github.com/owner/repo today"))
        assertEquals("www.github.com/owner/repo", searchQueryForSharedText("www.github.com/owner/repo"))
    }

    @Test
    fun `shared text without a repository url is used whole on one line`() {
        assertEquals("owner/repo", searchQueryForSharedText("  owner/repo \n"))
        assertEquals("a nice tool https://example.com/x", searchQueryForSharedText("a nice\n tool  https://example.com/x"))
        assertEquals(256, searchQueryForSharedText("x".repeat(1_000)).length)
    }
}
