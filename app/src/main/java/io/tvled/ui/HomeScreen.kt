@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import android.provider.Settings as SystemSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.tvled.data.Settings
import io.tvled.data.PauseScene
import io.tvled.data.Zone
import io.tvled.data.step
import io.tvled.data.stepOrOff
import androidx.annotation.StringRes
import io.tvled.R
import io.tvled.service.AmbientStatus
import io.tvled.service.ConsentActivity
import io.tvled.service.Phase
import io.tvled.update.Updates
import android.widget.Toast

private val MIN_OPTIONS = listOf(1, 3, 5, 10, 15, 20, 30, 40, 50)
private val MAX_OPTIONS = listOf(20, 30, 40, 50, 60, 70, 80, 90, 100)
private val SAT_OPTIONS = (8..20).map { it * 10 }
private val NIGHT_OPTIONS = listOf(null, 70, 50, 30, 15)

@Composable
fun HomeScreen(vm: AppViewModel, navigate: (Screen) -> Unit) {
    val st by vm.status.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val hasToken by vm.hasToken.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val mainButton = remember { FocusRequester() }
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { mainButton.requestFocus() } }
    val update by vm.update.collectAsStateWithLifecycle()
    val readyToast = stringResource(R.string.update_ready_toast)
    LaunchedEffect(update) {
        vm.tellUpdateOnce()?.let { Toast.makeText(context, readyToast.format(it), Toast.LENGTH_LONG).show() }
    }

    val running = st.phase == Phase.RUNNING || st.phase == Phase.PAUSED || st.phase == Phase.STARTING

    Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp)) {
        // Left column: the preview and the main button.
        Column(Modifier.weight(0.46f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
            Gap(6)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(statusColor(st.phase), 10)
                HGap(10)
                Text(statusLine(st), style = MaterialTheme.typography.titleMedium, color = Muted)
            }
            Gap(20)
            AmbientPreview(st.zones, st.phase == Phase.RUNNING, Modifier.fillMaxWidth())
            Gap(24)
            Button(
                onClick = { vm.toggle()?.let(navigate) },
                modifier = Modifier.focusRequester(mainButton).focusProperties { right = firstRow },
                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                colors = if (running) ButtonDefaults.colors(
                    containerColor = Color(0x22FFFFFF), contentColor = Fg,
                ) else ButtonDefaults.colors(),
            ) {
                Icon(if (running) Icons.Default.Close else Icons.Default.PlayArrow, null, Modifier.size(22.dp))
                HGap(10)
                Text(stringResource(if (running) R.string.turn_off else R.string.turn_on), style = MaterialTheme.typography.titleMedium)
            }
            Gap(16)
            // The hints have a fixed space, so text appearing doesn't move the button and the preview.
            Column(Modifier.fillMaxWidth().height(96.dp)) {
                hints(st, s, hasToken, !ConsentActivity.systemConsentAvailable(context) || SystemSettings.canDrawOverlays(context))
                    .take(2)
                    .forEach { (text, bad) ->
                        Text(
                            text, color = if (bad) Bad else Muted, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Gap(4)
                    }
            }
        }

        HGap(56)

        // Right column: the settings.
        Column(
            Modifier.weight(0.54f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = RowGap,
        ) {
            SectionTitle(stringResource(R.string.section_connection))
            NavRow(
                stringResource(R.string.yandex_key),
                stringResource(if (hasToken) R.string.key_connected else R.string.key_missing),
                leading = { IconBadge(Icons.Default.Lock) },
                valueColor = if (hasToken) Good else Accent,
                onClick = { navigate(Screen.KEY) },
                modifier = Modifier.focusRequester(firstRow),
            )
            NavRow(
                stringResource(R.string.lights),
                lampsSummary(s),
                leading = { LampDots(st.zones, s) },
                valueColor = if (s.lamps.isEmpty()) Accent else Color.Unspecified,
                onClick = { navigate(if (hasToken) Screen.LAMPS else Screen.KEY) },
            )

            SectionTitle(stringResource(R.string.section_color))
            ValueRow(stringResource(R.string.min_brightness), "${s.minBrightness}%", stringResource(R.string.min_brightness_hint)) { d ->
                vm.update { it.copy(minBrightness = stepIn(MIN_OPTIONS, it.minBrightness, d)) }
            }
            ValueRow(stringResource(R.string.dark_scenes), stringResource(s.darkMode.title), stringResource(s.darkMode.hint)) { d ->
                vm.update { it.copy(darkMode = it.darkMode.step(d)) }
            }
            ValueRow(stringResource(R.string.max_brightness), "${s.maxBrightness}%", stringResource(R.string.max_brightness_hint)) { d ->
                vm.update { it.copy(maxBrightness = stepIn(MAX_OPTIONS, it.maxBrightness, d)) }
            }
            ValueRow(
                stringResource(R.string.night_brightness),
                s.nightMax?.let { "$it%" } ?: stringResource(R.string.night_off),
                s.nightMax?.let { stringResource(R.string.night_hint, it, s.nightFrom, s.nightTo) }
                    ?: stringResource(R.string.night_off_hint),
            ) { d ->
                vm.update { it.copy(nightMax = NIGHT_OPTIONS[(NIGHT_OPTIONS.indexOf(it.nightMax) + d).mod(NIGHT_OPTIONS.size)]) }
            }
            if (s.nightMax != null) {
                ValueRow(stringResource(R.string.night_from), "%02d:00".format(s.nightFrom)) { d ->
                    vm.update { it.copy(nightFrom = (it.nightFrom + d).mod(24)) }
                }
                ValueRow(stringResource(R.string.night_to), "%02d:00".format(s.nightTo)) { d ->
                    vm.update { it.copy(nightTo = (it.nightTo + d).mod(24)) }
                }
            }
            ValueRow(stringResource(R.string.saturation), "×%.1f".format(s.saturation / 100f), stringResource(R.string.saturation_hint)) { d ->
                vm.update { it.copy(saturation = stepIn(SAT_OPTIONS, it.saturation, d)) }
            }
            ValueRow(stringResource(R.string.white_balance), whiteBalanceText(s.whiteBalance), stringResource(R.string.white_balance_hint)) { d ->
                vm.update { it.copy(whiteBalance = (it.whiteBalance + d).coerceIn(-3, 3)) }
            }
            ValueRow(stringResource(R.string.speed), stringResource(s.speed.title), stringResource(s.speed.hint)) { d ->
                vm.update { it.copy(speed = it.speed.step(d)) }
            }

            SectionTitle(stringResource(R.string.section_behavior))
            ValueRow(stringResource(R.string.on_stop), stringResource(s.stopAction.title), stringResource(s.stopAction.hint)) { d ->
                vm.update { it.copy(stopAction = it.stopAction.step(d)) }
            }
            ValueRow(stringResource(R.string.on_hdmi), stringResource(s.hdmiScene.title), sceneHint(s.hdmiScene, R.string.on_hdmi_when)) { d ->
                vm.update { it.copy(hdmiScene = it.hdmiScene.step(d)) }
            }
            ValueRow(stringResource(R.string.on_standby), stringResource(s.standbyScene.title), sceneHint(s.standbyScene, R.string.on_standby_when)) { d ->
                vm.update { it.copy(standbyScene = it.standbyScene.step(d)) }
            }
            ValueRow(
                stringResource(R.string.on_protected),
                stringResource(s.protectedScene?.title ?: R.string.protected_off),
                s.protectedScene?.let { sceneHint(it, R.string.on_protected_when) } ?: stringResource(R.string.protected_off_hint),
            ) { d ->
                vm.update { it.copy(protectedScene = it.protectedScene.stepOrOff(d)) }
            }
            // Which app is on screen is known only through the TV's debugging (TVs without a capture dialog).
            if (!ConsentActivity.systemConsentAvailable(context)) {
                NavRow(
                    stringResource(R.string.apps),
                    appsSummary(s),
                    leading = { IconBadge(Icons.Default.PlayArrow) },
                    onClick = { navigate(Screen.APPS) },
                )
            }
            ToggleRow(
                stringResource(R.string.autostart),
                s.autostart,
                stringResource(R.string.autostart_hint),
            ) { on -> vm.update { it.copy(autostart = on) } }

            SectionTitle(stringResource(R.string.section_about))
            val ready = update.kind == Updates.Kind.READY && Updates.ready(context, update)
            NavRow(
                stringResource(R.string.updates),
                stringResource(R.string.update_line, vm.installedVersion, updateSummary(update, ready)),
                leading = { IconBadge(Icons.Default.Refresh) },
                valueColor = if (ready || update.kind == Updates.Kind.BUILD) Accent else Color.Unspecified,
                onClick = vm::updateNow,
            )
        }
    }
}

@Composable
private fun appsSummary(s: Settings) = when (s.appScenes.size) {
    0 -> stringResource(R.string.apps_none)
    else -> pluralStringResource(R.plurals.apps_count, s.appScenes.size, s.appScenes.size)
}

@Composable
private fun updateSummary(u: Updates.State, ready: Boolean) = when (u.kind) {
    Updates.Kind.CHECKING -> stringResource(R.string.update_checking)
    Updates.Kind.DOWNLOADING -> stringResource(R.string.update_downloading)
    Updates.Kind.READY -> if (ready) stringResource(R.string.update_install, u.version) else stringResource(R.string.update_current)
    Updates.Kind.CURRENT -> if (u.stale) stringResource(R.string.update_check) else stringResource(R.string.update_current)
    Updates.Kind.BUILD -> stringResource(R.string.update_build, u.version)
    Updates.Kind.FAILED -> stringResource(if (u.offline) R.string.update_offline else R.string.update_failed)
    Updates.Kind.NONE -> stringResource(R.string.update_check)
}

@Composable
private fun LampDots(zones: Map<Zone, io.tvled.engine.LightValue>, s: Settings) {
    val colors = s.lamps.take(3).map { zones[it.zone]?.toColor()?.copy(alpha = 1f) ?: Muted }
        .ifEmpty { listOf(Color(0x55FFFFFF)) }
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        colors.forEachIndexed { i, c ->
            Box(Modifier.padding(start = (i * 7).dp).align(Alignment.CenterStart)) { Dot(c, 14) }
        }
    }
}

@Composable
private fun lampsSummary(s: Settings) = when (s.lamps.size) {
    0 -> stringResource(R.string.lights_none)
    1 -> s.lamps[0].let { if (it.zone == Zone.ALL) it.name else "${it.name} · ${stringResource(it.zone.title).lowercase()}" }
    else -> s.lamps.joinToString(", ") { it.name }
}

@Composable
private fun statusLine(st: AmbientStatus) = when (st.phase) {
    Phase.STOPPED -> stringResource(R.string.status_off)
    Phase.STARTING -> stringResource(R.string.status_starting)
    Phase.RUNNING -> if (st.updates > 0) stringResource(R.string.status_running_updates, st.updates) else stringResource(R.string.status_running)
    Phase.PAUSED -> stringResource(R.string.status_paused, st.pauseReason ?: stringResource(R.string.pause_standby))
    Phase.STOPPING -> stringResource(R.string.status_stopping)
}

private fun statusColor(p: Phase) = when (p) {
    Phase.RUNNING -> Good
    Phase.STARTING, Phase.STOPPING, Phase.PAUSED -> Accent
    Phase.STOPPED -> Color(0x66FFFFFF)
}

@Composable
private fun sceneHint(p: PauseScene, @StringRes whenText: Int): String {
    val time = stringResource(whenText)
    return if (p.scene == null) stringResource(R.string.scene_hint_as_stop, time)
    else stringResource(R.string.scene_hint, time, stringResource(p.title))
}

/** The hints under the button: the text, and whether it's a problem. */
@Composable
private fun hints(st: AmbientStatus, s: Settings, hasToken: Boolean, canOverlay: Boolean): List<Pair<String, Boolean>> {
    val out = mutableListOf<Pair<String, Boolean>>()
    val calm = setOf(stringResource(R.string.msg_hdmi), stringResource(R.string.msg_allow_debugging))
    st.message?.let { out += it to (st.phase == Phase.STOPPED || it !in calm) }
    if (st.phase == Phase.RUNNING && st.blackScreen) out += stringResource(R.string.hint_protected) to false
    if (st.phase == Phase.STOPPED && st.message == null) {
        when {
            !hasToken -> out += stringResource(R.string.hint_add_key) to false
            s.lamps.isEmpty() -> out += stringResource(R.string.hint_pick_lights) to false
        }
    }
    if (s.autostart && !canOverlay) out += stringResource(R.string.hint_overlay) to true
    return out
}

@Composable
private fun whiteBalanceText(k: Int): String = when {
    k > 0 -> stringResource(R.string.wb_warmer, k)
    k < 0 -> stringResource(R.string.wb_cooler, -k)
    else -> stringResource(R.string.wb_as_is)
}
