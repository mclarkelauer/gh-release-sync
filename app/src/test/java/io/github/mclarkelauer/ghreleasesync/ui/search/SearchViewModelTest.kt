package io.github.mclarkelauer.ghreleasesync.ui.search

import io.github.mclarkelauer.ghreleasesync.data.local.TrackedRepoDao
import io.github.mclarkelauer.ghreleasesync.data.local.TrackedRepoEntity
import io.github.mclarkelauer.ghreleasesync.data.repository.RepoRepository
import io.github.mclarkelauer.ghreleasesync.data.source.ReleaseSource
import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val source = FakeSource()
    private lateinit var viewModel: SearchViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        viewModel = SearchViewModel(RepoRepository(FakeDao(), mapOf(SourceType.GITHUB to source)))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        // state is WhileSubscribed, so keep a subscriber for the whole test.
        backgroundScope.launch { viewModel.state.collect {} }
        body()
    }

    /** Types [text] one character at a time, [gapMs] apart. */
    private fun TestScope.type(text: String, from: String = "", gapMs: Long = 100) {
        for (end in from.length + 1..text.length) {
            viewModel.onQueryChange(text.substring(0, end))
            advanceTimeBy(gapMs)
        }
    }

    @Test
    fun `a url typed by hand is looked up once, after the pause`() = test {
        type("github.com/mclarkelauer/gh-release-sync")
        assertEquals(0, source.lookups.size)
        advanceUntilIdle()
        assertEquals(listOf("mclarkelauer/gh-release-sync"), source.lookups)
        assertEquals(0, source.searches.size)
    }

    @Test
    fun `a pasted url is looked up at once and only the direct match shows`() = test {
        viewModel.onQueryChange("https://github.com/owner/repo/releases/tag/v1.2")
        runCurrent()
        assertEquals(listOf("owner/repo"), source.lookups)
        assertEquals(0, source.searches.size)
        val state = viewModel.state.value
        assertEquals("repo", state.directMatch?.result?.summary?.name)
        assertFalse(state.showsSearchResults)
    }

    @Test
    fun `backspacing the tail of a pasted link does not look the repo up again`() = test {
        val link = "https://github.com/owner/repo/releases/tag/v1.2"
        viewModel.onQueryChange(link)
        runCurrent()
        val base = "https://github.com/owner/repo"
        for (end in link.length - 1 downTo base.length) {
            viewModel.onQueryChange(link.substring(0, end))
            advanceTimeBy(500)
        }
        advanceUntilIdle()
        assertEquals(1, source.lookups.size)
        assertEquals("repo", viewModel.state.value.directMatch?.result?.summary?.name)
    }

    @Test
    fun `an in-flight lookup is not repeated when the text still names the same repo`() = test {
        val gate = CompletableDeferred<Unit>()
        source.lookupGate = gate
        viewModel.onQueryChange("https://github.com/owner/repo")
        runCurrent()
        viewModel.onQueryChange("https://github.com/owner/repo/")
        advanceTimeBy(1_000)
        assertEquals(1, source.lookups.size)
        assertTrue(viewModel.state.value.directMatch?.loading == true)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, source.lookups.size)
        assertEquals("repo", viewModel.state.value.directMatch?.result?.summary?.name)
    }

    @Test
    fun `a different repo is looked up`() = test {
        viewModel.onQueryChange("https://github.com/owner/repo")
        runCurrent()
        viewModel.onQueryChange("https://github.com/owner/other")
        advanceUntilIdle()
        assertEquals(listOf("owner/repo", "owner/other"), source.lookups)
        assertEquals("other", viewModel.state.value.directMatch?.result?.summary?.name)
    }

    @Test
    fun `plain owner slash name pasted runs the lookup and a search`() = test {
        viewModel.onQueryChange("owner\\repo")
        runCurrent()
        assertEquals(listOf("owner/repo"), source.lookups)
        assertEquals(listOf("owner/repo"), source.searches)
        assertTrue(viewModel.state.value.showsSearchResults)
    }

    @Test
    fun `retrying a failed lookup does not search again`() = test {
        source.lookupFailures = 1
        viewModel.onQueryChange("owner/repo")
        runCurrent()
        assertTrue(viewModel.state.value.directMatch?.error != null)
        viewModel.retryLookup()
        runCurrent()
        assertEquals(2, source.lookups.size)
        assertEquals(1, source.searches.size)
        assertEquals("repo", viewModel.state.value.directMatch?.result?.summary?.name)
    }

    @Test
    fun `retrying a failed search does not look up again`() = test {
        source.searchFailures = 1
        viewModel.onQueryChange("owner/repo")
        runCurrent()
        assertTrue(viewModel.state.value.error != null)
        viewModel.retrySearch()
        runCurrent()
        assertEquals(1, source.lookups.size)
        assertEquals(2, source.searches.size)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `a missing repo shows as not found`() = test {
        source.missing = true
        viewModel.onQueryChange("https://github.com/owner/nope")
        runCurrent()
        val direct = viewModel.state.value.directMatch
        assertTrue(direct?.notFound == true)
        assertNull(direct?.result)
    }

    @Test
    fun `shared text is searched at once`() = test {
        viewModel.onSharedText("https://github.com/owner/repo")
        runCurrent()
        assertEquals("https://github.com/owner/repo", viewModel.query.value)
        assertEquals(1, source.lookups.size)
    }

    @Test
    fun `keywords keep the debounce even when pasted`() = test {
        viewModel.onQueryChange("release sync")
        runCurrent()
        assertEquals(0, source.searches.size)
        advanceUntilIdle()
        assertEquals(listOf("release sync"), source.searches)
        assertNull(viewModel.state.value.directMatch)
    }

    @Test
    fun `clearing the query clears the direct match`() = test {
        viewModel.onQueryChange("https://github.com/owner/repo")
        runCurrent()
        viewModel.onQueryChange("")
        runCurrent()
        assertNull(viewModel.state.value.directMatch)
    }

    private class FakeSource : ReleaseSource {
        override val type = SourceType.GITHUB
        val lookups = mutableListOf<String>()
        val searches = mutableListOf<String>()
        var lookupGate: CompletableDeferred<Unit>? = null
        var lookupFailures = 0
        var searchFailures = 0
        var missing = false

        override suspend fun searchRepos(query: String, page: Int): List<RepoSummary> {
            searches += query
            if (searchFailures > 0) {
                searchFailures--
                throw IOException("offline")
            }
            return listOf(
                RepoSummary(SourceType.GITHUB, "owner", "repo", null, 1),
                RepoSummary(SourceType.GITHUB, "someone", "repo-fork", null, 0),
            )
        }

        override suspend fun getRepo(owner: String, name: String): RepoSummary? {
            lookups += "$owner/$name"
            lookupGate?.await()
            if (lookupFailures > 0) {
                lookupFailures--
                throw IOException("offline")
            }
            return if (missing) null else RepoSummary(SourceType.GITHUB, owner, name, "desc", 5)
        }

        override suspend fun listReleases(owner: String, name: String, page: Int): List<Release> = emptyList()

        override suspend fun latestRelease(owner: String, name: String, includePrereleases: Boolean): Release? = null
    }

    private class FakeDao : TrackedRepoDao {
        override fun observeAll(): Flow<List<TrackedRepoEntity>> = MutableStateFlow(emptyList())
        override suspend fun getAll(): List<TrackedRepoEntity> = emptyList()
        override suspend fun getById(id: Long): TrackedRepoEntity? = null
        override suspend fun insert(repo: TrackedRepoEntity): Long = 1
        override suspend fun update(repo: TrackedRepoEntity) = Unit
        override suspend fun updateCheckResult(id: Long, lastSeenTag: String?, lastCheckedAtEpochMs: Long) = Unit
        override suspend fun updateSettings(
            id: Long,
            assetFilter: String,
            includePrereleases: Boolean,
            autoDownload: Boolean,
            retention: String,
        ) = Unit
        override suspend fun delete(repo: TrackedRepoEntity) = Unit
    }
}
