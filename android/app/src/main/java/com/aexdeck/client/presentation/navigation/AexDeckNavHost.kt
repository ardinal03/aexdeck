package com.aexdeck.client.presentation.navigation

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.aexdeck.client.domain.model.ConnectionState
import com.aexdeck.client.domain.model.HostExtensionsState
import com.aexdeck.client.presentation.apps.AppsScreen
import com.aexdeck.client.presentation.audio.AudioScreen
import com.aexdeck.client.presentation.dashboard.DashboardScreen
import com.aexdeck.client.presentation.display.DisplayScreen
import com.aexdeck.client.presentation.pairing.PairingScreen
import com.aexdeck.client.presentation.power.PowerScreen
import com.aexdeck.client.presentation.quickfocus.QuickFocusScreen
import com.aexdeck.client.presentation.session.AppSessionViewModel
import com.aexdeck.client.presentation.web.WebLinksScreen
import kotlinx.serialization.Serializable

@Serializable
data class PairingRoute(val manageMode: Boolean = false)

@Serializable
data object DashboardRoute

@Serializable
data object DisplayRoute

@Serializable
data object AppsRoute

@Serializable
data object AudioRoute

@Serializable
data object WebLinksRoute

@Serializable
data class PowerRoute(val focusDeviceId: String? = null)

@Serializable
data object QuickFocusRoute

@Composable
fun AexDeckNavHost(
  sessionViewModel: AppSessionViewModel,
  windowWidthSizeClass: WindowWidthSizeClass,
) {
  val navController = rememberNavController()
  val connectionState by sessionViewModel.connectionState.collectAsStateWithLifecycle()
  val extensionsState by sessionViewModel.extensionsState.collectAsStateWithLifecycle()
  val reconnectingState by sessionViewModel.reconnectingState.collectAsStateWithLifecycle()
  val backStackEntry by navController.currentBackStackEntryAsState()

  // Auto-pop extension sub-screens back to DashboardRoute if their backing extension is disabled on host.
  LaunchedEffect(connectionState, extensionsState, backStackEntry) {
    val destination = backStackEntry?.destination
    val shouldPopForDisabledExtension = connectionState is ConnectionState.Connected &&
      extensionsState.synced &&
      destination != null &&
      (
        (destination.hasRoute<QuickFocusRoute>() && !extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_QUICK_FOCUS)) ||
          (destination.hasRoute<DisplayRoute>() && !extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_DISPLAY)) ||
          (
            destination.hasRoute<PowerRoute>() &&
              !extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_POWER) &&
              !extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_BATTERY)
            ) ||
          (destination.hasRoute<WebLinksRoute>() && !extensionsState.isExtensionEnabled(HostExtensionsState.EXTENSION_WEB))
        )
    if (shouldPopForDisabledExtension) {
      if (!navController.popBackStack(DashboardRoute, inclusive = false)) {
        navController.navigate(DashboardRoute) {
          popUpTo(0) { inclusive = true }
          launchSingleTop = true
        }
      }
    }
  }

  // Auto-return to PairingScreen whenever an active session disconnects or errors.
  LaunchedEffect(connectionState, backStackEntry) {
    if (connectionState is ConnectionState.Disconnected || connectionState is ConnectionState.Error) {
      val onSessionScreen = backStackEntry?.destination?.hasRoute<DashboardRoute>() == true ||
        backStackEntry?.destination?.hasRoute<DisplayRoute>() == true ||
        backStackEntry?.destination?.hasRoute<AppsRoute>() == true ||
        backStackEntry?.destination?.hasRoute<AudioRoute>() == true ||
        backStackEntry?.destination?.hasRoute<WebLinksRoute>() == true ||
        backStackEntry?.destination?.hasRoute<PowerRoute>() == true ||
        backStackEntry?.destination?.hasRoute<QuickFocusRoute>() == true
      if (onSessionScreen) {
        navController.navigate(PairingRoute(manageMode = false)) {
          popUpTo(0) { inclusive = true }
          launchSingleTop = true
        }
      }
    }
  }

  val startDestination: Any = remember {
    if (sessionViewModel.connectionState.value is ConnectionState.Connected) {
      DashboardRoute
    } else {
      PairingRoute(manageMode = false)
    }
  }

  NavHost(
    navController = navController,
    startDestination = startDestination,
    enterTransition = { fadeIn() },
    exitTransition = { fadeOut() },
  ) {
    composable<PairingRoute> { entry ->
      val args = entry.toRoute<PairingRoute>()
      PairingScreen(
        manageMode = args.manageMode,
        windowWidthSizeClass = windowWidthSizeClass,
        onNavigateToDashboard = {
          navController.navigate(DashboardRoute) {
            popUpTo(0) { inclusive = true }
            launchSingleTop = true
          }
        },
        onNavigateBack = {
          if (sessionViewModel.connectionState.value is ConnectionState.Connected) {
            if (navController.currentBackStackEntry?.destination?.hasRoute<PairingRoute>() == true) {
              if (!navController.popBackStack()) {
                navController.navigate(DashboardRoute) {
                  popUpTo(0) { inclusive = true }
                  launchSingleTop = true
                }
              }
            }
          } else if (args.manageMode) {
            navController.navigate(PairingRoute(manageMode = false)) {
              popUpTo(0) { inclusive = true }
              launchSingleTop = true
            }
          }
        },
        onManualDisconnect = sessionViewModel::markManualDisconnect,
        reconnectingState = reconnectingState,
        onCancelReconnect = sessionViewModel::cancelReconnect,
      )
    }

    composable<DashboardRoute> {
      DashboardScreen(
        windowWidthSizeClass = windowWidthSizeClass,
        onOpenPairingManage = {
          navController.navigate(PairingRoute(manageMode = true)) {
            launchSingleTop = true
          }
        },
        onOpenPower = { focusDeviceId ->
          navController.navigate(PowerRoute(focusDeviceId = focusDeviceId)) {
            launchSingleTop = true
          }
        },
        onOpenDisplay = {
          navController.navigate(DisplayRoute) {
            launchSingleTop = true
          }
        },
        onOpenApps = {
          navController.navigate(AppsRoute) {
            launchSingleTop = true
          }
        },
        onOpenAudio = {
          navController.navigate(AudioRoute) {
            launchSingleTop = true
          }
        },
        onOpenWebLinks = {
          navController.navigate(WebLinksRoute) {
            launchSingleTop = true
          }
        },
        onOpenQuickFocus = {
          navController.navigate(QuickFocusRoute) {
            launchSingleTop = true
          }
        },
        onManualDisconnect = sessionViewModel::markManualDisconnect,
      )
    }

    composable<DisplayRoute> {
      DisplayScreen(
        windowWidthSizeClass = windowWidthSizeClass,
        onNavigateBack = {
          if (navController.currentBackStackEntry?.destination?.hasRoute<DisplayRoute>() == true) {
            navController.popBackStack()
          }
        },
      )
    }

    composable<AppsRoute> {
      AppsScreen(
        windowWidthSizeClass = windowWidthSizeClass,
        onNavigateBack = {
          if (navController.currentBackStackEntry?.destination?.hasRoute<AppsRoute>() == true) {
            navController.popBackStack()
          }
        },
      )
    }

    composable<AudioRoute> {
      AudioScreen(
        windowWidthSizeClass = windowWidthSizeClass,
        onNavigateBack = {
          if (navController.currentBackStackEntry?.destination?.hasRoute<AudioRoute>() == true) {
            navController.popBackStack()
          }
        },
      )
    }

    composable<WebLinksRoute> {
      WebLinksScreen(
        windowWidthSizeClass = windowWidthSizeClass,
        onNavigateBack = {
          if (navController.currentBackStackEntry?.destination?.hasRoute<WebLinksRoute>() == true) {
            navController.popBackStack()
          }
        },
      )
    }

    composable<PowerRoute> { entry ->
      val args = entry.toRoute<PowerRoute>()
      PowerScreen(
        windowWidthSizeClass = windowWidthSizeClass,
        focusDeviceId = args.focusDeviceId,
        onNavigateBack = {
          if (navController.currentBackStackEntry?.destination?.hasRoute<PowerRoute>() == true) {
            navController.popBackStack()
          }
        },
      )
    }

    composable<QuickFocusRoute> {
      QuickFocusScreen(
        windowWidthSizeClass = windowWidthSizeClass,
        onNavigateBack = {
          if (navController.currentBackStackEntry?.destination?.hasRoute<QuickFocusRoute>() == true) {
            navController.popBackStack()
          }
        },
      )
    }
  }
}
