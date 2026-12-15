package io.github.hakuukah.kunkunshi

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hakuukah.kunkunshi.ui.AboutScreen
import io.github.hakuukah.kunkunshi.ui.AppTheme
import io.github.hakuukah.kunkunshi.ui.EditorScreen
import io.github.hakuukah.kunkunshi.ui.HomeScreen
import io.github.hakuukah.kunkunshi.ui.ListenScreen

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                BackHandler(enabled = state.screen != Screen.Home) { vm.back() }
                when (val s = state.screen) {
                    Screen.Home -> HomeScreen(state, vm)
                    Screen.Listen -> ListenScreen(state, vm)
                    Screen.About -> AboutScreen(vm)
                    is Screen.Editor -> EditorScreen(state, vm)
                }
            }
        }
    }
}
