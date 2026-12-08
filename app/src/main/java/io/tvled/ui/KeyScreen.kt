@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import io.tvled.R

@Composable
fun KeyScreen(vm: AppViewModel, openLamps: () -> Unit) {
    DisposableEffect(Unit) {
        vm.openKeyPage()
        onDispose { vm.closeKeyPage() }
    }
    val k by vm.key.collectAsStateWithLifecycle()
    val hasToken by vm.hasToken.collectAsStateWithLifecycle()
    var typing by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(k.phase == KeyPhase.ACCEPTED) { runCatching { first.requestFocus() } }

    Row(Modifier.fillMaxSize().padding(horizontal = 56.dp, vertical = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        // The QR code and the address for the phone.
        Column(Modifier.weight(0.4f), horizontalAlignment = Alignment.CenterHorizontally) {
            val live = k.url != null && k.phase != KeyPhase.EXPIRED && k.phase != KeyPhase.ACCEPTED
            Box(
                Modifier.size(300.dp).clip(RoundedCornerShape(24.dp))
                    .background(if (live) Color.White else Panel)
                    .padding(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    k.phase == KeyPhase.ACCEPTED -> Icon(Icons.Default.Check, null, Modifier.size(120.dp), tint = Good)
                    live -> QrCode(k.url!!, Modifier.fillMaxSize())
                    else -> Text(
                        stringResource(if (k.phase == KeyPhase.NO_NETWORK) R.string.key_no_network else R.string.key_expired),
                        color = Muted, style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            Gap(18)
            if (live) {
                Text(stringResource(R.string.key_no_camera), color = Muted, style = MaterialTheme.typography.bodySmall)
                Gap(4)
                Text(k.url!!, style = Mono, color = Fg)
                Gap(8)
                Text(
                    stringResource(R.string.key_time_left, k.secondsLeft / 60, k.secondsLeft % 60),
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        HGap(56)

        Column(Modifier.weight(0.6f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            Text(stringResource(R.string.yandex_key), style = MaterialTheme.typography.displaySmall)
            Gap(8)
            Text(
                stringResource(if (hasToken) R.string.key_have_one else R.string.key_intro),
                color = Muted, style = MaterialTheme.typography.bodyLarge,
            )
            Gap(20)
            Step(1, stringResource(R.string.key_step1))
            Step(2, stringResource(R.string.key_step2))
            Step(3, stringResource(R.string.key_step3))
            Gap(16)
            StatusCard(k)
            Gap(20)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (k.phase == KeyPhase.ACCEPTED) {
                    Button(onClick = openLamps, modifier = Modifier.focusRequester(first)) {
                        Text(stringResource(R.string.key_pick_lights))
                    }
                } else {
                    Button(onClick = { typing = !typing }, modifier = Modifier.focusRequester(first)) {
                        Icon(Icons.Default.Edit, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(R.string.key_type))
                    }
                }
                if (k.phase == KeyPhase.EXPIRED || k.phase == KeyPhase.NO_NETWORK) {
                    OutlinedButton(onClick = vm::openKeyPage) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(R.string.key_new_code))
                    }
                }
                if (hasToken) {
                    // The key is a chore to get again: the first press only asks.
                    var asking by remember { mutableStateOf(false) }
                    LaunchedEffect(asking) { if (asking) { delay(4_000); asking = false } }
                    OutlinedButton(onClick = { if (asking) { asking = false; vm.removeKey() } else asking = true }) {
                        Icon(Icons.Default.Delete, null, Modifier.size(18.dp)); HGap(8)
                        Text(stringResource(if (asking) R.string.key_remove_confirm else R.string.key_remove), color = if (asking) Bad else Color.Unspecified)
                    }
                }
            }
            if (typing && k.phase != KeyPhase.ACCEPTED) {
                Gap(16)
                TokenField(onSubmit = { vm.submitTyped(it) })
            }
        }
    }
}

@Composable
internal fun Step(n: Int, text: String) {
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(Color(0x22FFFFFF)),
            contentAlignment = Alignment.Center,
        ) { Text("$n", style = MaterialTheme.typography.labelLarge) }
        HGap(14)
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun StatusCard(k: KeyUi) {
    val (text, color) = when {
        k.phase == KeyPhase.CHECKING -> stringResource(R.string.key_checking) to Accent
        k.message != null -> k.message to if (k.error) Bad else Good
        k.phase == KeyPhase.EXPIRED -> stringResource(R.string.key_expired_long) to Muted
        else -> stringResource(R.string.key_waiting) to Muted
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(color, 10)
        HGap(12)
        Text(text, color = if (color == Muted) Fg else color, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun TokenField(onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val moves = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus(); keyboard?.show() } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = text,
            onValueChange = { text = it.trim() },
            singleLine = true,
            textStyle = Mono.copy(color = Fg),
            cursorBrush = SolidColor(Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onSubmit(text); keyboard?.hide() }),
            modifier = Modifier.weight(1f)
                .focusRequester(focus)
                .onFocusChanged { focused = it.isFocused }
                // One line: ▲ ▼ would only move the cursor; on a remote they leave the field.
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) false
                    else when (e.key) {
                        Key.DirectionDown -> moves.moveFocus(FocusDirection.Down)
                        Key.DirectionUp -> moves.moveFocus(FocusDirection.Up)
                        else -> false
                    }
                }
                .clip(RoundedCornerShape(12.dp))
                .background(Panel)
                .border(2.dp, if (focused) Accent else Line, RoundedCornerShape(12.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            decorationBox = { inner ->
                if (text.isEmpty()) Text("y0_…", style = Mono, color = Muted)
                inner()
            },
        )
        HGap(12)
        Button(onClick = { if (text.isNotBlank()) onSubmit(text) }) { Text(stringResource(R.string.key_check)) }
    }
}
