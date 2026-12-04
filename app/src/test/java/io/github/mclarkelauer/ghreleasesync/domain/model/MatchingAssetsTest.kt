package io.github.mclarkelauer.ghreleasesync.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class MatchingAssetsTest {

    private fun asset(name: String) = Asset(name, 1L, "https://example.invalid/$name", null)

    private val release = Release(
        tag = "v1.0.0",
        name = "1.0.0",
        publishedAt = null,
        isPrerelease = false,
        notes = null,
        assets = listOf(
            asset("firmware-v1.0.0.bin"),
            asset("firmware-v1.0.0.bin.sha256"),
            asset("dataset.tar.gz"),
            asset("App-arm64.zip"),
        ),
    )

    private fun names(filter: String) = release.matchingAssets(filter).map { it.name }

    @Test
    fun `match-all filter returns every asset`() {
        assertEquals(release.assets, release.matchingAssets(".*"))
    }

    @Test
    fun `filter is a partial match, not a full match`() {
        assertEquals(listOf("firmware-v1.0.0.bin", "firmware-v1.0.0.bin.sha256"), names("firmware"))
    }

    @Test
    fun `anchored filter narrows to an exact suffix`() {
        assertEquals(listOf("firmware-v1.0.0.bin"), names("""\.bin$"""))
    }

    @Test
    fun `alternation matches several assets`() {
        assertEquals(listOf("dataset.tar.gz", "App-arm64.zip"), names("""\.(tar\.gz|zip)$"""))
    }

    @Test
    fun `matching is case sensitive by default`() {
        assertEquals(emptyList<String>(), names("^app"))
        assertEquals(listOf("App-arm64.zip"), names("(?i)^app"))
    }

    @Test
    fun `no match returns empty list`() {
        assertEquals(emptyList<String>(), names("""\.apk$"""))
    }

    @Test
    fun `invalid regex falls back to matching everything`() {
        assertEquals(release.assets, release.matchingAssets("firmware(["))
    }

    @Test
    fun `release without assets returns empty list`() {
        assertEquals(emptyList<Asset>(), release.copy(assets = emptyList()).matchingAssets(".*"))
    }
}
