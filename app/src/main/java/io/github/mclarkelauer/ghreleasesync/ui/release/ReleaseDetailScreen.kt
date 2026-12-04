package io.github.mclarkelauer.ghreleasesync.ui.release

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mclarkelauer.ghreleasesync.domain.model.Asset
import io.github.mclarkelauer.ghreleasesync.domain.model.Release
import io.github.mclarkelauer.ghreleasesync.download.DownloadState
import io.github.mclarkelauer.ghreleasesync.download.FolderState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReleaseDetailScreen(
    onBack: () -> Unit,
    viewModel: ReleaseDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text(
                    state.repo?.fullName ?: "Releases",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            // The app's outer Scaffold already pads for the status bar.
            windowInsets = WindowInsets(0, 0, 0, 0),
        )

        if (state.folder != FolderState.READY && !state.notFound) {
            FolderBanner(state.folder)
        }

        when {
            state.notFound ->
                MessageState("This repository is no longer tracked.")

            state.loading && state.releases.isEmpty() ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

            state.error != null && state.releases.isEmpty() ->
                ErrorState(message = state.error.orEmpty(), onRetry = viewModel::retry)

            state.releases.isEmpty() ->
                MessageState(
                    if (state.repo?.includePrereleases == false) {
                        "No releases yet. Pre-releases are hidden; turn them on in the repository's settings."
                    } else {
                        "This repository has no releases yet."
                    },
                )

            else ->
                LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(16.dp),
                ) {
                    items(state.releases, key = { it.release.tag }) { item ->
                        ReleaseCard(
                            item = item,
                            canDownload = state.canDownload,
                            onDownloadAsset = { viewModel.download(item.release, it) },
                            onDownloadMatching = { viewModel.downloadMatching(item.release) },
                            onCancel = { viewModel.cancel(item.release) },
                        )
                    }
                    item(key = "footer") {
                        ListFooter(
                            error = state.error,
                            loadingMore = state.loadingMore,
                            canLoadMore = state.canLoadMore,
                            onLoadMore = viewModel::loadMore,
                        )
                    }
                }
        }
    }
}

@Composable
private fun FolderBanner(folder: FolderState) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                if (folder == FolderState.ACCESS_LOST) {
                    "The app lost access to the download folder. Choose it again in Settings to download files."
                } else {
                    "No download folder is set. Choose one in Settings to download files."
                },
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ReleaseCard(
    item: ReleaseItem,
    canDownload: Boolean,
    onDownloadAsset: (Asset) -> Unit,
    onDownloadMatching: () -> Unit,
    onCancel: () -> Unit,
) {
    val release = item.release
    var notesOpen by rememberSaveable(release.tag) { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReleaseHeader(release)

            item.job?.let { JobStatus(it.state, onCancel) }

            if (!release.notes.isNullOrBlank()) {
                TextButton(
                    onClick = { notesOpen = !notesOpen },
                    contentPadding = PaddingValues(0.dp),
                ) { Text(if (notesOpen) "Hide release notes" else "Show release notes") }
                if (notesOpen) {
                    SelectionContainer {
                        Text(release.notes.orEmpty().trim(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            if (release.assets.isEmpty()) {
                Text(
                    "No files attached to this release.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                release.assets.forEach { asset ->
                    AssetRow(
                        asset = asset,
                        matching = asset.name in item.matching,
                        downloaded = asset.name in item.downloaded,
                        downloading = item.isDownloading(asset),
                        enabled = canDownload && !item.busy,
                        onDownload = { onDownloadAsset(asset) },
                    )
                }
            }

            if (item.matching.isNotEmpty()) {
                Button(
                    onClick = onDownloadMatching,
                    enabled = canDownload && !item.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Download matching (${item.matching.size})")
                }
            }
        }
    }
}

@Composable
private fun ReleaseHeader(release: Release) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                release.tag,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (release.isPrerelease) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        "Pre-release",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        release.name?.takeIf { it.isNotBlank() && it != release.tag }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        release.publishedAt?.let {
            Text(
                "Published ${formatDate(it)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun JobStatus(state: DownloadState, onCancel: () -> Unit) {
    when (state) {
        DownloadState.Queued -> Row(verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text("Waiting", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onCancel) { Text("Cancel") }
        }

        is DownloadState.Running -> Column {
            val p = state.progress
            Row(verticalAlignment = Alignment.CenterVertically) {
                val fraction = p.fraction
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.weight(1f))
                } else {
                    LinearProgressIndicator(Modifier.weight(1f))
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
            Text(
                buildString {
                    p.currentFile?.let { append(it).append(" · ") }
                    append(formatBytes(p.bytesDone))
                    if (p.bytesTotal > 0) append(" of ").append(formatBytes(p.bytesTotal))
                },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        DownloadState.Succeeded -> Text(
            "Download complete.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
        )

        is DownloadState.Failed -> Text(
            state.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun AssetRow(
    asset: Asset,
    matching: Boolean,
    downloaded: Boolean,
    downloading: Boolean,
    enabled: Boolean,
    onDownload: () -> Unit,
) {
    val highlight = if (matching) {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    } else {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    }
    Card(colors = highlight, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    asset.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (matching) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (matching) "${formatBytes(asset.sizeBytes)} · matches filter" else formatBytes(asset.sizeBytes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                downloading -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }

                downloaded -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Downloaded", style = MaterialTheme.typography.labelMedium)
                }

                else -> IconButton(onClick = onDownload, enabled = enabled) {
                    Icon(Icons.Filled.Download, contentDescription = "Download ${asset.name}")
                }
            }
        }
    }
}

@Composable
private fun ListFooter(error: String?, loadingMore: Boolean, canLoadMore: Boolean, onLoadMore: () -> Unit) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        error?.let {
            Text(
                it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
        when {
            loadingMore -> CircularProgressIndicator(Modifier.size(24.dp))
            canLoadMore -> OutlinedButton(onClick = onLoadMore) { Text("Load more") }
        }
    }
}

@Composable
private fun MessageState(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ErrorState(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            message,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.padding(8.dp))
        FilledTonalButton(onClick = onRetry) { Text("Retry") }
    }
}
