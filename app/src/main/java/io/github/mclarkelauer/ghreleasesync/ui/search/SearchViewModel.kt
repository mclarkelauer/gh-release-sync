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

    /** Keyword search, including its debounce wait. Replaced on every query change. */
    private var searchJob: Job? = null

    /**
     * Lookup of the direct match. Kept apart from [searchJob] so that edits which still name the
     * same repository (backspacing a pasted link's /releases tail) leave an in-flight lookup running.
     */
    private var lookupJob: Job? = null

    fun onQueryChange(value: String) {
        // Text that grew by more than one character at once was pasted (or autofilled), so it is complete.
        val pasted = value.length - _query.value.length > 1
        _query.value = value
        scheduleSearch(value, DEBOUNCE_MS, immediateIfReference = pasted)
    }

    /** IME search action: run immediately, skipping the debounce. */
    fun onSubmit() {
        scheduleSearch(_query.value, 0)
    }

    /** Retries the keyword search (full-screen error). A failed direct lookup is retried with [retryLookup]. */
    fun retry() = onSubmit()

    /** Runs the keyword search again without repeating the direct lookup. */
    fun retrySearch() {
        scheduleSearch(_query.value, 0, retryFailedLookup = false)
    }

    /** Runs the direct lookup again without spending a search request. */
    fun retryLookup() {
        val ref = results.value.direct?.ref ?: return
        startLookup(ref)
    }

    /** Text shared into the app (or a link to a repository): fill it in and search right away. */
    fun onSharedText(text: String) {
        _query.value = text
        scheduleSearch(text, 0)
    }

    /**
     * @param immediateIfReference skip [delayMs] when the text names a repository (a paste).
     * @param retryFailedLookup look the repository up again if its last lookup failed.
     */
    private fun scheduleSearch(
        raw: String,
        delayMs: Long,
        immediateIfReference: Boolean = false,
        retryFailedLookup: Boolean = true,
    ) {
        searchJob?.cancel()
        val q = raw.trim()
        if (q.isEmpty()) {
            lookupJob?.cancel()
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
        // Lookups and searches count against GitHub's small anonymous rate limits, and a request that
        // has gone out still counts after its coroutine is cancelled. So only a paste, a share or the
        // IME action skips the debounce; text typed a key at a time waits for a pause.
        val wait = if (ref != null && immediateIfReference) 0 else delayMs
        searchJob = viewModelScope.launch {
            if (wait > 0) delay(wait)
            val current = results.value.direct
            val reuse = ref != null && current != null && current.ref.sameRepo(ref) &&
                (current.error == null || !retryFailedLookup) &&
                (!current.loading || lookupJob?.isActive == true)
            val direct = when {
                ref == null -> null
                reuse -> current?.copy(ref = ref)
                else -> DirectLookupState(ref)
            }
            results.update {
                if (searchQuery == null) {
                    SearchResultState(direct = direct, showsSearchResults = false)
                } else {
                    it.copy(loading = true, error = null, direct = direct, showsSearchResults = true)
                }
            }
            if (!reuse) {
                lookupJob?.cancel()
                lookupJob = ref?.let { r -> viewModelScope.launch { lookUp(r) } }
            }
            if (searchQuery != null) search(searchQuery)
        }
    }

    private fun startLookup(ref: RepoRef) {
        lookupJob?.cancel()
        results.update { it.copy(direct = DirectLookupState(ref)) }
        lookupJob = viewModelScope.launch { lookUp(ref) }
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
        results.update { state ->
            val shown = state.direct
            // The query may have moved on to another repository while this lookup ran.
            if (shown == null || !shown.ref.sameRepo(ref)) state else state.copy(direct = next.copy(ref = shown.ref))
        }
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

/** Same repository: GitHub owner and repository names are case-insensitive. */
private fun RepoRef.sameRepo(other: RepoRef): Boolean =
    repoKey(source, owner, name) == repoKey(other.source, other.owner, other.name)
