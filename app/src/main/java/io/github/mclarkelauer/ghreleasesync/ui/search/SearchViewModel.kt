package io.github.mclarkelauer.ghreleasesync.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.mclarkelauer.ghreleasesync.data.repository.RepoRepository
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

data class SearchUiState(
    val loading: Boolean = false,
    val results: List<SearchResultItem> = emptyList(),
    val error: String? = null,
    /** The query the current results belong to; null before the first search. */
    val searchedQuery: String? = null,
)

private data class SearchResultState(
    val loading: Boolean = false,
    val results: List<RepoSummary> = emptyList(),
    val error: String? = null,
    val searchedQuery: String? = null,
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
        SearchUiState(
            loading = res.loading,
            results = res.results.map { SearchResultItem(it, it.key() in trackedKeys) },
            error = res.error,
            searchedQuery = res.searchedQuery,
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

    private fun scheduleSearch(raw: String, delayMs: Long) {
        searchJob?.cancel()
        val q = raw.trim()
        if (q.isEmpty()) {
            results.value = SearchResultState()
            return
        }
        searchJob = viewModelScope.launch {
            if (delayMs > 0) delay(delayMs)
            results.update { it.copy(loading = true, error = null) }
            try {
                val found = repository.search(SourceType.GITHUB, q)
                results.value = SearchResultState(results = found, searchedQuery = q)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                results.update { it.copy(loading = false, error = searchErrorMessage(e)) }
            }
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
