@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import io.tvled.R
import io.tvled.data.Lamp

/** The chosen lights and their Matter link: connect with a code, give a code to another app, disconnect. */
@Composable
fun MatterScreen(vm: AppViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val m by vm.matter.collectAsStateWithLifecycle()
    var chosenId by rememberSaveable { mutableStateOf(s.lamps.firstOrNull()?.id) }
    val chosen = s.lamps.firstOrNull { it.id == chosenId } ?: s.lamps.firstOrNull()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

    Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp)) {
        Column(Modifier.width(420.dp)) {
            Text(stringResource(R.string.matter), style = MaterialTheme.typography.displaySmall)
            Gap(6)
            Text(stringResource(R.string.matter_help), color = Muted, style = MaterialTheme.typography.bodyLarge)
            Gap(20)
            if (s.lamps.isEmpty()) {
                Text(stringResource(R.string.matter_none), color = Muted, style = MaterialTheme.typography.titleMedium)
            }
            s.lamps.forEachIndexed { i, lamp ->
                ListItem(
                    selected = lamp.id == chosen?.id,
                    onClick = { chosenId = lamp.id; vm.clearMatterMessage() },
                    shape = ListItemDefaults.shape(RoundedCornerShape(14.dp)),
                    modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                    headlineContent = { Text(lamp.name) },
                    supportingContent = {
                        Text(
                            stringResource(if (lamp.matter != null) R.string.matter_linked else R.string.matter_cloud),
                            color = if (lamp.matter != null) Good else LocalContentColor.current.copy(alpha = 0.65f),
                        )
                    },
                    leadingContent = { Dot(if (lamp.matter != null) Good else Muted, 12) },
                )
                Gap(4)
            }
        }
        HGap(48)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (chosen != null) LampPanel(vm, chosen, m)
        }
    }
}

@Composable
private fun LampPanel(vm: AppViewModel, lamp: Lamp, m: MatterUi) {
    val busy = m.busy != null
    Text(lamp.name, style = MaterialTheme.typography.headlineMedium)
    Gap(12)
    if (lamp.matter == null) {
        Text(stringResource(R.string.matter_pair_help), color = Muted, style = MaterialTheme.typography.bodyLarge)
        Gap(16)
        CodeField(enabled = !busy) { vm.linkMatter(lamp.id, it) }
    } else {
        Text(stringResource(R.string.matter_linked_help), color = Muted, style = MaterialTheme.typography.bodyLarge)
        Gap(16)
        Row {
            Button(onClick = { if (!busy) vm.shareMatter(lamp.id) }) { Text(stringResource(R.string.matter_share)) }
            HGap(12)
            OutlinedButton(onClick = { if (!busy) vm.unlinkMatter(lamp.id) }) { Text(stringResource(R.string.matter_unlink)) }
        }
        Gap(8)
        Text(stringResource(R.string.matter_share_hint), color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
    Gap(20)
    m.code?.let { code ->
        Text(stringResource(R.string.matter_share_code), color = Muted, style = MaterialTheme.typography.titleMedium)
        Gap(6)
        Text(formatCode(code), style = Mono.copy(fontSize = 40.sp, color = Accent))
        Gap(12)
    }
    m.message?.let { msg ->
        Row(
            Modifier.widthIn(max = 640.dp).clip(RoundedCornerShape(14.dp)).background(Panel).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(if (m.error) Bad else if (busy) Accent else Good, 10)
            HGap(12)
            Text(msg, color = if (m.error) Bad else Fg, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun CodeField(enabled: Boolean, onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = { if (enabled && text.count { it.isDigit() } >= 11) { keyboard?.hide(); onSubmit(text) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = text,
            onValueChange = { v -> text = v.filter { it.isDigit() || it == '-' || it == ' ' }.take(26) },
            singleLine = true,
            enabled = enabled,
            textStyle = Mono.copy(color = Fg, fontSize = 22.sp),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.width(300.dp).height(FIELD_HEIGHT)
                .onFocusChanged { focused = it.isFocused }
                .clip(RoundedCornerShape(12.dp))
                .background(Panel)
                .border(2.dp, if (focused) Accent else Line, RoundedCornerShape(12.dp))
                .padding(horizontal = 16.dp),
            decorationBox = { inner ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text("0000-000-0000", style = Mono.copy(fontSize = 22.sp), color = Muted)
                    inner()
                }
            },
        )
        HGap(12)
        Button(
            onClick = submit,
            modifier = Modifier.height(FIELD_HEIGHT),
            shape = ButtonDefaults.shape(RoundedCornerShape(12.dp)),
        ) {
            Box(Modifier.height(FIELD_HEIGHT - 20.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.matter_connect))
            }
        }
    }
}

private val FIELD_HEIGHT = 56.dp

/** 11 digits as Matter writes them: 1234-567-8901; anything else as it is. */
internal fun formatCode(code: String): String =
    if (code.length == 11 && code.all { it.isDigit() }) "${code.take(4)}-${code.substring(4, 7)}-${code.takeLast(4)}" else code
