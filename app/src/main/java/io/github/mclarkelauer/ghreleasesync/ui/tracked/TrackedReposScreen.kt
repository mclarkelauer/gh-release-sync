package io.github.mclarkelauer.ghreleasesync.ui.tracked

import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mclarkelauer.ghreleasesync.domain.model.TrackedRepo
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackedReposScreen(
    onOpenRepo: (Long) -> Unit,
    viewModel: TrackedReposViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Store ids, not repos, so the sheet and dialog always show the latest data and survive rotation.
    var settingsRepoId by rememberSaveable { mutableStateOf<Long?>(null) }
    var untrackRepoId by rememberSaveable { mutableStateOf<Long?>(null) }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Tracked") },
            actions = {
                if (state.checking) {
                    CircularProgressIndicator(
                        Modifier.padding(horizontal = 12.dp).size(24.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    IconButton(onClick = viewModel::checkNow, enabled = state.repos.isNotEmpty()) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Check now")
                    }
                }
            },
            // The app's outer Scaffold already pads for the status bar.
            windowInsets = WindowInsets(0, 0, 0, 0),
        )
        NotificationPermissionBanner()

        when {
            state.loading ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

            state.repos.isEmpty() ->
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "No tracked repositories yet. Open the Search tab to find a repository and track it.",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

            else ->
                LazyColumn(Modifier.fillMaxSize()) {
                    items(state.repos, key = { it.id }) { repo ->
                        TrackedRepoRow(
                            repo = repo,
                            onOpen = { onOpenRepo(repo.id) },
                            onSettings = { settingsRepoId = repo.id },
                            onUntrack = { untrackRepoId = repo.id },
                        )
                        HorizontalDivider()
                    }
                }
        }
    }

    state.repos.firstOrNull { it.id == settingsRepoId }?.let { repo ->
        RepoSettingsSheet(
            repo = repo,
            onDismiss = { settingsRepoId = null },
            onSave = {
                viewModel.save(it)
                settingsRepoId = null
            },
        )
    }

    state.repos.firstOrNull { it.id == untrackRepoId }?.let { repo ->
        AlertDialog(
            onDismissRequest = { untrackRepoId = null },
            title = { Text("Untrack ${repo.fullName}?") },
            text = { Text("It will no longer be checked for new releases. Files already downloaded are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.untrack(repo)
                    untrackRepoId = null
                }) { Text("Untrack") }
            },
            dismissButton = {
                TextButton(onClick = { untrackRepoId = null }) { Text("Cancel") }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackedRepoRow(
    repo: TrackedRepo,
    onOpen: () -> Unit,
    onSettings: () -> Unit,
    onUntrack: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.combinedClickable(
            onClick = onOpen,
            onLongClick = onSettings,
            onLongClickLabel = "Repository settings",
        ),
        headlineContent = { Text(repo.fullName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(repo.lastSeenTag?.let { "Latest: $it" } ?: "Not checked yet")
                repo.lastCheckedAt?.let {
                    Text(
                        "Checked ${relativeTime(it)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More options for ${repo.fullName}")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Settings") },
                        leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onSettings()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Untrack") },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onUntrack()
                        },
                    )
                }
            }
        },
    )
}

private fun relativeTime(instant: Instant): String =
    DateUtils.getRelativeTimeSpanString(
        instant.toEpochMilli(),
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()
