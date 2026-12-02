package com.ubuntucontrolpanel.app.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ubuntucontrolpanel.core.designsystem.theme.*
import com.ubuntucontrolpanel.feature.applications.ApplicationsScreen
import com.ubuntucontrolpanel.feature.applications.ApplicationsViewModel
import com.ubuntucontrolpanel.feature.browser.BrowserScreen
import com.ubuntucontrolpanel.feature.browser.BrowserViewModel
import com.ubuntucontrolpanel.feature.dashboard.DashboardScreen
import com.ubuntucontrolpanel.feature.dashboard.DashboardViewModel
import com.ubuntucontrolpanel.feature.media.MediaScreen
import com.ubuntucontrolpanel.feature.media.MediaViewModel
import com.ubuntucontrolpanel.feature.settings.PairingScreen
import com.ubuntucontrolpanel.feature.settings.PairingViewModel

object Dest {
    const val PAIRING = "pairing"
    const val DASHBOARD = "dashboard"
    const val BROWSER = "browser"
    const val APPLICATIONS = "applications"
    const val MEDIA = "media"
}

data class NavItem(
    val route: String,
    val title: String,
    val iconText: String
)

val mainNavItems = listOf(
    NavItem(Dest.DASHBOARD, "Dashboard", "📊"),
    NavItem(Dest.BROWSER, "Browser", "🌐"),
    NavItem(Dest.APPLICATIONS, "Apps", "🚀"),
    NavItem(Dest.MEDIA, "Media", "🎵"),
    NavItem(Dest.PAIRING, "Settings", "⚙️")
)

@Composable
fun AppNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    startDestination: String = Dest.PAIRING
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    Scaffold(
        bottomBar = {
            if (currentRoute != null && currentRoute != Dest.PAIRING) {
                NavigationBar(
                    containerColor = DarkSurface,
                    contentColor = TextPrimary
                ) {
                    mainNavItems.forEach { item ->
                        val selected = currentRoute == item.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(item.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Text(item.iconText, fontSize = 20.sp)
                            },
                            label = {
                                Text(
                                    item.title,
                                    color = if (selected) AccentCyan else TextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = DarkSurfaceVariant
                            )
                        )
                    }
                }
            }
        },
        containerColor = DarkBackground
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = modifier.padding(innerPadding)
        ) {
            composable(Dest.PAIRING) {
                val viewModel: PairingViewModel = hiltViewModel()
                PairingScreen(
                    viewModel = viewModel,
                    onNavigateToDashboard = {
                        navController.navigate(Dest.DASHBOARD) {
                            popUpTo(Dest.PAIRING) { inclusive = true }
                        }
                    }
                )
            }

            composable(Dest.DASHBOARD) {
                val viewModel: DashboardViewModel = hiltViewModel()
                DashboardScreen(
                    viewModel = viewModel,
                    onNavigateToSettings = {
                        navController.navigate(Dest.PAIRING)
                    }
                )
            }

            composable(Dest.BROWSER) {
                val viewModel: BrowserViewModel = hiltViewModel()
                BrowserScreen(
                    viewModel = viewModel,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Dest.APPLICATIONS) {
                val viewModel: ApplicationsViewModel = hiltViewModel()
                ApplicationsScreen(
                    viewModel = viewModel,
                    onNavigateBack = { navController.popBackStack() }
                )
            }

            composable(Dest.MEDIA) {
                val viewModel: MediaViewModel = hiltViewModel()
                MediaScreen(
                    viewModel = viewModel,
                    onNavigateBack = { navController.popBackStack() }
                )
            }
        }
    }
}
