package io.github.mclarkelauer.ghreleasesync.sync

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant

class ReleaseCheckTest {

    // region decideCheck

    private val lastCheck = Instant.parse("2026-12-01T12:00:00Z")
    private val afterLastCheck = Instant.parse("2026-12-02T08:00:00Z")
    private val longBefore = Instant.parse("2026-10-01T00:00:00Z")

    private fun decide(
        lastSeen: String?,
        latest: String?,
        publishedAt: Instant? = afterLastCheck,
        previousCheck: Instant? = lastCheck,
        autoDownload: Boolean = false,
        matching: Boolean = true,
    ) = decideCheck(lastSeen, latest, publishedAt, previousCheck, autoDownload, matching)

    @Test
    fun `first check records the tag silently`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = false),
            decide(lastSeen = null, latest = "v1.0", publishedAt = longBefore, previousCheck = null),
        )
    }

    @Test
    fun `first check downloads when auto-download is on`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = true),
            decide(lastSeen = null, latest = "v1.0", publishedAt = longBefore, previousCheck = null, autoDownload = true),
        )
    }

    @Test
    fun `same tag does nothing`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = false),
            decide(lastSeen = "v1.0", latest = "v1.0", autoDownload = true),
        )
    }

    @Test
    fun `release published after the previous check notifies`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = true, download = false),
            decide(lastSeen = "v1.0", latest = "v1.1"),
        )
    }

    @Test
    fun `release published after the previous check notifies and downloads with auto-download`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = true, download = true),
            decide(lastSeen = "v1.0", latest = "v1.1", autoDownload = true),
        )
    }

    @Test
    fun `release published slightly before the previous check still counts as new (clock skew)`() {
        val published = lastCheck.minus(CLOCK_SKEW_ALLOWANCE).plusSeconds(60)
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = true, download = true),
            decide(lastSeen = "v1.0", latest = "v1.1", publishedAt = published, autoDownload = true),
        )
    }

    @Test
    fun `deleted latest release falls back to the previous one silently`() {
        // v2 was seen, then deleted upstream; v1 is the latest again and is old.
        assertEquals(
            CheckDecision(tagToRecord = "v1", notify = false, download = false),
            decide(lastSeen = "v2", latest = "v1", publishedAt = longBefore, autoDownload = true),
        )
    }

    @Test
    fun `turning pre-releases off falls back to the stable release silently`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = false),
            decide(lastSeen = "v1.1-beta.2", latest = "v1.0", publishedAt = longBefore, autoDownload = true),
        )
    }

    @Test
    fun `unknown publish date is treated as not new`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = false, download = false),
            decide(lastSeen = "v1.0", latest = "v1.1", publishedAt = null, autoDownload = true),
        )
    }

    @Test
    fun `no previous check time counts a dated release as new`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = true, download = true),
            decide(lastSeen = "v1.0", latest = "v1.1", publishedAt = longBefore, previousCheck = null, autoDownload = true),
        )
    }

    @Test
    fun `no matching assets means no download`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = true, download = false),
            decide(lastSeen = "v1.0", latest = "v1.1", autoDownload = true, matching = false),
        )
    }

    @Test
    fun `no release keeps the stored tag`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = false),
            decide(lastSeen = "v1.0", latest = null, publishedAt = null, autoDownload = true, matching = false),
        )
        assertEquals(
            CheckDecision(tagToRecord = null, notify = false, download = false),
            decide(lastSeen = null, latest = null, publishedAt = null, autoDownload = true, matching = false),
        )
    }

    // endregion

    // region outcomes

    private fun http(code: Int, vararg headers: Pair<String, String>): HttpException {
        val raw = okhttp3.Response.Builder()
            .code(code)
            .message("HTTP $code")
            .protocol(Protocol.HTTP_1_1)
            .request(Request.Builder().url("https://api.github.com/repos/o/n/releases/latest").build())
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        return HttpException(Response.error<Any>("".toResponseBody(null), raw))
    }

    @Test
    fun `429 is always a rate limit`() {
        assertEquals(RepoCheckOutcome.RATE_LIMITED, outcomeOf(http(429)))
    }

    @Test
    fun `403 with no requests left is a rate limit`() {
        assertEquals(RepoCheckOutcome.RATE_LIMITED, outcomeOf(http(403, "X-RateLimit-Remaining" to "0")))
        assertEquals(RepoCheckOutcome.RATE_LIMITED, outcomeOf(http(403, "x-ratelimit-remaining" to "0")))
    }

    @Test
    fun `403 with retry-after is a rate limit`() {
        assertEquals(RepoCheckOutcome.RATE_LIMITED, outcomeOf(http(403, "Retry-After" to "60")))
    }

    @Test
    fun `plain 403 fails only that repo`() {
        assertEquals(RepoCheckOutcome.FAILED, outcomeOf(http(403)))
        assertEquals(RepoCheckOutcome.FAILED, outcomeOf(http(403, "X-RateLimit-Remaining" to "4999")))
    }

    @Test
    fun `other errors map to outcomes`() {
        assertEquals(RepoCheckOutcome.FAILED, outcomeOf(http(404)))
        assertEquals(RepoCheckOutcome.FAILED, outcomeOf(http(500)))
        assertEquals(RepoCheckOutcome.NETWORK_ERROR, outcomeOf(IOException("offline")))
        assertEquals(RepoCheckOutcome.NETWORK_ERROR, outcomeOf(SocketTimeoutException()))
        assertEquals(RepoCheckOutcome.FAILED, outcomeOf(IllegalStateException("bad json")))
    }

    @Test
    fun `rate limit rule from headers`() {
        val none: (String) -> String? = { null }
        assertTrue(isRateLimited(429, none))
        assertFalse(isRateLimited(403, none))
        assertTrue(isRateLimited(403) { if (it == "retry-after") "30" else null })
        assertFalse(isRateLimited(404) { "0" })
    }

    @Test
    fun `retry only when every repo had a network error`() {
        val net = RepoCheckOutcome.NETWORK_ERROR
        assertEquals(RunResult.RETRY, aggregate(listOf(net)))
        assertEquals(RunResult.RETRY, aggregate(listOf(net, net, net)))
        assertEquals(RunResult.SUCCESS, aggregate(listOf(net, RepoCheckOutcome.CHECKED)))
        assertEquals(RunResult.SUCCESS, aggregate(listOf(net, RepoCheckOutcome.FAILED)))
        assertEquals(RunResult.SUCCESS, aggregate(listOf(net, RepoCheckOutcome.RATE_LIMITED)))
        assertEquals(RunResult.SUCCESS, aggregate(listOf(RepoCheckOutcome.RATE_LIMITED)))
        assertEquals(RunResult.SUCCESS, aggregate(emptyList()))
    }

    // endregion

    // region notification text

    private fun update(name: String?, downloading: Boolean) =
        ReleaseUpdate(repoId = 1, fullName = "owner/name", tag = "v1.2.3", releaseName = name, downloading = downloading)

    @Test
    fun `notification title names repo and tag`() {
        assertEquals("owner/name: v1.2.3 released", updateTitle(update(null, false)))
    }

    @Test
    fun `notification text`() {
        assertEquals("Tap to see the release.", updateText(update(null, false)))
        assertEquals("Tap to see the release.", updateText(update("v1.2.3", false)))
        assertEquals("Tap to see the release.", updateText(update("  ", false)))
        assertEquals("Spring update", updateText(update("Spring update", false)))
        assertEquals("Downloading matching files.", updateText(update(null, true)))
        assertEquals("Spring update. Downloading matching files.", updateText(update("Spring update", true)))
    }

    @Test
    fun `summary title`() {
        assertEquals("1 new release", summaryTitle(1))
        assertEquals("3 new releases", summaryTitle(3))
    }

    // endregion
}
