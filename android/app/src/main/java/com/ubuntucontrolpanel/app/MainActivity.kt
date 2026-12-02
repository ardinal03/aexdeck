package com.ubuntucontrolpanel.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.ubuntucontrolpanel.app.navigation.AppNavHost
import com.ubuntucontrolpanel.core.designsystem.theme.DarkBackground
import com.ubuntucontrolpanel.core.designsystem.theme.UbuntuControlPanelTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            UbuntuControlPanelTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = DarkBackground
                ) {
                    AppNavHost()
                }
            }
        }
    }
}
