package io.github.mclarkelauer.ghreleasesync.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mclarkelauer.ghreleasesync.domain.model.RepoSummary

@Composable
fun SearchScreen(
    /** Text shared into the app, to fill in and search; null when there is none. */
    sharedText: String? = null,
    onSharedTextHandled: () -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    LaunchedEffect(sharedText) {
        if (sharedText != null) {
            viewModel.onSharedText(sharedText)
            onSharedTextHandled()
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = viewModel::onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("Search, or paste a repo URL or owner/name") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.onQueryChange("") }) {
                        Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                viewModel.onSubmit()
                focusManager.clearFocus()
            }),
        )

        if (state.loading && state.results.isNotEmpty()) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        val direct = state.directMatch
        when {
            direct != null ->
                DirectMatchList(
                    state = state,
                    direct = direct,
                    onTrack = viewModel::track,
                    onRetryLookup = viewModel::retryLookup,
                    onRetrySearch = viewModel::retrySearch,
                )

            state.error != null && state.results.isEmpty() ->
                ErrorState(message = state.error.orEmpty(), onRetry = viewModel::retry)

            state.loading && state.results.isEmpty() ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

            query.isBlank() ->
                MessageState(
                    "Search GitHub by name or keyword, or paste a repository URL or owner/name. " +
                        "Then track a repository to follow its releases.",
                )

            state.searchedQuery != null && state.results.isEmpty() ->
                MessageState("No repositories found for \"${state.searchedQuery}\".")

            else -> {
                state.error?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(state.results, key = { it.summary.key() }) { item ->
                        SearchResultRow(item = item, onTrack = { viewModel.track(item.summary) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

/** The repository the query names, on top, then (for plain "owner/name" text) the keyword results. */
@Composable
private fun DirectMatchList(
    state: SearchUiState,
    direct: DirectMatchItem,
    onTrack: (RepoSummary) -> Unit,
    onRetryLookup: () -> Unit,
    onRetrySearch: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        state.error?.let { error ->
            item(key = "error") {
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        item(key = "direct-header") { SectionHeader("Direct match") }
        item(key = "direct") {
            DirectMatchRow(direct = direct, onTrack = onTrack, onRetry = onRetryLookup)
            HorizontalDivider()
        }
        if (state.showsSearchResults) {
            item(key = "results-header") { SectionHeader("Search results") }
            when {
                state.loading && state.results.isEmpty() -> item(key = "results-loading") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                state.error != null && state.results.isEmpty() -> item(key = "results-failed") {
                    // The error text is shown at the top of the list.
                    TextButton(onClick = onRetrySearch, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text("Retry search")
                    }
                }

                state.searchedQuery != null && state.results.isEmpty() ->
                    item(key = "results-empty") {
                        Text(
                            "No other repositories found for \"${state.searchedQuery}\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }

                else -> items(state.results, key = { it.summary.key() }) { item ->
                    SearchResultRow(item = item, onTrack = { onTrack(item.summary) })
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun DirectMatchRow(direct: DirectMatchItem, onTrack: (RepoSummary) -> Unit, onRetry: () -> Unit) {
    val result = direct.result
    if (result != null) {
        SearchResultRow(item = result, onTrack = { onTrack(result.summary) })
        return
    }
    ListItem(
        headlineContent = {
            Text(direct.ref.fullName, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            when {
                direct.loading -> Text("Looking up\u2026")
                direct.error != null -> Text(direct.error, color = MaterialTheme.colorScheme.error)
                direct.notFound -> Text("Repository not found")
            }
        },
        trailingContent = {
            when {
                direct.loading -> CircularProgressIndicator(Modifier.size(24.dp))
                direct.error != null -> TextButton(onClick = onRetry) { Text("Retry") }
            }
        },
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun SearchResultRow(item: SearchResultItem, onTrack: () -> Unit) {
    val repo: RepoSummary = item.summary
    ListItem(
        headlineContent = {
            Text("${repo.owner}/${repo.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Column {
                repo.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Star,
                        contentDescription = "Stars",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(formatStars(repo.stars), style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        trailingContent = {
            if (item.tracked) {
                FilledTonalButton(onClick = {}, enabled = false) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Tracked")
                }
            } else {
                FilledTonalButton(onClick = onTrack) { Text("Track") }
            }
        },
    )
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
        Button(onClick = onRetry) { Text("Retry") }
    }
}
