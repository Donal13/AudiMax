package com.donnydon.audimax.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.donnydon.audimax.AppContainer
import com.donnydon.audimax.ui.components.MiniPlayer
import com.donnydon.audimax.ui.screens.BookScreen
import com.donnydon.audimax.ui.screens.BookmarksScreen
import com.donnydon.audimax.ui.screens.EditBookScreen
import com.donnydon.audimax.ui.screens.GroupScreen
import com.donnydon.audimax.ui.screens.HistoryScreen
import com.donnydon.audimax.ui.screens.LibraryScreen
import com.donnydon.audimax.ui.screens.PlayerScreen
import com.donnydon.audimax.ui.screens.SettingsScreen
import kotlinx.coroutines.flow.MutableStateFlow

val LocalContainer = staticCompositionLocalOf<AppContainer> { error("No container") }
val LocalNav = staticCompositionLocalOf<NavHostController> { error("No navigation") }
val LocalSnackbar = staticCompositionLocalOf<SnackbarHostState> { error("No snackbar") }

enum class GroupKind { AUTHOR, SERIES, NARRATOR, SHELF }

object Routes {
    const val LIBRARY = "library"
    const val BOOKMARKS = "bookmarks"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val PLAYER = "player"
    const val BOOK = "book/{id}"
    const val EDIT = "edit/{id}"
    const val GROUP = "group/{kind}?name={name}"

    fun book(id: Long) = "book/$id"
    fun edit(id: Long) = "edit/$id"
    fun group(kind: GroupKind, name: String) = "group/${kind.name}?name=${android.net.Uri.encode(name)}"
}

private class Tab(val route: String, val label: String, val icon: ImageVector, val selected: ImageVector)

private val tabs = listOf(
    Tab(Routes.LIBRARY, "Library", Icons.AutoMirrored.Outlined.LibraryBooks, Icons.AutoMirrored.Filled.LibraryBooks),
    Tab(Routes.BOOKMARKS, "Bookmarks", Icons.Outlined.Bookmarks, Icons.Filled.Bookmarks),
    Tab(Routes.HISTORY, "History", Icons.Outlined.History, Icons.Filled.History),
    Tab(Routes.SETTINGS, "Settings", Icons.Outlined.Settings, Icons.Filled.Settings),
)

@UnstableApi
@Composable
fun AppUi(container: AppContainer, openPlayer: MutableStateFlow<Boolean>) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    CompositionLocalProvider(LocalContainer provides container, LocalNav provides nav, LocalSnackbar provides snackbar) {
        val wantsPlayer by openPlayer.collectAsStateWithLifecycle()
        LaunchedEffect(wantsPlayer) {
            if (wantsPlayer) {
                openPlayer.value = false
                nav.navigate(Routes.PLAYER) { launchSingleTop = true }
            }
        }
        val entry by nav.currentBackStackEntryAsState()
        val route = entry?.destination?.route

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (route != Routes.PLAYER) {
                    Column {
                        MiniPlayer(onOpen = { nav.navigate(Routes.PLAYER) { launchSingleTop = true } })
                        if (tabs.any { it.route == route }) TabBar(route, nav)
                        else Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                    }
                }
            },
        ) { padding ->
            NavHost(
                navController = nav,
                startDestination = Routes.LIBRARY,
                modifier = Modifier.padding(padding),
                enterTransition = { fadeIn(tween(200)) },
                exitTransition = { fadeOut(tween(200)) },
            ) {
                val id = listOf(navArgument("id") { type = NavType.LongType })
                composable(Routes.LIBRARY) { LibraryScreen() }
                composable(Routes.BOOKMARKS) { BookmarksScreen() }
                composable(Routes.HISTORY) { HistoryScreen() }
                composable(Routes.SETTINGS) { SettingsScreen() }
                composable(Routes.BOOK, id) { BookScreen(it.arguments!!.getLong("id")) }
                composable(Routes.EDIT, id) { EditBookScreen(it.arguments!!.getLong("id")) }
                composable(
                    Routes.GROUP,
                    listOf(
                        navArgument("kind") { type = NavType.StringType },
                        navArgument("name") { type = NavType.StringType; defaultValue = "" },
                    ),
                ) {
                    GroupScreen(GroupKind.valueOf(it.arguments!!.getString("kind")!!), it.arguments!!.getString("name").orEmpty())
                }
                composable(
                    Routes.PLAYER,
                    enterTransition = { slideInVertically(tween(300)) { it } },
                    exitTransition = { fadeOut(tween(150)) },
                    popEnterTransition = { fadeIn(tween(150)) },
                    popExitTransition = { slideOutVertically(tween(300)) { it } },
                ) { PlayerScreen() }
            }
        }
    }
}

@Composable
private fun TabBar(route: String?, nav: NavHostController) {
    NavigationBar {
        tabs.forEach { tab ->
            val selected = route == tab.route
            NavigationBarItem(
                selected = selected,
                onClick = {
                    nav.navigate(tab.route) {
                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
                icon = { Icon(if (selected) tab.selected else tab.icon, null) },
                label = { Text(tab.label, maxLines = 1) },
            )
        }
    }
}

/** Asks once for the notification permission, when there is first something to play. */
@UnstableApi
@Composable
fun AskForNotifications() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val container = LocalContainer.current
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(settings.loaded, settings.askedNotificationPermission) {
        if (settings.loaded && !settings.askedNotificationPermission) {
            // Saving restarts this effect, so it has to come last.
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            container.settings.setAskedNotificationPermission()
        }
    }
}
