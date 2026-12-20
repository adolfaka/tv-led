@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key as keyed
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import io.tvled.R
import io.tvled.data.Lamp
import io.tvled.data.Settings
import io.tvled.data.needsKey
import io.tvled.data.lamp
import io.tvled.engine.LightValue
import io.tvled.matter.Matter
import io.tvled.yandex.Light
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One line of the list: a Yandex light (known to TV LED or not), a light on Matter alone, or one gone from Yandex. */
private data class Entry(val key: String, val name: String, val lamp: Lamp?, val light: Light?, val gone: Boolean = false)

private const val GONE = "gone:"

/**
 * Every light in one place: on the left by room, with how each is connected; on the right the chosen one: in the
 * backlight or not and its part of the screen, its two connections (Yandex's cloud and Matter, with what can be done
 * with each), how its colors and scenes go, and a blink to find it. A new light over Bluetooth starts here too.
 */
@Composable
fun LightsScreen(vm: AppViewModel, openKey: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val ui by vm.lamps.collectAsStateWithLifecycle()
    val m by vm.matter.collectAsStateWithLifecycle()
    val hasToken by vm.hasToken.collectAsStateWithLifecycle()
    val needsKey = ui == LampsUi.NoKey && s.needsKey(Matter.supported)
    LaunchedEffect(Unit) { vm.loadLamps() }
    val yandex = (ui as? LampsUi.Loaded)?.lights.orEmpty()
    val noRoom = stringResource(R.string.lights_no_room)
    val known = stringResource(R.string.lights_known)
    val alone = stringResource(R.string.matter_alone)
    val goneTitle = stringResource(R.string.matter_gone)
    val groups = remember(s, ui) { groups(s, yandex, ui is LampsUi.Loaded, noRoom, known, alone, goneTitle) }
    val all = groups.flatMap { it.second }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var started by rememberSaveable { mutableStateOf(false) }
    var startedNow by remember { mutableStateOf(false) }
    val key = picked?.takeIf { p -> p == NEW_LIGHT || all.any { it.key == p } }
        ?: all.firstOrNull()?.key ?: NEW_LIGHT
    val entry = all.firstOrNull { it.key == key }
    val pick = { k: String -> if (k != key) { picked = k; startedNow = false; vm.clearMatterMessage() } }
    val first = remember { FocusRequester() }
    val newItem = remember { FocusRequester() }
    val itemFocus = remember { HashMap<String, FocusRequester>() }
    // Before a light goes away, the focus goes to its neighbor: left to itself, it would land anywhere.
    val leave = {
        val i = all.indexOfFirst { it.key == key }
        (all.getOrNull(i + 1) ?: all.getOrNull(i - 1))?.let { picked = it.key; runCatching { itemFocus[it.key]?.requestFocus() } }
        Unit
    }
    // The card follows the focus only when the person moves it. When a button on the right goes away, Android puts
    // the focus on some light of its own choosing: that one goes back to the chosen light, the card stays.
    val scope = rememberCoroutineScope()
    val movedAt = remember { longArrayOf(0) }
    // The first light gets the focus: at once from what is known, again once Yandex's list came (it takes a while),
    // unless the person has moved by then.
    LaunchedEffect(ui is LampsUi.Loaded) {
        if (movedAt[0] == 0L) { withFrameNanos { }; runCatching { first.requestFocus() } }
    }
    val focused = { k: String ->
        if (SystemClock.uptimeMillis() - movedAt[0] < 1_000) pick(k)
        else if (k != key) scope.launch { runCatching { first.requestFocus() } }
    }
    // A plain "done" goes away by itself; errors and codes stay until the next step.
    LaunchedEffect(m) { if (m.busy == null && !m.error && m.code == null && m.message != null) { delay(5_000); vm.clearMatterMessage() } }
    // A button that goes away (disconnect, remove) would drop the focus to the top: give it to the light instead.
    var seen by remember { mutableStateOf(entry?.key to (entry?.lamp?.matter != null)) }
    var seenAt by remember { mutableStateOf(0) }
    LaunchedEffect(entry?.key, entry?.lamp?.matter) {
        val now = entry?.key to (entry?.lamp?.matter != null)
        val removed = now.first != seen.first && seen.first != null && all.none { it.key == seen.first }
        // A removed light hands its place to the one below it (or above, at the end), not to the top of the list.
        if (removed && picked == seen.first) all.getOrNull(seenAt.coerceAtMost(all.size - 1))?.let { picked = it.key; return@LaunchedEffect }
        // Only when the light itself changed under the focus (disconnected, removed): not when the list just grew.
        if (now.first == seen.first && now.second != seen.second || removed) {
            withFrameNanos { } // the item has its focus requester only once it is drawn
            runCatching { first.requestFocus() }
        }
        seen = now
        seenAt = all.indexOfFirst { it.key == now.first }.coerceAtLeast(0)
    }

    Row(
        Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 36.dp).onPreviewKeyEvent { e ->
            if (e.type == KeyEventType.KeyDown && e.key in ARROWS) movedAt[0] = SystemClock.uptimeMillis()
            false
        },
    ) {
        Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.lights), style = MaterialTheme.typography.displaySmall, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = vm::loadLamps) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh), Modifier.size(20.dp)) }
            }
            Gap(4)
            Text(if (needsKey) stringResource(R.string.lights_need_key) else listText(ui, hasToken, empty = all.isEmpty()),
                color = if (needsKey || ui is LampsUi.Failed) Bad else Muted,
                style = MaterialTheme.typography.bodyMedium)
            Gap(8)
            groups.forEach { (title, entries) ->
                RoomTitle(title)
                entries.forEach { e -> keyed(e.key) {
                    LightItem(
                        e, selected = e.key == key,
                        // The card on the right follows the focus, as on the TV's own settings.
                        modifier = Modifier.focusRequester(itemFocus.getOrPut(e.key) { FocusRequester() })
                            .then(if (e.key == key) Modifier.focusRequester(first) else Modifier)
                            .onFocusChanged { if (it.isFocused) focused(e.key) },
                    ) { pick(e.key) }
                    Gap(4)
                } }
            }
            if (Matter.supported) {
                Gap(12)
                ListItem(
                    selected = key == NEW_LIGHT,
                    onClick = { pick(NEW_LIGHT); started = true; startedNow = true },
                    shape = ListItemDefaults.shape(RoundedCornerShape(14.dp)),
                    modifier = Modifier.focusRequester(newItem).then(if (key == NEW_LIGHT) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (it.isFocused) focused(NEW_LIGHT) },
                    headlineContent = { Text(stringResource(R.string.matter_new)) },
                    supportingContent = {
                        val waiting = s.newMatter != null
                        Text(
                            stringResource(if (waiting) R.string.matter_new_sub_waiting else R.string.matter_new_sub),
                            color = rowDetailColor(if (waiting) Accent else Color.Unspecified),
                        )
                    },
                    leadingContent = { Icon(Glyphs.Bluetooth, null, Modifier.size(24.dp)) },
                )
            }
        }
        HGap(36)
        // Another light's card starts at its top, not where the last one was scrolled to.
        val cardScroll = rememberScrollState()
        LaunchedEffect(key) { cardScroll.scrollTo(0) }
        Column(Modifier.weight(1f).verticalScroll(cardScroll)) {
            when {
                key == NEW_LIGHT || entry == null -> {
                    // Only on the person's OK: it asks for Bluetooth and opens a page for the phone.
                    val going = started || s.newMatter != null || m.busy == NEW_LIGHT || m.newFailed
                    if (going) NewLightPanel(vm, s, m, ui, newItem, startedNow) { id -> picked = id }
                    else NewLightIntro { runCatching { newItem.requestFocus() }; started = true; startedNow = true }
                }
                entry.gone -> GonePanel(vm, entry.lamp!!, leave)
                else -> LightPanel(vm, s, entry, m, ui, hasToken, openKey, leave) { id -> picked = id }
            }
        }
    }
}

/** The list: rooms by name (no room last), then lights on Matter alone, then those gone from Yandex. */
private fun groups(
    s: Settings, yandex: List<Light>, loaded: Boolean,
    noRoom: String, known: String, alone: String, gone: String,
): List<Pair<String, List<Entry>>> {
    val out = mutableListOf<Pair<String, List<Entry>>>()
    yandex.sortedBy { it.name.lowercase() }.groupBy { it.room }
        .toList().sortedWith(compareBy({ it.first == null }, { it.first?.lowercase() }))
        .forEach { (room, lights) -> out += (room ?: noRoom) to lights.map { Entry(it.id, it.name, s.lamp(it.id), it) } }
    // Without Yandex's list (no key, no network) the lights TV LED knows still show, and work if on Matter.
    if (!loaded) s.lamps.filter { it.inYandex }.takeIf { it.isNotEmpty() }?.let { l -> out += known to l.map { Entry(it.id, it.name, it, null) } }
    s.lamps.filter { it.matterOnly }.takeIf { it.isNotEmpty() }?.let { l -> out += alone to l.map { Entry(it.id, it.name, it, null) } }
    if (s.gone.isNotEmpty()) out += gone to s.gone.map { Entry(GONE + it.id, it.name, it, null, gone = true) }
    return out
}

@Composable
private fun listText(ui: LampsUi, hasToken: Boolean, empty: Boolean): String = when {
    ui is LampsUi.Failed -> ui.message
    ui is LampsUi.Loading && hasToken -> stringResource(R.string.lights_loading)
    empty && !hasToken && Matter.supported -> stringResource(R.string.matter_local_hint)
    empty -> stringResource(if (Matter.supported) R.string.lights_empty_matter else R.string.lights_empty)
    else -> stringResource(R.string.lights_pick_hint)
}

@Composable
private fun RoomTitle(text: String) {
    Text(text, color = Muted, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp))
}

/** A light in the list: its color now, its name, whether it's in the backlight, and icons of its connections. */
@Composable
private fun LightItem(e: Entry, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val lamp = e.lamp
    val offline = e.light?.online == false
    ListItem(
        selected = selected,
        onClick = onClick,
        shape = ListItemDefaults.shape(RoundedCornerShape(14.dp)),
        modifier = modifier,
        headlineContent = { Text(e.name, maxLines = 1) },
        supportingContent = {
            // Colors from inside the item: they follow its focus (dark text on the light focused item).
            val dim = LocalContentColor.current.copy(alpha = 0.7f)
            val (text, color) = when {
                e.gone -> stringResource(R.string.matter_gone) to Bad
                offline -> stringResource(R.string.light_offline_cap) to Bad
                lamp?.active == true -> stringResource(R.string.light_status_on, stringResource(lamp.zone.title).lowercase()) to dim
                else -> stringResource(R.string.light_out) to dim.copy(alpha = 0.5f)
            }
            Text(text, color = rowDetailColor(color), maxLines = 1)
        },
        leadingContent = { Dot(if (lamp?.active == true && !e.gone) lightColor(e.light) else Color(0xFF2A2D35), 16) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val c = LocalContentColor.current
                if (lamp?.inYandex != false) Icon(Glyphs.Cloud, null, Modifier.size(18.dp),
                    tint = if (e.gone || offline) Bad else c.copy(alpha = 0.6f))
                if (lamp?.matter != null) {
                    HGap(6)
                    Icon(Glyphs.Wifi, null, Modifier.size(18.dp), tint = if (lamp.viaMatter) Good else c.copy(alpha = 0.6f))
                }
            }
        },
    )
}

private fun lightColor(l: Light?): Color {
    if (l == null) return Color(0xFFFFE2B8)
    if (l.state.on == false) return Color(0xFF2A2D35)
    l.state.hsv?.let { return LightValue(it.h, it.s, 100).toColor() }
    return Color(0xFFFFE2B8)
}

/** The chosen light: the backlight, its connections, how its light goes, and a blink. */
@Composable
private fun LightPanel(
    vm: AppViewModel, s: Settings, e: Entry, m: MatterUi, ui: LampsUi, hasToken: Boolean,
    openKey: () -> Unit, leave: () -> Unit, onMoved: (String) -> Unit,
) {
    val lamp = e.lamp
    val light = e.light
    val busy = m.busy != null
    val mine = m.busy == e.key || (m.busy == null && m.message != null)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(e.name, style = MaterialTheme.typography.headlineMedium, maxLines = 1)
            val where = listOfNotNull(light?.room, if (light?.online == false) stringResource(R.string.light_offline_cap) else null)
            if (where.isNotEmpty()) Text(where.joinToString(" · "), color = if (light?.online == false) Bad else Muted,
                style = MaterialTheme.typography.bodyLarge)
        }
        val canBlink = lamp?.matter != null || (light != null && light.online && hasToken)
        if (canBlink) OutlinedButton(onClick = { if (!busy) vm.blink(e.key, light) }) {
            Icon(Glyphs.Flash, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(R.string.light_blink))
        }
    }
    if (mine && m.code == null) Outcome(m)

    SectionTitle(stringResource(R.string.light_backlight), Modifier.padding(start = 0.dp))
    ToggleRow(
        stringResource(R.string.light_in_backlight),
        checked = lamp?.active == true,
        hint = stringResource(if (lamp?.active == true) R.string.light_in_backlight_on else R.string.light_in_backlight_off),
    ) { vm.toggleLamp(e.key, e.name) }
    if (lamp?.active == true) {
        ValueRow(stringResource(R.string.light_zone), stringResource(lamp.zone.title), stringResource(R.string.light_zone_hint)) { d ->
            vm.stepZone(lamp.id, d)
        }
        // Its own brightness and white, over the common ones: lights of different makes and places differ.
        ValueRow(
            stringResource(R.string.light_brightness), "${lamp.brightness}%",
            if (lamp.brightness == 100) stringResource(R.string.light_brightness_hint_full)
            else stringResource(R.string.light_brightness_hint, lamp.brightness),
            canDown = lamp.brightness > 10, canUp = lamp.brightness < 100,
        ) { d -> vm.stepLampBrightness(lamp.id, d) }
        ValueRow(
            stringResource(R.string.light_white), whiteBalanceText(lamp.whiteBalance), stringResource(R.string.light_white_hint),
            canDown = lamp.whiteBalance > -3, canUp = lamp.whiteBalance < 3,
        ) { d -> vm.stepLampWhite(lamp.id, d) }
    }

    SectionTitle(stringResource(R.string.light_connections), Modifier.padding(start = 0.dp))
    CloudBlock(vm, s, e, m, ui, hasToken, openKey, onMoved)
    Gap(10)
    if (Matter.supported) MatterBlock(vm, s, e, m, leave) { onMoved(NEW_LIGHT) }

    if (lamp != null) {
        SectionTitle(stringResource(R.string.light_route), Modifier.padding(start = 0.dp))
        RouteRows(vm, lamp, hasToken, noScenes = e.light?.scenes?.isEmpty() == true)
    }
    Gap(24)
}

/** Yandex's cloud: in it or not, online or not; for a light on Matter alone, the way to add it to Yandex. */
@Composable
private fun CloudBlock(
    vm: AppViewModel, s: Settings, e: Entry, m: MatterUi, ui: LampsUi, hasToken: Boolean,
    openKey: () -> Unit, onMoved: (String) -> Unit,
) {
    val lamp = e.lamp
    if (lamp?.matterOnly == true) {
        Connection(Glyphs.Cloud, stringResource(R.string.conn_cloud), stringResource(R.string.conn_not_added), Muted,
            stringResource(R.string.conn_cloud_alone_help))
        Gap(8)
        val sharing = m.code != null && m.busy == null
        // The button stays where it is (a new code then): a button that went away would take the focus with it.
        Button(onClick = { if (m.busy == null) vm.shareMatter(lamp.id) }) {
            Text(stringResource(if (sharing) R.string.matter_new_code_again else R.string.conn_add_yandex))
        }
        if (sharing) {
            Gap(12)
            ShareCodeView(m)
            Text(stringResource(R.string.matter_alone_pick), color = Muted, style = MaterialTheme.typography.bodyMedium)
            Gap(6)
            YandexChoice(vm, s, ui, focusFirst = null) { l -> vm.bindAlone(lamp.id, l.id, l.name); onMoved(l.id) }
        }
        return
    }
    val light = e.light
    val (status, color) = when {
        !hasToken -> stringResource(R.string.conn_no_key) to Bad
        light == null -> stringResource(R.string.conn_unknown) to Bad
        !light.online -> stringResource(R.string.light_offline_cap) to Bad
        else -> stringResource(R.string.conn_ok) to Good
    }
    Connection(Glyphs.Cloud, stringResource(R.string.conn_cloud), status, color, stringResource(R.string.matter_id, e.key.take(8)))
    if (!hasToken) {
        Gap(8)
        OutlinedButton(onClick = openKey) { Text(stringResource(R.string.conn_add_key)) }
    }
}

/** Matter: connected (a code for another app, disconnect) or not (a code from another admin, or the new light). */
@Composable
private fun MatterBlock(vm: AppViewModel, s: Settings, e: Entry, m: MatterUi, leave: () -> Unit, onNew: () -> Unit) {
    val lamp = e.lamp
    val busy = m.busy != null
    val matter = lamp?.matter
    if (matter != null) {
        Connection(Glyphs.Wifi, stringResource(R.string.conn_matter), stringResource(R.string.conn_ok), Good,
            stringResource(R.string.conn_node, matter.node.toString(16).uppercase()))
        Gap(8)
        if (lamp.matterOnly) {
            ConfirmButton(R.string.matter_remove_light, R.string.confirm_remove_light) { if (!busy) { leave(); vm.unlinkMatter(lamp.id) } }
            return
        }
        Row {
            OutlinedButton(onClick = { if (!busy) vm.shareMatter(lamp.id) }) { Text(stringResource(R.string.matter_share)) }
            HGap(12)
            ConfirmButton(R.string.matter_unlink, R.string.confirm_unlink) { if (!busy) vm.unlinkMatter(lamp.id) }
        }
        if (m.code != null && m.busy == null) {
            Gap(12)
            ShareCodeView(m)
        }
        return
    }
    Connection(Glyphs.Wifi, stringResource(R.string.conn_matter), stringResource(R.string.conn_not_linked), Muted,
        stringResource(R.string.conn_matter_help))
    Gap(8)
    if (s.newMatter != null) {
        Text(stringResource(R.string.matter_bind_help), color = Muted, style = MaterialTheme.typography.bodyMedium)
        Gap(6)
        Button(onClick = { if (!busy) vm.bindNewMatter(e.key, e.name) }) { Text(stringResource(R.string.matter_bind)) }
        Gap(12)
    }
    // The ways in, only when asked for: most lights in Yandex come over Bluetooth, few have a code from elsewhere.
    var open by rememberSaveable(e.key) { mutableStateOf(false) }
    if (!open) {
        OutlinedButton(onClick = { open = true }) { Text(stringResource(R.string.conn_matter_link)) }
        return
    }
    val ways = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { ways.requestFocus() } } // the button pressed is gone: focus the first way
    Text(stringResource(R.string.conn_matter_ways), color = Muted, style = MaterialTheme.typography.bodyMedium)
    Gap(8)
    OutlinedButton(onClick = onNew, modifier = Modifier.focusRequester(ways)) {
        Icon(Glyphs.Bluetooth, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(R.string.matter_new))
    }
    Gap(12)
    Text(stringResource(R.string.matter_pair_help), color = Muted, style = MaterialTheme.typography.bodySmall)
    Gap(8)
    CodeField(enabled = !busy) { vm.linkMatter(e.key, e.name, it) }
}

/** A button for what can't be undone: the first press asks, the second (within a few seconds) does it. */
@Composable
private fun ConfirmButton(text: Int, ask: Int, onConfirm: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(asking) { if (asking) { delay(4_000); asking = false } }
    OutlinedButton(onClick = { if (asking) { asking = false; onConfirm() } else asking = true }) {
        Text(stringResource(if (asking) ask else text), color = if (asking) Bad else Color.Unspecified)
    }
}

/** A connection: its icon, name and state, and a line of detail (an id, a node, what to do). */
@Composable
private fun Connection(icon: ImageVector, title: String, status: String, color: Color, detail: String?) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = color.takeIf { it != Muted } ?: Fg)
        HGap(14)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                HGap(10)
                Box(Modifier.clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text(status, color = color, style = MaterialTheme.typography.labelMedium)
                }
            }
            detail?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** How colors and pause scenes reach a light: choices where it has both connections, a line where it has one. */
@Composable
private fun RouteRows(vm: AppViewModel, lamp: Lamp, hasToken: Boolean, noScenes: Boolean) {
    when {
        lamp.matter == null -> RouteNote(if (noScenes) R.string.route_cloud_no_scenes else R.string.route_cloud_only)
        lamp.matterOnly -> RouteNote(R.string.route_matter_only)
        !hasToken -> RouteNote(R.string.route_no_key)
        else -> {
            ValueRow(
                stringResource(R.string.route_colors),
                stringResource(if (lamp.cloudColors) R.string.route_colors_cloud else R.string.route_colors_matter),
                stringResource(if (lamp.cloudColors) R.string.route_colors_cloud_hint else R.string.route_colors_matter_hint),
            ) { vm.setCloudColors(lamp.id, !lamp.cloudColors) }
            if (lamp.cloudColors) {
                RouteNote(R.string.route_scenes_follow)
            } else if (noScenes) {
                RouteNote(R.string.route_matter_no_scenes)
            } else {
                ValueRow(
                    stringResource(R.string.route_scenes),
                    stringResource(if (lamp.localScenes) R.string.route_scenes_own else R.string.route_scenes_yandex),
                    stringResource(if (lamp.localScenes) R.string.route_scenes_own_hint else R.string.route_scenes_yandex_hint),
                ) { vm.setLocalScenes(lamp.id, !lamp.localScenes) }
            }
        }
    }
}

@Composable
private fun RouteNote(text: Int) {
    Text(stringResource(text), color = Muted, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 4.dp))
}

/** A light no longer in Yandex: it gets no commands; the person removes it once they don't need it. */
@Composable
private fun GonePanel(vm: AppViewModel, lamp: Lamp, leave: () -> Unit) {
    Text(lamp.name, style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.matter_gone), color = Bad, style = MaterialTheme.typography.bodyLarge)
    Gap(14)
    Text(stringResource(R.string.matter_gone_help), color = Muted, style = MaterialTheme.typography.bodyLarge)
    Gap(10)
    Text(listOfNotNull(
        stringResource(R.string.matter_id, lamp.id.take(8)),
        lamp.matter?.let { stringResource(R.string.matter_node, it.node.toString(16).uppercase()) },
    ).joinToString(" · "), color = Muted, style = MaterialTheme.typography.bodyMedium)
    Gap(16)
    ConfirmButton(R.string.matter_remove, R.string.confirm_remove) { leave(); vm.removeGone(lamp.id) }
}

/** What joining a new light takes, before it starts (asking for Bluetooth, the page for the phone). */
@Composable
private fun NewLightIntro(onStart: () -> Unit) {
    Text(stringResource(R.string.matter_new), style = MaterialTheme.typography.headlineMedium)
    Gap(10)
    Text(stringResource(R.string.matter_new_intro), color = Muted, style = MaterialTheme.typography.bodyLarge)
    Gap(18)
    Button(onClick = onStart) {
        Icon(Glyphs.Bluetooth, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(R.string.matter_new_start))
    }
}

private val ARROWS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
