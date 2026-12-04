package io.github.mclarkelauer.ghreleasesync.ui.tracked

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.mclarkelauer.ghreleasesync.data.repository.RepoRepository
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import io.github.mclarkelauer.ghreleasesync.sync.SyncScheduler
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TrackedUiState(
    val loading: Boolean = true,
    val repos: List<TrackedRepo> = emptyList(),
    /** A release check is queued or running. */
    val checking: Boolean = false,
)

@HiltViewModel
class TrackedReposViewModel @Inject constructor(
    private val repository: RepoRepository,
    private val syncScheduler: SyncScheduler,
) : ViewModel() {

    val state: StateFlow<TrackedUiState> = combine(repository.trackedRepos, syncScheduler.checkRunning) { repos, checking ->
        TrackedUiState(loading = false, repos = repos, checking = checking)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrackedUiState())

    /** Saves per-repo settings. Callers validate the asset filter first. */
    fun save(repo: TrackedRepo) {
        if (validateAssetFilter(repo.assetFilter) != null) return
        viewModelScope.launch { repository.updateSettings(repo) }
    }

    /** Checks every tracked repo for new releases now. */
    fun checkNow() = syncScheduler.checkNow()

    fun untrack(repo: TrackedRepo) {
        viewModelScope.launch { repository.untrack(repo) }
    }
}
