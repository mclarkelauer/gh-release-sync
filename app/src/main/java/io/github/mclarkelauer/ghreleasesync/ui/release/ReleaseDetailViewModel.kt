package io.github.mclarkelauer.ghreleasesync.ui.release

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.mclarkelauer.ghreleasesync.data.repository.RepoRepository
import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import io.github.mclarkelauer.ghreleasesync.domain.model.matchingAssets
import io.github.mclarkelauer.ghreleasesync.download.AssetDownloader
import io.github.mclarkelauer.ghreleasesync.download.DownloadJob
import io.github.mclarkelauer.ghreleasesync.download.DownloadScheduler
import io.github.mclarkelauer.ghreleasesync.download.DownloadState
import io.github.mclarkelauer.ghreleasesync.download.DownloadedFiles
import io.github.mclarkelauer.ghreleasesync.download.FolderState
import io.github.mclarkelauer.ghreleasesync.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One release row: the release plus what the downloader knows about it. */
data class ReleaseItem(
    val release: Release,
    /** Names of assets matching the repo's filter. */
    val matching: Set<String>,
    /** Names of assets already on disk. */
    val downloaded: Set<String>,
    val job: DownloadJob?,
) {
    val busy: Boolean get() = job?.state?.isActive == true

    /** True when [asset] is part of the queued or running job for this release. */
    fun isDownloading(asset: Asset): Boolean {
        val active = job?.takeIf { busy } ?: return false
        return if (active.assetNames.isEmpty()) asset.name in matching else asset.name in active.assetNames
    }
}

data class ReleaseDetailUiState(
    val loading: Boolean = true,
    val repo: TrackedRepo? = null,
    /** The repo was untracked or never existed. */
    val notFound: Boolean = false,
    val releases: List<ReleaseItem> = emptyList(),
    val error: String? = null,
    val loadingMore: Boolean = false,
    val canLoadMore: Boolean = false,
    val folder: FolderState = FolderState.READY,
) {
    val canDownload: Boolean get() = folder == FolderState.READY
}

private data class ListState(
    val loading: Boolean = true,
    val releases: List<Release> = emptyList(),
    val error: String? = null,
    val nextPage: Int = 1,
    val endReached: Boolean = false,
    val loadingMore: Boolean = false,
    val notFound: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ReleaseDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: RepoRepository,
    settingsStore: SettingsStore,
    private val downloader: AssetDownloader,
    private val scheduler: DownloadScheduler,
) : ViewModel() {

    private val repoId: Long = savedStateHandle.get<Long>(ARG_REPO_ID) ?: -1L

    private val list = MutableStateFlow(ListState())
    private val downloaded = MutableStateFlow(DownloadedFiles.EMPTY)

    private val repo = repository.trackedRepos
        .map { repos -> repos.firstOrNull { it.id == repoId } }
        .distinctUntilChanged()

    private val folder: StateFlow<FolderState?> = settingsStore.settings
        .map { it.downloadFolderUri }
        .distinctUntilChanged()
        .mapLatest { downloader.folderState(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val jobs: StateFlow<Map<String, DownloadJob>> = scheduler.observeRepo(repoId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val state: StateFlow<ReleaseDetailUiState> = combine(
        repo,
        list,
        downloaded,
        folder.filterNotNull(),
        jobs,
    ) { repo, l, files, folderState, jobMap ->
        val items = if (repo == null) {
            emptyList()
        } else {
            visibleReleases(l.releases, repo.includePrereleases).map { release ->
                ReleaseItem(
                    release = release,
                    matching = release.matchingAssets(repo.assetFilter).mapTo(HashSet()) { it.name },
                    downloaded = files.downloadedNames(release.tag, release.assets),
                    job = jobMap[release.tag],
                )
            }
        }
        ReleaseDetailUiState(
            loading = l.loading,
            repo = repo,
            notFound = l.notFound || (repo == null && !l.loading),
            releases = items,
            error = l.error,
            loadingMore = l.loadingMore,
            canLoadMore = !l.endReached && l.releases.isNotEmpty(),
            folder = folderState,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReleaseDetailUiState())

    private var loadJob: Job? = null

    init {
        loadPage(first = true)
        // Re-read what is on disk when the folder changes or a job moves on (a file finished, a job ended).
        viewModelScope.launch {
            combine(folder.filterNotNull(), jobs.map { jobSignature(it) }.distinctUntilChanged()) { f, _ -> f }
                .collectLatest { refreshDownloaded() }
        }
    }

    fun retry() = loadPage(first = true)

    fun loadMore() {
        val l = list.value
        if (l.loading || l.loadingMore || l.endReached) return
        loadPage(first = false)
    }

    fun download(release: Release, asset: Asset) {
        val repo = state.value.repo ?: return
        if (!state.value.canDownload) return
        scheduler.enqueue(repo, release, listOf(asset))
    }

    fun downloadMatching(release: Release) {
        val repo = state.value.repo ?: return
        if (!state.value.canDownload) return
        scheduler.enqueue(repo, release, release.matchingAssets(repo.assetFilter))
    }

    fun cancel(release: Release) = scheduler.cancel(repoId, release.tag)

    private fun loadPage(first: Boolean) {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            val page = if (first) 1 else list.value.nextPage
            list.update {
                if (first) it.copy(loading = true, error = null) else it.copy(loadingMore = true, error = null)
            }
            val repo = repository.getTracked(repoId)
            if (repo == null) {
                list.update { it.copy(loading = false, loadingMore = false, notFound = true) }
                return@launch
            }
            try {
                val fetched = repository.releases(repo, page)
                list.update {
                    it.copy(
                        loading = false,
                        loadingMore = false,
                        releases = if (first) fetched else it.releases + fetched,
                        nextPage = page + 1,
                        endReached = fetched.isEmpty(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                list.update { it.copy(loading = false, loadingMore = false, error = releaseLoadErrorMessage(e)) }
            }
        }
    }

    private suspend fun refreshDownloaded() {
        val repo = repository.getTracked(repoId) ?: return
        downloaded.value = try {
            downloader.downloadedFiles(repo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DownloadedFiles.EMPTY
        }
    }

    private companion object {
        const val ARG_REPO_ID = "repoId"

        fun jobSignature(jobs: Map<String, DownloadJob>): Map<String, String> = jobs.mapValues { (_, job) ->
            when (val s = job.state) {
                DownloadState.Queued -> "queued"
                is DownloadState.Running -> "running:${s.progress.filesDone}"
                DownloadState.Succeeded -> "succeeded"
                is DownloadState.Failed -> "failed"
            }
        }
    }
}
