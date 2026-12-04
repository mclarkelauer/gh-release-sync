package io.github.mclarkelauer.ghreleasesync.download

import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import io.github.mclarkelauer.ghreleasesync.domain.model.VersionRetention
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadLayoutTest {

    @Test
    fun `plain names pass through`() {
        assertEquals("firmware-v1.0.bin", sanitizeSegment("firmware-v1.0.bin"))
        assertEquals("v2.3.4-rc.1", sanitizeSegment("v2.3.4-rc.1"))
    }

    @Test
    fun `forbidden and control characters are stripped`() {
        assertEquals("abcdefghij", sanitizeSegment("a/b\\c:d*e?f\"g<h>i|j"))
        assertEquals("tabnewline", sanitizeSegment("tab\tnew\nline\u0000\u007F"))
    }

    @Test
    fun `dots and spaces are trimmed from the ends`() {
        assertEquals("name", sanitizeSegment("  ..name.. "))
        assertEquals("a.b", sanitizeSegment(".a.b."))
    }

    @Test
    fun `traversal attempts cannot escape`() {
        assertEquals("_", sanitizeSegment(".."))
        assertEquals("etcpasswd", sanitizeSegment("../../etc/passwd"))
        assertFalse(assetFileName("../x").contains('/'))
    }

    @Test
    fun `empty results use the fallback`() {
        assertEquals("_", sanitizeSegment(""))
        assertEquals("untagged", tagFolderName("///"))
        assertEquals("asset", assetFileName(" . "))
    }

    @Test
    fun `long names are capped and keep their extension`() {
        val long = "a".repeat(300) + ".tar.gz"
        val result = sanitizeSegment(long)
        assertEquals(MAX_SEGMENT_LENGTH, result.length)
        assertTrue(result.endsWith(".gz"))
        assertTrue(partFileName(result).length <= 255)
    }

    @Test
    fun `capping never splits a surrogate pair`() {
        val emoji = "😀"
        val result = sanitizeSegment("a".repeat(MAX_SEGMENT_LENGTH - 1) + emoji + "bbb")
        assertFalse(result.last().isHighSurrogate())
        assertTrue(result.length <= MAX_SEGMENT_LENGTH)
    }

    @Test
    fun `folder layout is forge, owner__name, tag, asset`() {
        assertEquals("github", forgeFolderName(SourceType.GITHUB))
        assertEquals("octocat__hello-world", repoFolderName("octocat", "hello-world"))
        assertEquals(
            listOf("github", "octocat__hello-world", "v1.0", "app.zip"),
            assetPath(SourceType.GITHUB, "octocat", "hello-world", "v1.0", "app.zip"),
        )
        assertEquals(
            listOf("github", "o__n", "release1.0", "fw.bin"),
            assetPath(SourceType.GITHUB, "o", "n", "release/1.0", "fw.bin"),
        )
        assertEquals("fw.bin.part", partFileName("fw.bin"))
    }

    @Test
    fun `retention deletes every other tag folder`() {
        val existing = listOf("v1.0", "v1.1", "v2.0")
        assertEquals(listOf("v1.0", "v1.1"), tagFoldersToDelete(existing, "v2.0"))
    }

    @Test
    fun `retention keeps the sanitized folder of the kept tag`() {
        val existing = listOf("release1.0", "release0.9")
        assertEquals(listOf("release0.9"), tagFoldersToDelete(existing, "release/1.0"))
    }

    @Test
    fun `retention leaves hidden folders and handles nothing to delete`() {
        assertEquals(emptyList<String>(), tagFoldersToDelete(listOf(".thumbnails", "v1"), "v1"))
        assertEquals(emptyList<String>(), tagFoldersToDelete(emptyList(), "v1"))
    }

    @Test
    fun `retention keeps folders of in-flight jobs`() {
        val existing = listOf("v1.0", "v1.1", "v2.0", "release1.5")
        assertEquals(
            listOf("v1.0"),
            tagFoldersToDelete(existing, keepTag = "v2.0", protectedTags = setOf("v1.1", "release/1.5")),
        )
    }

    private val matching = setOf("fw.bin", "fw.bin.sha256")

    private fun retention(
        jobTag: String = "v2.0",
        latestTag: String? = "v2.0",
        onDisk: Set<String> = matching,
        mode: VersionRetention = VersionRetention.REPLACE_WITH_LATEST,
    ) = shouldApplyRetention(mode, jobTag, latestTag, matching, onDisk)

    @Test
    fun `retention applies to the newest release once every matching asset is on disk`() {
        assertTrue(retention())
    }

    @Test
    fun `retention never runs for an older release`() {
        assertFalse(retention(jobTag = "v1.0"))
    }

    @Test
    fun `single asset of the newest release does not trigger retention until all matching are present`() {
        assertFalse(retention(onDisk = setOf("fw.bin")))
        assertTrue(retention(onDisk = setOf("fw.bin", "fw.bin.sha256", "unrelated.txt")))
    }

    @Test
    fun `a job that skipped every file still applies retention for the newest release`() {
        // The worker checks what is on disk, not what this job wrote, so an all-skipped job qualifies.
        assertTrue(retention(onDisk = matching))
    }

    @Test
    fun `retention is skipped when the latest lookup failed, for keep-all, or with nothing matching`() {
        assertFalse(retention(latestTag = null))
        assertFalse(retention(mode = VersionRetention.KEEP_ALL))
        assertFalse(shouldApplyRetention(VersionRetention.REPLACE_WITH_LATEST, "v2", "v2", emptySet(), emptySet()))
    }

    @Test
    fun `downloaded files match by sanitized name and size`() {
        val files = DownloadedFiles(
            mapOf("release1.0" to mapOf("fw.bin" to 100L, "data.csv" to 5L)),
        )
        val fw = Asset("fw.bin", 100L, "https://example.invalid/fw.bin", null)
        val data = Asset("data.csv", 10L, "https://example.invalid/data.csv", null)
        val other = Asset("other.zip", 1L, "https://example.invalid/other.zip", null)
        assertTrue(files.contains("release/1.0", fw))
        assertFalse("size differs", files.contains("release/1.0", data))
        assertFalse(files.contains("release/1.0", other))
        assertFalse(files.contains("v2", fw))
        assertEquals(setOf("fw.bin"), files.downloadedNames("release/1.0", listOf(fw, data, other)))
        assertFalse(DownloadedFiles.EMPTY.contains("v1", fw))
    }
}
