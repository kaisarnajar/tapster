package com.kaisarnajar.tapster.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.kaisarnajar.tapster.ui.evals.EvalsScreen
import com.kaisarnajar.tapster.ui.history.HistoryScreen
import com.kaisarnajar.tapster.ui.home.HomeScreen
import com.kaisarnajar.tapster.ui.replay.ReplayScreen
import com.kaisarnajar.tapster.ui.settings.SettingsScreen

object Routes {
    const val HOME = "home"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val REPLAY = "replay/{runId}"
    const val EVALS = "evals"
    fun replay(runId: Long) = "replay/$runId"
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab(Routes.HOME, "Tasks", Icons.Outlined.TouchApp),
    Tab(Routes.HISTORY, "History", Icons.Outlined.History),
    Tab(Routes.SETTINGS, "Settings", Icons.Outlined.Settings)
)

@Composable
fun TapsterNavHost() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    Scaffold(
        bottomBar = {
            if (route in tabs.map { it.route }) {
                NavigationBar {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(Routes.HOME) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        NavHost(nav, startDestination = Routes.HOME, modifier = Modifier.padding(padding)) {
            composable(Routes.HOME) {
                HomeScreen(
                    onOpenRun = { nav.navigate(Routes.replay(it)) },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } }
                )
            }
            composable(Routes.HISTORY) {
                HistoryScreen(onOpenRun = { nav.navigate(Routes.replay(it)) }, onOpenEvals = { nav.navigate(Routes.EVALS) })
            }
            composable(Routes.EVALS) { EvalsScreen(onBack = { nav.popBackStack() }, onOpenRun = { nav.navigate(Routes.replay(it)) }) }
            composable(Routes.SETTINGS) { SettingsScreen() }
            composable(Routes.REPLAY, arguments = listOf(navArgument("runId") { type = NavType.LongType })) {
                ReplayScreen(onBack = { nav.popBackStack() })
            }
        }
    }
}
