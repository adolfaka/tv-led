package io.tvled.ui

import android.os.Bundle
import io.tvled.service.Sight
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

enum class Screen { HOME, KEY, LAMPS, APPS }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvLedTheme { AppRoot() }
        }
    }

    // The window over the screen isn't shown over TV LED itself.
    override fun onResume() {
        super.onResume()
        Sight.isOpen = true
    }

    override fun onPause() {
        Sight.isOpen = false
        super.onPause()
    }
}

@Composable
private fun AppRoot(vm: AppViewModel = viewModel()) {
    var setupSkipped by rememberSaveable { mutableStateOf(false) }
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    // Back goes where the screen was opened from: the key screen opened from the lights goes back to them.
    var from by rememberSaveable { mutableStateOf(Screen.HOME) }
    // Back home, the focus goes to the row that opened the screen.
    var back by rememberSaveable { mutableStateOf<Screen?>(null) }
    BackHandler(enabled = screen != Screen.HOME) {
        val to = from.takeIf { it != screen } ?: Screen.HOME
        back = if (to == Screen.HOME) screen else null
        screen = to
        from = Screen.HOME
    }
    Box(Modifier.fillMaxSize().background(Bg)) {
        Crossfade(targetState = screen, animationSpec = tween(220), label = "screen") { s ->
            when (s) {
                Screen.HOME -> HomeScreen(vm, back, setupSkipped, { setupSkipped = true }) { screen = it }
                Screen.KEY -> KeyScreen(vm, openLamps = { screen = Screen.LAMPS })
                Screen.LAMPS -> LightsScreen(vm, openKey = { from = Screen.LAMPS; screen = Screen.KEY })
                Screen.APPS -> AppsScreen(vm)
            }
        }
    }
}
