package com.mindisle.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mindisle.app.ui.RootScreen
import com.mindisle.app.ui.theme.MindIsleTheme
import com.mindisle.app.vm.AppViewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: AppViewModel = viewModel()
            val root by vm.root.collectAsState()
            MindIsleTheme(
                themeMode = root.settings.themeMode,
                accent = root.settings.accent,
            ) {
                RootScreen(vm)
            }
        }
    }
}
