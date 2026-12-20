package io.tvled.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.tvled.R
import io.tvled.data.Settings
import io.tvled.data.Zone
import io.tvled.engine.LightValue

internal enum class SetupStep { CHOOSE, KEY, LIGHTS }

/** Existing installations, including intentionally disabled lights, keep the normal home screen. */
internal fun Settings.setupStep(hasKey: Boolean, matter: Boolean): SetupStep? = when {
    lamps.isNotEmpty() || gone.isNotEmpty() -> null
    hasKey || (matter && newMatter != null) -> SetupStep.LIGHTS
    matter -> SetupStep.CHOOSE
    else -> SetupStep.KEY
}

@Composable
internal fun SetupPanel(step: SetupStep, navigate: (Screen) -> Unit, skip: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(step) { first.requestFocus() }
    BackHandler { skip() }
    val lights = step == SetupStep.LIGHTS
    Row(
        Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(0.46f)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
            Gap(8)
            Text(stringResource(R.string.setup_intro), color = Muted, style = MaterialTheme.typography.bodyLarge)
            AmbientPreview(
                mapOf(Zone.LEFT to LightValue(195, 85, 90), Zone.RIGHT to LightValue(268, 80, 90)),
                active = true, modifier = Modifier.fillMaxWidth(), used = setOf(Zone.LEFT, Zone.RIGHT),
            )
        }
        HGap(56)
        Column(
            Modifier.weight(0.54f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = RowGap,
        ) {
            Text(stringResource(if (lights) R.string.setup_pick else R.string.setup_connect),
                style = MaterialTheme.typography.headlineMedium)
            Gap(8)
            if (lights) {
                NavRow(stringResource(R.string.lights), stringResource(R.string.setup_select_hint),
                    leading = { Glyph(Glyphs.Bulb) }, onClick = { navigate(Screen.LAMPS) },
                    modifier = Modifier.focusRequester(first))
            } else {
                NavRow(stringResource(R.string.yandex_key), stringResource(R.string.setup_cloud),
                    leading = { Glyph(Glyphs.Phone) }, onClick = { navigate(Screen.KEY) },
                    modifier = Modifier.focusRequester(first))
                if (step == SetupStep.CHOOSE) {
                    NavRow(stringResource(R.string.setup_matter), stringResource(R.string.setup_local),
                        leading = { Glyph(Glyphs.Bluetooth) }, onClick = { navigate(Screen.LAMPS) })
                }
            }
            NavRow(stringResource(R.string.setup_skip), stringResource(R.string.setup_skip_hint),
                leading = { Glyph(Glyphs.Remote) }, onClick = skip)
        }
    }
}
