package io.github.mclarkelauer.ghreleasesync.ui.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.mclarkelauer.ghreleasesync.ui.release.ReleaseDetailScreen
import io.github.mclarkelauer.ghreleasesync.ui.search.SearchScreen
import io.github.mclarkelauer.ghreleasesync.ui.settings.SettingsScreen
import io.github.mclarkelauer.ghreleasesync.ui.tracked.TrackedReposScreen

object Routes {
    const val TRACKED = "tracked"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val RELEASE = "release/{repoId}"
    fun release(repoId: Long) = "release/$repoId"
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.TRACKED, "Tracked", Icons.Filled.List),
    Tab(Routes.SEARCH, "Search", Icons.Filled.Search),
    Tab(Routes.SETTINGS, "Settings", Icons.Filled.Settings),
)

/**
 * Navigation contract shared by all features. Each screen lives in its own ui/<feature>
 * package and owns its ViewModel; only this file wires them together.
 */
@Composable
fun AppNavGraph(
    /** Repo to open on its release screen (from a notification), or null. */
    openRepoId: Long? = null,
    onOpenRepoHandled: () -> Unit = {},
    /** Text shared into the app, to show in Search, or null. The Search screen calls the handler once it takes it. */
    sharedSearchText: String? = null,
    onSharedSearchTextHandled: () -> Unit = {},
) {
    val nav = rememberNavController()
    val current by nav.currentBackStackEntryAsState()
    LaunchedEffect(openRepoId) {
        if (openRepoId != null) {
            // Single-top by hand: launchSingleTop matches on the route pattern, so it would also reuse
            // the open release screen (and its ViewModel) when it shows a different repo.
            val top = nav.currentBackStackEntry
            val showing = top?.destination?.route == Routes.RELEASE && top?.arguments?.getLong("repoId") == openRepoId
            if (!showing) nav.navigate(Routes.release(openRepoId))
            onOpenRepoHandled()
        }
    }
    LaunchedEffect(sharedSearchText) {
        if (sharedSearchText != null && nav.currentBackStackEntry?.destination?.route != Routes.SEARCH) {
            nav.navigateToTab(Routes.SEARCH)
        }
    }
    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = current?.destination?.route == tab.route,
                        onClick = { nav.navigateToTab(tab.route) },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Routes.TRACKED, modifier = Modifier.padding(padding)) {
            composable(Routes.TRACKED) {
                TrackedReposScreen(onOpenRepo = { id -> nav.navigate(Routes.release(id)) })
            }
            composable(Routes.SEARCH) {
                SearchScreen(sharedText = sharedSearchText, onSharedTextHandled = onSharedSearchTextHandled)
            }
            composable(Routes.SETTINGS) { SettingsScreen() }
            composable(
                Routes.RELEASE,
                arguments = listOf(navArgument("repoId") { type = NavType.LongType }),
            ) { ReleaseDetailScreen(onBack = { nav.popBackStack() }) }
        }
    }
}

private fun NavHostController.navigateToTab(route: String) {
    navigate(route) {
        popUpTo(Routes.TRACKED) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
