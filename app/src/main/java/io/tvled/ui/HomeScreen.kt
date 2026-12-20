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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import io.tvled.data.Profile
import io.tvled.data.selectProfile
import io.tvled.service.SleepTimer
import android.os.SystemClock
import io.tvled.data.PauseScene
import io.tvled.data.StopAction
import io.tvled.service.Samples
import io.tvled.service.ScenePlayer
import io.tvled.service.Trial
import io.tvled.data.chosen
import io.tvled.data.needsKey
import io.tvled.matter.Matter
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
import android.content.Intent
import androidx.core.net.toUri

private val MIN_OPTIONS = listOf(1, 3, 5, 10, 15, 20, 30, 40, 50)
private val MAX_OPTIONS = listOf(20, 30, 40, 50, 60, 70, 80, 90, 100)
private val SAT_OPTIONS = (8..20).map { it * 10 }
/** The night caps, dimmest first; null (off: no cap) is the brightest, at the right end. */
private val NIGHT_OPTIONS = listOf(15, 30, 50, 70, null)

@Composable
fun HomeScreen(
    vm: AppViewModel, back: Screen?, setupSkipped: Boolean, skipSetup: () -> Unit, navigate: (Screen) -> Unit,
) {
    val st by vm.status.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val hasToken by vm.hasToken.collectAsStateWithLifecycle()
    val lampsUi by vm.lamps.collectAsStateWithLifecycle()
    // Each light's Yandex scenes: a pause's hint names the lights without its scene.
    LaunchedEffect(hasToken) { if (hasToken && vm.lamps.value !is LampsUi.Loaded) vm.loadLamps() }
    val sceneLists = (lampsUi as? LampsUi.Loaded)?.lights?.associate { it.id to it.scenes }.orEmpty()
    val without = { p: PauseScene? ->
        if (p == null || p == PauseScene.AS_STOP) emptyList()
        else ScenePlayer.plan(p, s.chosen, hasToken, sceneLists).rest.map { it.name }
    }
    val context = LocalContext.current
    val setup = s.setupStep(hasToken, Matter.supported)
    if (!setupSkipped && setup != null && st.phase == Phase.STOPPED) {
        SetupPanel(setup, navigate, skipSetup)
        return
    }
    var zonesOpen by rememberSaveable { mutableStateOf(false) }
    var focusId by remember { mutableStateOf<String?>(null) }
    val focused = s.chosen.firstOrNull { it.id == focusId }
    val mainButton = remember { FocusRequester() }
    val profileRow = remember { FocusRequester() }
    val firstRow = remember { FocusRequester() }
    val lightsRow = remember { FocusRequester() }
    val appsRow = remember { FocusRequester() }
    // The brightness rows under "Brightness": shut at first, open after a trip to another screen if they were.
    var brightOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val row = when (back) { Screen.KEY -> firstRow; Screen.LAMPS -> lightsRow; Screen.APPS -> appsRow; else -> mainButton }
        runCatching { row.requestFocus() }.onFailure { runCatching { mainButton.requestFocus() } }
    }
    val update by vm.update.collectAsStateWithLifecycle()
    val readyToast = stringResource(R.string.update_ready_toast)
    LaunchedEffect(update) {
        vm.tellUpdateOnce()?.let { Toast.makeText(context, readyToast.format(it), Toast.LENGTH_LONG).show() }
    }

    val running = st.phase == Phase.RUNNING || st.phase == Phase.PAUSED || st.phase == Phase.STARTING

    Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 36.dp)) {
        // Left column: the preview and the main button.
        Column(Modifier.weight(0.46f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                HGap(16)
                Text(stringResource(s.profile.title), color = Accent, style = MaterialTheme.typography.titleMedium)
            }
            Gap(6)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(statusColor(st.phase), 10)
                HGap(10)
                Text(statusLine(st), style = MaterialTheme.typography.titleMedium, color = Muted)
            }
            Gap(20)
            AmbientPreview(st.zones, st.phase == Phase.RUNNING, Modifier.fillMaxWidth(), s.usedZones(), focused?.zone)
            Gap(24)
            Button(
                onClick = { vm.toggle()?.let(navigate) },
                modifier = Modifier.focusRequester(mainButton).focusProperties { right = profileRow },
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
                if (focused != null) {
                    Text(focused.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Accent)
                    Text(stringResource(focused.zone.title), color = Fg)
                    Text(stringResource(R.string.light_zone_hint), style = MaterialTheme.typography.bodyMedium, color = Muted)
                } else hints(st, s, hasToken, !ConsentActivity.systemConsentAvailable(context) || SystemSettings.canDrawOverlays(context))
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
            // Everything here is for all the chosen lights at once.
            SectionTitle(stringResource(R.string.section_color), note = stringResource(R.string.for_all_lights))
            // Each change shows on the lights for a few seconds (Tryout), and its row's picture shows it too.
            fun change(trial: Trial, transform: (Settings) -> Settings) {
                vm.update { old ->
                    val updated = transform(old)
                    if (trial in listOf(Trial.MIN_BRIGHTNESS, Trial.MAX_BRIGHTNESS, Trial.SATURATION, Trial.SPEED))
                        updated.copy(profile = Profile.CUSTOM, savedCustom = null)
                    else updated
                }
                vm.tryOut(trial)
            }
            ValueRow(
                stringResource(R.string.profile), stringResource(s.profile.title), stringResource(R.string.profile_hint),
                modifier = Modifier.focusRequester(profileRow).focusProperties { up = mainButton },
                leading = { RangeBar(s.minBrightness, s.maxBrightness) },
            ) { d -> vm.update { it.selectProfile(it.profile.step(d)) } }
            if (s.chosen.isNotEmpty()) {
                ExpandRow(
                    stringResource(R.string.zone_map), s.chosen.size.toString(),
                    stringResource(R.string.zone_map_hint), zonesOpen,
                    leading = { LampDots(st.zones, s) }, onClick = { zonesOpen = !zonesOpen },
                )
                if (zonesOpen) for (lamp in s.chosen) {
                    androidx.compose.runtime.key(lamp.id) {
                        ValueRow(
                            lamp.name, stringResource(lamp.zone.title),
                            modifier = Modifier.padding(start = 16.dp).onFocusChanged {
                                if (it.isFocused) focusId = lamp.id
                                else if (focusId == lamp.id) focusId = null
                            },
                            leading = {
                                val color = if (st.phase == Phase.RUNNING) st.zones[lamp.zone]?.toColor() else null
                                Dot(color ?: Muted, 14)
                            },
                        ) { d -> vm.stepZone(lamp.id, d) }
                    }
                }
            }
            // Brightness: one row for the range; OK opens the minimum, the maximum and the night's cap under it.
            ExpandRow(
                stringResource(R.string.brightness),
                stringResource(R.string.brightness_range, s.minBrightness, s.maxBrightness),
                s.nightMax?.let { stringResource(R.string.brightness_night_hint, it) } ?: stringResource(R.string.brightness_hint),
                open = brightOpen,
                leading = { RangeBar(s.minBrightness, s.maxBrightness) },
                onClick = { brightOpen = !brightOpen },
            )
            if (brightOpen) {
                val sub = Modifier.padding(start = 24.dp)
                ValueRow(
                    stringResource(R.string.min_brightness), "${s.minBrightness}%", stringResource(R.string.min_brightness_hint), sub,
                    leading = { Swatch(Samples.of(Trial.MIN_BRIGHTNESS, s).first()) },
                    canDown = s.minBrightness > MIN_OPTIONS.first(), canUp = s.minBrightness < MIN_OPTIONS.last(),
                ) { d ->
                    // The minimum never goes above the maximum: raising it raises the maximum too.
                    change(Trial.MIN_BRIGHTNESS) {
                        val min = stepIn(MIN_OPTIONS, it.minBrightness, d)
                        it.copy(minBrightness = min, maxBrightness = maxOf(it.maxBrightness, min))
                    }
                }
                ValueRow(
                    stringResource(R.string.max_brightness), "${s.maxBrightness}%", stringResource(R.string.max_brightness_hint), sub,
                    leading = { Swatch(Samples.of(Trial.MAX_BRIGHTNESS, s).first()) },
                    canDown = s.maxBrightness > MAX_OPTIONS.first(), canUp = s.maxBrightness < MAX_OPTIONS.last(),
                ) { d ->
                    // And lowering the maximum below the minimum takes the minimum down with it.
                    change(Trial.MAX_BRIGHTNESS) {
                        val max = stepIn(MAX_OPTIONS, it.maxBrightness, d)
                        it.copy(maxBrightness = max, minBrightness = minOf(it.minBrightness, max))
                    }
                }
                ValueRow(
                    stringResource(R.string.night_brightness),
                    s.nightMax?.let { "$it%" } ?: stringResource(R.string.night_off),
                    if (s.nightMax != null) stringResource(R.string.night_hint, s.nightFrom, s.nightTo)
                    else stringResource(R.string.night_off_hint),
                    sub,
                    leading = {
                        val night = Samples.of(Trial.NIGHT_BRIGHTNESS, s).first()
                        if (s.nightMax == null || night == null) Glyph(Glyphs.Moon, dim = true)
                        else Glyph(Glyphs.Moon, bulb(night.brightness / 100f).copy(alpha = 1f))
                    },
                    canDown = s.nightMax != NIGHT_OPTIONS.first(), canUp = s.nightMax != null,
                ) { d ->
                    change(Trial.NIGHT_BRIGHTNESS) {
                        val i = NIGHT_OPTIONS.indexOf(it.nightMax).let { i -> if (i < 0) NIGHT_OPTIONS.lastIndex else i }
                        it.copy(nightMax = NIGHT_OPTIONS[(i + d).coerceIn(0, NIGHT_OPTIONS.lastIndex)])
                    }
                }
                if (s.nightMax != null) {
                    ValueRow(
                        stringResource(R.string.night_from), "%02d:00".format(s.nightFrom), modifier = sub,
                        leading = { Glyph(Glyphs.Clock, dim = true) },
                    ) { d -> vm.update { it.copy(nightFrom = (it.nightFrom + d).mod(24)) } }
                    ValueRow(
                        stringResource(R.string.night_to), "%02d:00".format(s.nightTo), modifier = sub,
                        leading = { Glyph(Glyphs.Clock, dim = true) },
                    ) { d -> vm.update { it.copy(nightTo = (it.nightTo + d).mod(24)) } }
                }
            }
            ValueRow(
                stringResource(R.string.dark_scenes), stringResource(s.darkMode.title), stringResource(s.darkMode.hint),
                // The light fading from a bright scene to a dark one, as this setting has it.
                leading = { FadeSwatch(Samples.of(Trial.MAX_BRIGHTNESS, s).first(), Samples.of(Trial.DARK_SCENES, s).first()) },
            ) { d -> change(Trial.DARK_SCENES) { it.copy(darkMode = it.darkMode.step(d)) } }
            ValueRow(
                stringResource(R.string.saturation), "×%.1f".format(s.saturation / 100f), stringResource(R.string.saturation_hint),
                leading = { Swatch(Samples.of(Trial.SATURATION, s).first()) },
                canDown = s.saturation > SAT_OPTIONS.first(), canUp = s.saturation < SAT_OPTIONS.last(),
            ) { d -> change(Trial.SATURATION) { it.copy(saturation = stepIn(SAT_OPTIONS, it.saturation, d)) } }
            ValueRow(
                stringResource(R.string.white_balance), whiteBalanceText(s.whiteBalance), stringResource(R.string.white_balance_hint),
                leading = { Swatch(Samples.of(Trial.WHITE_BALANCE, s).first()) },
                canDown = s.whiteBalance > -3, canUp = s.whiteBalance < 3,
            ) { d -> change(Trial.WHITE_BALANCE) { it.copy(whiteBalance = (it.whiteBalance + d).coerceIn(-3, 3)) } }
            ValueRow(
                stringResource(R.string.speed), stringResource(s.speed.title), stringResource(s.speed.hint),
                // A light gliding along a track: snappy when fast, slow when smooth.
                leading = { MotionSwatch((s.speed.smoothMs * 3).toInt().coerceIn(250, 2400)) },
            ) { d -> change(Trial.SPEED) { it.copy(speed = it.speed.step(d)) } }

            ToggleRow(
                stringResource(R.string.soften), s.softenFlashes, stringResource(R.string.soften_hint),
                leading = { Glyph(Glyphs.Moon, dim = !s.softenFlashes) },
            ) { on -> vm.update { it.copy(softenFlashes = on) } }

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
                valueColor = if (s.chosen.isEmpty()) Accent else Color.Unspecified,
                onClick = { navigate(if (hasToken || Matter.supported) Screen.LAMPS else Screen.KEY) },
                modifier = Modifier.focusRequester(lightsRow),
            )

            SectionTitle(stringResource(R.string.section_behavior))
            if (running) {
                val timer by SleepTimer.active.collectAsStateWithLifecycle()
                var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
                LaunchedEffect(timer) {
                    while (timer != null) {
                        now = SystemClock.elapsedRealtime()
                        kotlinx.coroutines.delay(1000)
                    }
                }
                ValueRow(
                    stringResource(R.string.sleep_timer),
                    timer?.let { stringResource(R.string.sleep_left, (it.remaining(now) + 59_999) / 60_000) }
                        ?: stringResource(R.string.night_off),
                    stringResource(R.string.sleep_hint),
                    leading = { Glyph(Glyphs.Clock, dim = timer == null) },
                ) { d -> SleepTimer.step(d, SystemClock.elapsedRealtime()) }
            }
            val stopGlyph: @Composable () -> Unit = { Glyph(stopIcon(s.stopAction), dim = true) }
            ValueRow(
                stringResource(R.string.on_stop), stringResource(s.stopAction.title), stringResource(s.stopAction.hint),
                leading = stopGlyph,
            ) { d -> vm.update { it.copy(stopAction = it.stopAction.step(d)) } }
            ValueRow(
                stringResource(R.string.on_hdmi), sceneTitle(s.hdmiScene, s), sceneHint(s.hdmiScene, R.string.on_hdmi_when, without(s.hdmiScene)),
                leading = { SceneSwatch(s.hdmiScene, stopGlyph) },
            ) { d -> change(Trial.HDMI) { it.copy(hdmiScene = it.hdmiScene.step(d)) } }
            ValueRow(
                stringResource(R.string.on_standby), sceneTitle(s.standbyScene, s), sceneHint(s.standbyScene, R.string.on_standby_when, without(s.standbyScene)),
                leading = { SceneSwatch(s.standbyScene, stopGlyph) },
            ) { d -> change(Trial.STANDBY) { it.copy(standbyScene = it.standbyScene.step(d)) } }
            ValueRow(
                stringResource(R.string.on_protected),
                s.protectedScene?.let { sceneTitle(it, s) } ?: stringResource(R.string.protected_off),
                s.protectedScene?.let { sceneHint(it, R.string.on_protected_when, without(it)) } ?: stringResource(R.string.protected_off_hint),
                // No pause: the light does what Dark scenes says on the black picture, so that's its sample.
                leading = {
                    SceneSwatch(s.protectedScene) {
                        if (s.protectedScene == null) Swatch(Samples.of(Trial.DARK_SCENES, s).first()) else stopGlyph()
                    }
                },
            ) { d -> change(Trial.PROTECTED) { it.copy(protectedScene = it.protectedScene.stepOrOff(d)) } }
            // Which app is on screen is known only through the TV's debugging (TVs without a capture dialog).
            if (!ConsentActivity.systemConsentAvailable(context)) {
                NavRow(
                    stringResource(R.string.apps),
                    appsSummary(s),
                    leading = { IconBadge(Icons.Default.PlayArrow) },
                    onClick = { navigate(Screen.APPS) },
                    modifier = Modifier.focusRequester(appsRow),
                )
            }
            ToggleRow(
                stringResource(R.string.autostart),
                s.autostart,
                stringResource(R.string.autostart_hint),
                leading = { Glyph(Glyphs.Tv, dim = !s.autostart) },
            ) { on -> vm.update { it.copy(autostart = on) } }

            SectionTitle(stringResource(R.string.section_about))
            val canOverlay = SystemSettings.canDrawOverlays(context)
            val consent = ConsentActivity.systemConsentAvailable(context)
            ToggleRow(
                stringResource(R.string.overlay_title),
                s.overlay,
                stringResource(
                    when {
                        !s.overlay || canOverlay -> R.string.overlay_hint
                        consent -> R.string.overlay_hint_settings
                        else -> R.string.overlay_hint_grant
                    },
                ),
                leading = { Glyph(Glyphs.Tv, dim = !s.overlay) },
            ) { on ->
                vm.update { it.copy(overlay = on) }
                // Where Android has the screen for it, it asks there; on a Yandex TV the backlight allows it itself.
                if (on && !canOverlay && consent) runCatching {
                    context.startActivity(
                        Intent(SystemSettings.ACTION_MANAGE_OVERLAY_PERMISSION, ("package:" + context.packageName).toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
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
    val colors = s.chosen.take(3).map { zones[it.zone]?.toColor()?.copy(alpha = 1f) ?: Muted }
        .ifEmpty { listOf(Color(0x55FFFFFF)) }
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        colors.forEachIndexed { i, c ->
            Box(Modifier.padding(start = (i * 7).dp).align(Alignment.CenterStart)) { Dot(c, 14) }
        }
    }
}

@Composable
private fun lampsSummary(s: Settings): String {
    val chosen = s.chosen
    val names = when (chosen.size) {
        0 -> stringResource(R.string.lights_none)
        1 -> chosen[0].let { if (it.zone == Zone.ALL) it.name else "${it.name} · ${stringResource(it.zone.title).lowercase()}" }
        else -> {
            // Two lights of one name are told apart by their part of the screen.
            val twice = chosen.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
            val zones = chosen.associate { it.zone to stringResource(it.zone.title).lowercase() }
            chosen.joinToString(", ") { if (it.name in twice) "${it.name} (${zones[it.zone]})" else it.name }
        }
    }
    // Lights no longer in Yandex get no commands: say so here, not only on the lights screen.
    return if (s.gone.isEmpty()) names else names + " · " + pluralStringResource(R.plurals.lights_gone_count, s.gone.size, s.gone.size)
}

@Composable
private fun statusLine(st: AmbientStatus) = when (st.phase) {
    Phase.STOPPED -> stringResource(R.string.status_off)
    Phase.STARTING -> stringResource(R.string.status_starting)
    Phase.RUNNING -> if (st.updates > 0) stringResource(R.string.status_running_updates, st.updates) else stringResource(R.string.status_running)
    Phase.PAUSED -> stringResource(R.string.status_paused, st.pauseReason ?: stringResource(R.string.pause_standby))
    Phase.STOPPING -> stringResource(R.string.status_stopping)
}

private fun stopIcon(a: StopAction) = when (a) {
    StopAction.RESTORE -> Icons.Default.Refresh
    StopAction.OFF -> Glyphs.Power
    StopAction.KEEP -> Glyphs.Bulb
}

private fun statusColor(p: Phase) = when (p) {
    Phase.RUNNING -> Good
    Phase.STARTING, Phase.STOPPING, Phase.PAUSED -> Accent
    Phase.STOPPED -> Color(0x66FFFFFF)
}

/** A pause's value: the scene, or for "as on stop" what that does now (its hint says where it comes from). */
@Composable
private fun sceneTitle(p: PauseScene, s: Settings): String =
    stringResource(if (p == PauseScene.AS_STOP) s.stopAction.title else p.title)

@Composable
private fun sceneHint(p: PauseScene, @StringRes whenText: Int, without: List<String>): String {
    val time = stringResource(whenText)
    // The value already names the scene: the hint says only when it plays, and who hasn't got it.
    return when {
        p == PauseScene.AS_STOP -> stringResource(R.string.scene_hint_as_stop, time)
        without.isNotEmpty() -> stringResource(R.string.scene_hint_without, time, without.joinToString())
        else -> time
    }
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
            !hasToken && s.needsKey(Matter.supported) -> out += stringResource(R.string.hint_add_key) to false
            s.chosen.isEmpty() -> out += stringResource(R.string.hint_pick_lights) to false
        }
    }
    if (s.autostart && !canOverlay) out += stringResource(R.string.hint_overlay) to true
    return out
}

@Composable
internal fun whiteBalanceText(k: Int): String = when {
    k > 0 -> stringResource(R.string.wb_warmer, k)
    k < 0 -> stringResource(R.string.wb_cooler, -k)
    else -> stringResource(R.string.wb_as_is)
}
