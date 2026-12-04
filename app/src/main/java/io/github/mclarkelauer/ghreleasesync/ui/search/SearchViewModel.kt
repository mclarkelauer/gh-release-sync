package io.github.mclarkelauer.ghreleasesync.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.mclarkelauer.ghreleasesync.data.repository.RepoRepository
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoRef
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoReference
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary
import io.github.mclarkelauer.ghreleasesync.domain.model.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchResultItem(
    val summary: RepoSummary,
    val tracked: Boolean,
)

/** The repository the query names directly (a URL or "owner/name"), looked up by name. */
data class DirectMatchItem(
    val ref: RepoRef,
    val loading: Boolean = true,
    /** The repository, once found. */
    val result: SearchResultItem? = null,
    /** The lookup finished and the repository does not exist. */
    val notFound: Boolean = false,
    val error: String? = null,
)

data class SearchUiState(
    val loading: Boolean = false,
    val results: List<SearchResultItem> = emptyList(),
    val error: String? = null,
    /** The query the current results belong to; null before the first search. */
    val searchedQuery: String? = null,
    /** Set when the query names a repository; shown above the search results. */
    val directMatch: DirectMatchItem? = null,
    /** False when the query is a URL: then only [directMatch] is shown, no keyword search runs. */
    val showsSearchResults: Boolean = true,
)

private data class DirectLookupState(
    val ref: RepoRef,
    val loading: Boolean = true,
    val found: RepoSummary? = null,
    val error: String? = null,
)

private data class SearchResultState(
    val loading: Boolean = false,
    val results: List<RepoSummary> = emptyList(),
    val error: String? = null,
    val searchedQuery: String? = null,
    val direct: DirectLookupState? = null,
    val showsSearchResults: Boolean = true,
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val repository: RepoRepository,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    /** Kept separate from [state] so the text field updates synchronously. */
    val query: StateFlow<String> = _query.asStateFlow()

    private val results = MutableStateFlow(SearchResultState())
    private val pendingTracks = MutableStateFlow<Set<String>>(emptySet())

    val state: StateFlow<SearchUiState> = combine(
        results,
        repository.trackedRepos,
        pendingTracks,
    ) { res, tracked, pending ->
        val trackedKeys = tracked.mapTo(HashSet()) { repoKey(it.source, it.owner, it.name) } + pending
        val direct = res.direct?.let { d ->
            DirectMatchItem(
                ref = d.ref,
                loading = d.loading,
                result = d.found?.let { SearchResultItem(it, it.key() in trackedKeys) },
                notFound = !d.loading && d.error == null && d.found == null,
                error = d.error,
            )
        }
        // The direct match is already shown on top; don't list it twice.
        val directKey = res.direct?.found?.key()
        SearchUiState(
            loading = res.loading,
            results = res.results
                .filter { it.key() != directKey }
                .map { SearchResultItem(it, it.key() in trackedKeys) },
            error = res.error,
            searchedQuery = res.searchedQuery,
            directMatch = direct,
            showsSearchResults = res.showsSearchResults,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState())

    private var searchJob: Job? = null

    fun onQueryChange(value: String) {
        _query.value = value
        scheduleSearch(value, DEBOUNCE_MS)
    }

    /** IME search action: run immediately, skipping the debounce. */
    fun onSubmit() {
        scheduleSearch(_query.value, 0)
    }

    fun retry() = onSubmit()

    /** Text shared into the app (or a link to a repository): fill it in and search right away. */
    fun onSharedText(text: String) {
        _query.value = text
        scheduleSearch(text, 0)
    }

    private fun scheduleSearch(raw: String, delayMs: Long) {
        searchJob?.cancel()
        val q = raw.trim()
        if (q.isEmpty()) {
            results.value = SearchResultState()
            return
        }
        val ref = RepoReference.parse(q)
        // A URL shows only its repository; "owner/name" (or "owner\name") is also a fair keyword search.
        val searchQuery = when {
            ref == null -> q
            ref.isPlainName -> ref.fullName
            else -> null
        }
        // A pasted URL is complete, so look it up at once. Plain "owner/name" text is usually typed
        // a key at a time, so it keeps the debounce rather than spending a lookup per keystroke.
        val wait = if (ref != null && !ref.isPlainName) 0 else delayMs
        searchJob = viewModelScope.launch {
            if (wait > 0) delay(wait)
            results.update {
                if (ref != null && searchQuery == null) {
                    SearchResultState(direct = DirectLookupState(ref), showsSearchResults = false)
                } else {
                    it.copy(
                        loading = true,
                        error = null,
                        direct = ref?.let { r -> DirectLookupState(r) },
                        showsSearchResults = true,
                    )
                }
            }
            if (ref != null) launch { lookUp(ref) }
            if (searchQuery != null) launch { search(searchQuery) }
        }
    }

    private suspend fun search(q: String) {
        try {
            val found = repository.search(SourceType.GITHUB, q)
            results.update { it.copy(loading = false, results = found, error = null, searchedQuery = q) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            results.update { it.copy(loading = false, error = searchErrorMessage(e)) }
        }
    }

    private suspend fun lookUp(ref: RepoRef) {
        val next = try {
            DirectLookupState(ref, loading = false, found = repository.getRepo(ref.source, ref.owner, ref.name))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DirectLookupState(ref, loading = false, error = searchErrorMessage(e))
        }
        results.update { it.copy(direct = next) }
    }

    fun track(summary: RepoSummary) {
        val key = summary.key()
        if (key in pendingTracks.value) return
        pendingTracks.update { it + key }
        viewModelScope.launch {
            try {
                repository.track(summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results.update { it.copy(error = "Could not track ${summary.owner}/${summary.name}: ${e.message}") }
            } finally {
                // The tracked list now carries the repo (or tracking failed); drop the optimistic mark.
                pendingTracks.update { it - key }
            }
        }
    }

    private companion object {
        const val DEBOUNCE_MS = 400L
    }
}
