package io.github.mclarkelauer.ghreleasesync

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import dagger.hilt.android.AndroidEntryPoint
import io.github.mclarkelauer.ghreleasesync.ui.nav.AppNavGraph
import io.github.mclarkelauer.ghreleasesync.ui.theme.AppTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /** Repo whose releases to open, from a tapped release notification. */
    private val pendingRepoId = mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only on a fresh start: after rotation the back stack already holds the screen.
        if (savedInstanceState == null) pendingRepoId.value = repoIdFrom(intent)
        setContent {
            AppTheme {
                AppNavGraph(
                    openRepoId = pendingRepoId.value,
                    onOpenRepoHandled = { pendingRepoId.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        repoIdFrom(intent)?.let { pendingRepoId.value = it }
    }

    private fun repoIdFrom(intent: Intent?): Long? {
        if (intent == null) return null
        // Reopened from Recents: the task's root intent still carries the notification's extra.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return intent.getLongExtra(EXTRA_REPO_ID, -1L).takeIf { it > 0 }
    }

    companion object {
        const val EXTRA_REPO_ID = "io.github.mclarkelauer.ghreleasesync.extra.REPO_ID"
    }
}
