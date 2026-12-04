package io.github.mclarkelauer.ghreleasesync

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import dagger.hilt.android.AndroidEntryPoint
import io.github.mclarkelauer.ghreleasesync.ui.nav.AppNavGraph
import io.github.mclarkelauer.ghreleasesync.ui.search.searchQueryForSharedText
import io.github.mclarkelauer.ghreleasesync.ui.theme.AppTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /** Repo whose releases to open, from a tapped release notification. */
    private val pendingRepoId = mutableStateOf<Long?>(null)

    /** Search text from a share (ACTION_SEND), such as a link to a repository. */
    private val pendingSharedText = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only on a fresh start: after rotation the back stack already holds the screen.
        if (savedInstanceState == null) {
            pendingRepoId.value = repoIdFrom(intent)
            pendingSharedText.value = sharedTextFrom(intent)
        }
        setContent {
            AppTheme {
                AppNavGraph(
                    openRepoId = pendingRepoId.value,
                    onOpenRepoHandled = { pendingRepoId.value = null },
                    sharedSearchText = pendingSharedText.value,
                    onSharedSearchTextHandled = { pendingSharedText.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        repoIdFrom(intent)?.let { pendingRepoId.value = it }
        sharedTextFrom(intent)?.let { pendingSharedText.value = it }
    }

    private fun repoIdFrom(intent: Intent?): Long? {
        if (intent == null || launchedFromHistory(intent)) return null
        return intent.getLongExtra(EXTRA_REPO_ID, -1L).takeIf { it > 0 }
    }

    private fun sharedTextFrom(intent: Intent?): String? {
        if (intent == null || launchedFromHistory(intent)) return null
        if (intent.action != Intent.ACTION_SEND) return null
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (text.isNullOrBlank()) return null
        return searchQueryForSharedText(text)
    }

    // Reopened from Recents: the task's root intent still carries the original extras.
    private fun launchedFromHistory(intent: Intent): Boolean =
        intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0

    companion object {
        const val EXTRA_REPO_ID = "io.github.mclarkelauer.ghreleasesync.extra.REPO_ID"
    }
}
