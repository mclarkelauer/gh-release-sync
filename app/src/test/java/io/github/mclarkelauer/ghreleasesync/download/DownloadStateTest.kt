package io.github.mclarkelauer.ghreleasesync.download

import androidx.work.WorkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStateTest {

    @Test
    fun `work states map to download states`() {
        val progress = DownloadProgress(10, 100, "a.bin", 0, 2)
        assertEquals(DownloadState.Queued, downloadStateOf(WorkInfo.State.ENQUEUED, null, null))
        assertEquals(DownloadState.Queued, downloadStateOf(WorkInfo.State.BLOCKED, null, null))
        assertEquals(DownloadState.Running(progress), downloadStateOf(WorkInfo.State.RUNNING, progress, null))
        assertEquals(DownloadState.Running(DownloadProgress()), downloadStateOf(WorkInfo.State.RUNNING, null, null))
        assertEquals(DownloadState.Succeeded, downloadStateOf(WorkInfo.State.SUCCEEDED, null, null))
        assertEquals(DownloadState.Failed("HTTP 404"), downloadStateOf(WorkInfo.State.FAILED, null, "HTTP 404"))
        assertEquals(DownloadState.Failed(DEFAULT_FAILURE_MESSAGE), downloadStateOf(WorkInfo.State.FAILED, null, " "))
        assertNull(downloadStateOf(WorkInfo.State.CANCELLED, null, null))
    }

    @Test
    fun `active states`() {
        assertTrue(DownloadState.Queued.isActive)
        assertTrue(DownloadState.Running(DownloadProgress()).isActive)
        assertFalse(DownloadState.Succeeded.isActive)
        assertFalse(DownloadState.Failed("x").isActive)
    }

    @Test
    fun `progress fraction`() {
        assertEquals(0.25f, DownloadProgress(25, 100).fraction!!, 0.0001f)
        assertNull(DownloadProgress(25, 0).fraction)
        assertEquals(1f, DownloadProgress(200, 100).fraction!!, 0.0001f)
    }

    @Test
    fun `running work wins over finished work`() {
        val states = listOf(WorkInfo.State.SUCCEEDED, WorkInfo.State.RUNNING, WorkInfo.State.FAILED)
        assertEquals(WorkInfo.State.RUNNING, pickRelevant(states) { it })
        assertEquals(WorkInfo.State.ENQUEUED, pickRelevant(listOf(WorkInfo.State.CANCELLED, WorkInfo.State.ENQUEUED)) { it })
        assertNull(pickRelevant(emptyList<WorkInfo.State>()) { it })
    }

    @Test
    fun `job tags round-trip`() {
        val tags = jobTags(7L, "v1.0", listOf("a.bin", "b:c.zip"))
        assertTrue(repoWorkTag(7L) in tags)
        assertEquals("v1.0" to setOf("a.bin", "b:c.zip"), parseJobTags(tags))
        assertEquals("v1.0" to emptySet<String>(), parseJobTags(jobTags(7L, "v1.0", emptyList())))
        assertNull(parseJobTags(setOf("something-else")))
    }

    @Test
    fun `unique work names differ per repo and tag`() {
        assertFalse(uniqueWorkName(1, "v1") == uniqueWorkName(2, "v1"))
        assertFalse(uniqueWorkName(1, "v1") == uniqueWorkName(1, "v2"))
    }

    @Test
    fun `input size counts encoded bytes, not characters`() {
        assertEquals(3, encodedLength("abc"))
        assertEquals(2, encodedLength("\u00e9"))
        assertEquals(3, encodedLength("\u6587"))
        assertEquals(6, encodedLength("\uD83D\uDE00"))
        assertEquals(2, encodedLength("\u0000"))
        assertTrue(encodedLength("\u6587".repeat(100)) >= "\u6587".repeat(100).toByteArray(Charsets.UTF_8).size)
        val ascii = estimatedInputBytes(listOf("a".repeat(100)), longCount = 1)
        val cjk = estimatedInputBytes(listOf("\u6587".repeat(100)), longCount = 1)
        assertEquals(200, cjk - ascii)
        assertTrue(estimatedInputBytes(List(50) { "x".repeat(200) }, 0) > MAX_INPUT_BYTES)
    }
}
