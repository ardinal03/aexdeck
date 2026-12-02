package com.ubuntucontrolpanel.app.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.ubuntucontrolpanel.core.designsystem.theme.DarkBackground
import com.ubuntucontrolpanel.feature.control.ControlScreen
import com.ubuntucontrolpanel.feature.control.ControlViewModel
import com.ubuntucontrolpanel.feature.settings.PairingScreen
import com.ubuntucontrolpanel.feature.settings.PairingViewModel

object Dest {
    const val CONTROL = "control"
    const val PAIRING = "pairing"
}

@Composable
fun AppNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    startDestination: String = Dest.CONTROL
) {
    Scaffold(
        containerColor = DarkBackground
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = modifier.padding(innerPadding)
        ) {
            composable(Dest.CONTROL) {
                val viewModel: ControlViewModel = hiltViewModel()
                ControlScreen(viewModel = viewModel)
            }

            composable(Dest.PAIRING) {
                val viewModel: PairingViewModel = hiltViewModel()
                PairingScreen(
                    viewModel = viewModel,
                    onNavigateToDashboard = {
                        navController.navigate(Dest.CONTROL) {
                            popUpTo(Dest.PAIRING) { inclusive = true }
                        }
                    }
                )
            }
        }
    }
}
