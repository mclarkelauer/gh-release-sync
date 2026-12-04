package io.github.mclarkelauer.ghreleasesync.ui.tracked

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.mclarkelauer.ghreleasesync.data.repository.RepoRepository
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TrackedUiState(
    val loading: Boolean = true,
    val repos: List<TrackedRepo> = emptyList(),
)

@HiltViewModel
class TrackedReposViewModel @Inject constructor(
    private val repository: RepoRepository,
) : ViewModel() {

    val state: StateFlow<TrackedUiState> = repository.trackedRepos
        .map { TrackedUiState(loading = false, repos = it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrackedUiState())

    /** Saves per-repo settings. Callers validate the asset filter first. */
    fun save(repo: TrackedRepo) {
        if (validateAssetFilter(repo.assetFilter) != null) return
        viewModelScope.launch { repository.update(repo) }
    }

    fun untrack(repo: TrackedRepo) {
        viewModelScope.launch { repository.untrack(repo) }
    }
}
