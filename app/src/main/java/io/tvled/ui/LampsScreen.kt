@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import io.tvled.R
import io.tvled.engine.LightValue
import io.tvled.matter.MatterLink
import io.tvled.yandex.Light

@Composable
fun LampsScreen(vm: AppViewModel, openMatter: () -> Unit) {
    LaunchedEffect(Unit) { vm.loadLamps() }
    val ui by vm.lamps.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    val loaded = ui as? LampsUi.Loaded
    LaunchedEffect(loaded != null) { if (loaded != null) runCatching { first.requestFocus() } }

    Column(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.lights), style = MaterialTheme.typography.displaySmall)
                Gap(6)
                Text(
                    stringResource(R.string.lights_help),
                    color = Muted, style = MaterialTheme.typography.bodyLarge,
                )
            }
            if (MatterLink.supported && s.lamps.isNotEmpty()) {
                OutlinedButton(onClick = openMatter) { Text(stringResource(R.string.matter)) }
                HGap(12)
            }
            OutlinedButton(onClick = vm::loadLamps, modifier = if (loaded == null) Modifier.focusRequester(first) else Modifier) {
                Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(R.string.refresh))
            }
        }
        Gap(20)
        when (val u = ui) {
            LampsUi.Loading -> Text(stringResource(R.string.lights_loading), color = Muted, style = MaterialTheme.typography.titleMedium)
            is LampsUi.Failed -> Text(u.message, color = Bad, style = MaterialTheme.typography.titleMedium)
            is LampsUi.Loaded -> if (u.lights.isEmpty()) {
                Text(
                    stringResource(R.string.lights_empty),
                    color = Muted, style = MaterialTheme.typography.titleMedium,
                )
            } else {
                LazyColumn(
                    Modifier.widthIn(max = 900.dp).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = RowGap,
                ) {
                    itemsIndexed(u.lights, key = { _, l -> l.id }) { i, light ->
                        val lamp = s.lamps.firstOrNull { it.id == light.id }
                        LampRow(
                            light = light,
                            matter = lamp?.matter != null,
                            zone = lamp?.zone?.title?.let { stringResource(it) },
                            modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                            onToggle = { vm.toggleLamp(light) },
                            onStep = { d -> if (lamp != null) vm.stepZone(light.id, d) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LampRow(light: Light, matter: Boolean, zone: String?, modifier: Modifier, onToggle: () -> Unit, onStep: (Int) -> Unit) {
    val selected = zone != null
    ListItem(
        selected = selected,
        onClick = onToggle,
        shape = ListItemDefaults.shape(RoundedCornerShape(14.dp)),
        modifier = modifier.stepKeys(onStep),
        headlineContent = { Text(light.name) },
        supportingContent = {
            val parts = listOfNotNull(
                light.room,
                if (light.online) null else stringResource(R.string.light_offline),
                if (matter) stringResource(R.string.matter) else null,
            )
            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), color = LocalContentColor.current.copy(alpha = 0.65f))
        },
        leadingContent = { Dot(currentColor(light), 18) },
        trailingContent = {
            if (zone != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Stepper(zone)
                HGap(12)
                Pill(true)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.light_unused), color = LocalContentColor.current.copy(alpha = 0.6f))
                HGap(12)
                Pill(false)
            }
        },
    )
}

private fun currentColor(l: Light): Color {
    if (l.state.on == false) return Color(0xFF2A2D35)
    l.state.hsv?.let { return LightValue(it.h, it.s, 100).toColor() }
    return Color(0xFFFFE2B8)
}
