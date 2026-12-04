package io.github.mclarkelauer.ghreleasesync.sync

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException

class ReleaseCheckTest {

    // region decideCheck

    @Test
    fun `first check records the tag silently`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = false),
            decideCheck(lastSeenTag = null, latestTag = "v1.0", autoDownload = false, hasMatchingAssets = true),
        )
    }

    @Test
    fun `first check downloads when auto-download is on`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = true),
            decideCheck(lastSeenTag = null, latestTag = "v1.0", autoDownload = true, hasMatchingAssets = true),
        )
    }

    @Test
    fun `same tag does nothing`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = false),
            decideCheck(lastSeenTag = "v1.0", latestTag = "v1.0", autoDownload = true, hasMatchingAssets = true),
        )
    }

    @Test
    fun `new tag notifies`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = true, download = false),
            decideCheck(lastSeenTag = "v1.0", latestTag = "v1.1", autoDownload = false, hasMatchingAssets = true),
        )
    }

    @Test
    fun `new tag notifies and downloads with auto-download`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = true, download = true),
            decideCheck(lastSeenTag = "v1.0", latestTag = "v1.1", autoDownload = true, hasMatchingAssets = true),
        )
    }

    @Test
    fun `no matching assets means no download`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.1", notify = true, download = false),
            decideCheck(lastSeenTag = "v1.0", latestTag = "v1.1", autoDownload = true, hasMatchingAssets = false),
        )
    }

    @Test
    fun `no release keeps the stored tag`() {
        assertEquals(
            CheckDecision(tagToRecord = "v1.0", notify = false, download = false),
            decideCheck(lastSeenTag = "v1.0", latestTag = null, autoDownload = true, hasMatchingAssets = false),
        )
        assertEquals(
            CheckDecision(tagToRecord = null, notify = false, download = false),
            decideCheck(lastSeenTag = null, latestTag = null, autoDownload = true, hasMatchingAssets = false),
        )
    }

    // endregion

    // region outcomes

    private fun http(code: Int) = HttpException(Response.error<Any>(code, "".toResponseBody(null)))

    @Test
    fun `errors map to outcomes`() {
        assertEquals(RepoCheckOutcome.RATE_LIMITED, outcomeOf(http(403)))
        assertEquals(RepoCheckOutcome.RATE_LIMITED, outcomeOf(http(429)))
        assertEquals(RepoCheckOutcome.FAILED, outcomeOf(http(404)))
        assertEquals(RepoCheckOutcome.FAILED, outcomeOf(http(500)))
        assertEquals(RepoCheckOutcome.NETWORK_ERROR, outcomeOf(IOException("offline")))
        assertEquals(RepoCheckOutcome.NETWORK_ERROR, outcomeOf(SocketTimeoutException()))
        assertEquals(RepoCheckOutcome.FAILED, outcomeOf(IllegalStateException("bad json")))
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
