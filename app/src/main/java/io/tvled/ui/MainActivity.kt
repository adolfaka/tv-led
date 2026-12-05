package io.tvled.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel

enum class Screen { HOME, KEY, LAMPS, APPS, MATTER }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvLedTheme { AppRoot() }
        }
    }
}

@Composable
private fun AppRoot(vm: AppViewModel = viewModel()) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    BackHandler(enabled = screen != Screen.HOME) { screen = if (screen == Screen.MATTER) Screen.LAMPS else Screen.HOME }
    Box(Modifier.fillMaxSize().background(Bg)) {
        Crossfade(targetState = screen, animationSpec = tween(220), label = "screen") { s ->
            when (s) {
                Screen.HOME -> HomeScreen(vm) { screen = it }
                Screen.KEY -> KeyScreen(vm, openLamps = { screen = Screen.LAMPS })
                Screen.LAMPS -> LampsScreen(vm, openMatter = { screen = Screen.MATTER })
                Screen.APPS -> AppsScreen(vm)
                Screen.MATTER -> MatterScreen(vm)
            }
        }
    }
}
