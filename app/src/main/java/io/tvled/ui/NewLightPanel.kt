@file:OptIn(ExperimentalTvMaterial3Api::class)

package io.tvled.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.OutlinedButtonDefaults
import androidx.tv.material3.Text
import io.tvled.R
import io.tvled.data.Settings
import io.tvled.matter.Stage
import io.tvled.yandex.Light
import kotlinx.coroutines.delay

@Composable
private fun idText(id: String) = stringResource(R.string.matter_id, id.take(8))

private enum class NewPhase { INPUT, PROGRESS, FAILED, DONE }

/**
 * A new (reset) light over Bluetooth, one step on screen at a time: its code and the Wi-Fi to give it (from the
 * phone, through a QR code to a page on the LAN where a password manager can fill the password, or with the
 * remote); then the progress; then a code to add it back to Yandex, and the choice of its Yandex light.
 */
@Composable
internal fun NewLightPanel(
    vm: AppViewModel,
    s: Settings,
    m: MatterUi,
    yandex: LampsUi,
    newItem: FocusRequester,
    focusOnOpen: Boolean,
    onBound: (String) -> Unit,
) {
    val busy = m.busy != null
    val context = LocalContext.current
    val needed = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    fun granted() = needed.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    var allowed by remember { mutableStateOf(granted()) }
    var code by remember { mutableStateOf("") }
    var ssid by rememberSaveable { mutableStateOf(vm.currentWifi()) }
    var password by remember { mutableStateOf("") }
    var remote by rememberSaveable { mutableStateOf(false) }
    var again by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = granted()
        if (ssid.isEmpty()) {
            ssid = vm.currentWifi()
            if (ssid.isNotEmpty()) vm.openWifiPage() // again, with the network's name filled in
        }
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(needed) }
    DisposableEffect(Unit) {
        vm.openWifiPage()
        onDispose { vm.closeWifiPage() }
    }
    val page by vm.wifiPage.collectAsStateWithLifecycle()
    // Read when called, not when drawn: the phone's entry fills the fields and starts in the same step.
    fun ready() = allowed && (code.length == 11 || code.length == 21) && ssid.isNotBlank()
    val start = {
        if (vm.matter.value.busy == null && ready()) {
            again = false
            vm.commissionNewMatter(code, ssid, password)
        }
    }
    LaunchedEffect(page.entry) {
        val e = page.entry ?: return@LaunchedEffect
        if (e.code.isNotEmpty()) code = e.code
        ssid = e.ssid
        password = e.password
        vm.takePhoneEntry()
        if (e.code.isNotEmpty() && ready()) start() else remote = true // something missing: show the fields
    }
    val phase = when {
        m.busy == NEW_LIGHT -> NewPhase.PROGRESS
        m.newFailed -> NewPhase.FAILED
        s.newMatter != null && !again -> NewPhase.DONE
        else -> NewPhase.INPUT
    }
    val primary = remember { FocusRequester() }
    val codeFocus = remember { FocusRequester() }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(phase) {
        val first = !opened
        opened = true
        when (phase) {
            NewPhase.PROGRESS -> runCatching { newItem.requestFocus() } // the buttons are gone
            NewPhase.FAILED, NewPhase.DONE -> runCatching { primary.requestFocus() }
            NewPhase.INPUT -> {
                // "Start" is gone, or the previous step's buttons are: the focus goes to the first way.
                // Not when the person only passes by the item in the list.
                if (!first || focusOnOpen) {
                    withFrameNanos { }
                    // Back from a failure to change the code: straight to it.
                    runCatching { (if (remote && !first) codeFocus else primary).requestFocus() }
                }
                if (vm.wifiPage.value.url == null) vm.openWifiPage() // it closes once it took a code
            }
        }
    }

    when (phase) {
        NewPhase.INPUT -> {
            Text(stringResource(R.string.matter_new), style = MaterialTheme.typography.headlineSmall)
            Gap(8)
            Step(1, stringResource(R.string.matter_new_step1))
            Step(2, stringResource(R.string.matter_new_step2))
            Gap(14)
            if (!allowed) {
                Text(stringResource(R.string.matter_permission), color = Bad, style = MaterialTheme.typography.titleMedium)
                Gap(8)
                OutlinedButton(onClick = { ask.launch(needed) }) { Text(stringResource(R.string.matter_allow)) }
                Gap(16)
            }
            // One way at a time, chosen at the top: the choice stays in reach whichever is open.
            Row {
                ModeButton(Glyphs.Phone, R.string.matter_phone, on = !remote, Modifier.focusRequester(primary)) { remote = false }
                HGap(12)
                ModeButton(Glyphs.Remote, R.string.matter_remote, on = remote) { remote = true }
            }
            Gap(16)
            if (!remote) {
                PhoneBlock(page, vm::openWifiPage)
            } else {
                RemoteFields(code, { code = it }, ssid, { ssid = it }, password, { password = it }, enabled = !busy, codeFocus, onDone = start)
                Gap(14)
                ConnectButton(enabled = ready(), onClick = start)
            }
            if (s.newMatter != null) {
                Gap(16)
                OutlinedButton(onClick = { again = false }) { Text(stringResource(R.string.matter_new_back)) }
            }
        }
        NewPhase.PROGRESS -> Progress(m.stage)
        NewPhase.FAILED -> {
            Text(stringResource(R.string.matter_new_failed), color = Bad, style = MaterialTheme.typography.headlineSmall)
            Gap(10)
            Text(m.message.orEmpty(), style = MaterialTheme.typography.titleMedium)
            m.detail?.let {
                Gap(6)
                Text(it, color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Gap(18)
            Row {
                Button(onClick = { vm.clearMatterMessage(); if (ready()) start() else remote = true }, modifier = Modifier.focusRequester(primary)) {
                    Text(stringResource(R.string.matter_retry))
                }
                HGap(12)
                OutlinedButton(onClick = {
                    vm.clearMatterMessage()
                    remote = true
                    if (page.url == null) vm.openWifiPage()
                }) { Text(stringResource(R.string.matter_change)) }
            }
        }
        NewPhase.DONE -> DonePanel(vm, s, m, yandex, primary, onBound = onBound, onAnother = { again = true; vm.clearMatterMessage() })
    }
}

/** The QR code to the phone page, and what to do with it. */
@Composable
private fun PhoneBlock(page: WifiPageUi, renew: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val url = page.url
        Box(
            Modifier.size(140.dp).clip(RoundedCornerShape(14.dp)).background(if (url != null) Color.White else Panel).padding(9.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (url != null) QrCode(url, Modifier.fillMaxSize())
            else Icon(Glyphs.Phone, null, Modifier.size(52.dp), tint = Muted)
        }
        HGap(18)
        Column {
            Text(
                stringResource(if (url != null) R.string.matter_phone_help else R.string.matter_phone_closed),
                color = Muted, style = MaterialTheme.typography.bodyMedium,
            )
            if (url != null) {
                Gap(10)
                Text(stringResource(R.string.matter_phone_address), color = Muted, style = MaterialTheme.typography.bodySmall)
                Text(url, style = Mono.copy(fontSize = 16.sp, color = Accent))
                Gap(6)
                Text(
                    stringResource(R.string.key_time_left, page.secondsLeft / 60, page.secondsLeft % 60),
                    color = Muted, style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Gap(8)
                OutlinedButton(onClick = renew) { Text(stringResource(R.string.matter_phone_renew)) }
            }
        }
    }
}

/** One of the ways to type a new light's code and Wi-Fi: filled while it's the one on screen. */
@Composable
private fun ModeButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector, text: Int, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        Icon(icon, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(text))
    }
    // One button whose look changes: swapping Button for OutlinedButton would drop the focus.
    OutlinedButton(
        onClick = onClick, modifier = modifier,
        colors = if (on) ButtonDefaults.colors() else OutlinedButtonDefaults.colors(),
        border = if (on) ButtonDefaults.border() else OutlinedButtonDefaults.border(),
    ) { content() }
}

@Composable
private fun RemoteFields(
    code: String, onCode: (String) -> Unit,
    ssid: String, onSsid: (String) -> Unit,
    password: String, onPassword: (String) -> Unit,
    enabled: Boolean,
    codeFocus: FocusRequester,
    onDone: () -> Unit,
) {
    Label(R.string.matter_code)
    Field(code, { v -> onCode(v.filter { it.isDigit() }.take(21)) }, "0000-000-0000", enabled = enabled,
        keyboard = KeyboardType.Number, transformation = CodeDashes, next = true, requester = codeFocus)
    Gap(10)
    Label(R.string.matter_wifi)
    Field(ssid, { onSsid(it.take(32)) }, "", enabled = enabled, width = 360.dp, mono = false, next = true)
    Gap(10)
    Label(R.string.matter_password)
    Field(password, { onPassword(it.take(64)) }, "", enabled = enabled, width = 360.dp, mono = false, secret = true, onDone = onDone)
    Gap(6)
    Text(stringResource(R.string.matter_password_note), color = Muted, style = MaterialTheme.typography.bodySmall)
}

/** The steps of joining a new light: done, the one going on (blinking), and those still ahead. */
@Composable
private fun Progress(stage: Stage?) {
    Text(stringResource(R.string.matter_new_progress), style = MaterialTheme.typography.headlineSmall)
    Gap(6)
    Text(stringResource(R.string.matter_new_progress_help), color = Muted, style = MaterialTheme.typography.bodyMedium)
    Gap(18)
    val now = stage?.ordinal ?: 0
    val blink by rememberInfiniteTransition(label = "stage").animateFloat(
        initialValue = 1f, targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "blink",
    )
    Stage.entries.forEach { st ->
        val done = st.ordinal < now
        val current = st.ordinal == now
        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(26.dp).clip(CircleShape)
                    .background(if (done) Good else if (current) Accent.copy(alpha = 0.25f) else Color(0x22FFFFFF)),
                contentAlignment = Alignment.Center,
            ) {
                if (done) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = Bg)
                else if (current) Box(Modifier.size(10.dp).alpha(blink).clip(CircleShape).background(Accent))
            }
            HGap(14)
            Text(
                stringResource(stageText(st)),
                color = if (done || current) Fg else Muted,
                style = if (current) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

private fun stageText(s: Stage) = when (s) {
    Stage.FIND -> R.string.matter_stage_find
    Stage.CONNECT -> R.string.matter_stage_connect
    Stage.SECURE -> R.string.matter_stage_secure
    Stage.WIFI -> R.string.matter_stage_wifi
    Stage.JOIN -> R.string.matter_stage_join
    Stage.SHARE -> R.string.matter_stage_share
}

/**
 * The new light is on the Wi-Fi and in TV LED: a code (and QR code) to add it to Yandex, then the choice of the
 * Yandex light it became, which ties it (and adds it to the chosen lights). The Yandex list refreshes by itself.
 */
@Composable
private fun DonePanel(
    vm: AppViewModel,
    s: Settings,
    m: MatterUi,
    yandex: LampsUi,
    primary: FocusRequester,
    onBound: (String) -> Unit,
    onAnother: () -> Unit,
) {
    val busy = m.busy != null
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(Good), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = Bg)
        }
        HGap(12)
        Text(stringResource(R.string.matter_new_done), style = MaterialTheme.typography.headlineSmall)
    }
    Gap(12)
    Step(1, stringResource(R.string.matter_new_yandex))
    Gap(6)
    if (m.code != null) {
        ShareCodeView(m)
        OutlinedButton(onClick = { if (!busy) vm.shareNewMatter() }) { Text(stringResource(R.string.matter_new_code_again)) }
    } else {
        Button(onClick = { if (!busy) vm.shareNewMatter() }, modifier = Modifier.focusRequester(primary)) {
            Text(stringResource(R.string.matter_new_share))
        }
        if (m.message != null) {
            Gap(10)
            Outcome(m)
        }
    }
    Gap(18)
    Step(2, stringResource(R.string.matter_new_pick))
    Gap(6)
    YandexChoice(vm, s, yandex, focusFirst = primary.takeIf { m.code != null }) { light ->
        vm.bindNewMatter(light.id, light.name); onBound(light.id)
    }
    Gap(14)
    Text(stringResource(R.string.matter_alone_offer), color = Muted, style = MaterialTheme.typography.bodyMedium)
    Gap(8)
    OutlinedButton(onClick = { vm.useNewMatterAlone()?.let(onBound) }) {
        Icon(Glyphs.Wifi, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(R.string.matter_alone_use))
    }
    Gap(12)
    OutlinedButton(onClick = onAnother) { Text(stringResource(R.string.matter_new_another)) }
}

/**
 * The Yandex lights a light on Matter may have become there: those not tied to Matter yet, the ones not chosen
 * first (a light just added is among them). Refreshes by itself.
 */
@Composable
internal fun YandexChoice(vm: AppViewModel, s: Settings, yandex: LampsUi, focusFirst: FocusRequester?, onPick: (Light) -> Unit) {
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            vm.loadLamps()
        }
    }
    val linked = s.lamps.filter { it.matter != null }.map { it.id }.toSet()
    // The lights Yandex had when the code went up: the one just added is the new one, the rest only on request.
    var before by remember { mutableStateOf<Set<String>?>(null) }
    if (before == null && yandex is LampsUi.Loaded) before = yandex.lights.map { it.id }.toSet()
    var all by remember { mutableStateOf(false) }
    when (yandex) {
        LampsUi.NoKey -> Text(stringResource(R.string.lights_need_key), color = Muted, style = MaterialTheme.typography.bodyLarge)
        LampsUi.Loading -> Text(stringResource(R.string.lights_loading), color = Muted, style = MaterialTheme.typography.bodyLarge)
        is LampsUi.Failed -> Text(yandex.message, color = Muted, style = MaterialTheme.typography.bodyLarge)
        is LampsUi.Loaded -> {
            val chosen = s.lamps.map { it.id }.toSet()
            val old = before.orEmpty()
            val candidates = yandex.lights.filter { it.id !in linked }
            val shown = if (all) candidates.sortedBy { it.id in old } else candidates.filter { it.id !in old }
            if (shown.isEmpty()) {
                Text(stringResource(R.string.matter_new_pick_none), color = Muted, style = MaterialTheme.typography.bodyLarge)
            }
            shown.forEachIndexed { i, light ->
                ListItem(
                    selected = false,
                    onClick = { onPick(light) },
                    shape = ListItemDefaults.shape(RoundedCornerShape(14.dp)),
                    modifier = Modifier.widthIn(max = 520.dp)
                        .then(if (i == 0 && focusFirst != null) Modifier.focusRequester(focusFirst) else Modifier),
                    headlineContent = { Text(light.name) },
                    supportingContent = {
                        val parts = listOfNotNull(
                            stringResource(
                                when {
                                    light.id !in old -> R.string.matter_pick_fresh
                                    light.id in chosen -> R.string.matter_pick_chosen
                                    else -> R.string.matter_pick_new
                                },
                            ),
                            light.room,
                            idText(light.id),
                        )
                        Text(parts.joinToString(" · "), color = LocalContentColor.current.copy(alpha = 0.65f))
                    },
                    leadingContent = { Icon(Glyphs.Cloud, null, Modifier.size(22.dp)) },
                )
                Gap(4)
            }
            if (!all && candidates.size > shown.size) {
                Gap(4)
                OutlinedButton(onClick = { all = true }) { Text(stringResource(R.string.matter_pick_all)) }
            }
        }
    }
    Gap(8)
    OutlinedButton(onClick = vm::loadLamps) {
        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp)); HGap(8); Text(stringResource(R.string.refresh))
    }
}

@Composable
private fun Label(res: Int) {
    Text(stringResource(res), color = Muted, style = MaterialTheme.typography.titleSmall)
    Gap(6)
}

/** A code for another app: its QR code to scan with the phone, and the digits to type. */
@Composable
internal fun ShareCodeView(m: MatterUi) {
    val code = m.code ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        m.qr?.let { qr ->
            Box(Modifier.size(170.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp)) {
                QrCode(qr, Modifier.fillMaxSize())
            }
            HGap(20)
        }
        Column {
            Text(
                m.until?.let { stringResource(R.string.matter_share_until, it) } ?: stringResource(R.string.matter_share_code),
                color = Muted, style = MaterialTheme.typography.titleSmall,
            )
            Gap(6)
            Text(formatCode(code), style = Mono.copy(fontSize = 34.sp, color = Accent))
            if (m.qr != null) {
                Gap(6)
                Text(stringResource(R.string.matter_share_scan), color = Muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Gap(12)
}

/** The last message: progress, done or what went wrong. */
@Composable
internal fun Outcome(m: MatterUi) {
    val busy = m.busy != null
    m.message?.let { msg ->
        Row(
            Modifier.widthIn(max = 640.dp).clip(RoundedCornerShape(14.dp)).background(Panel).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(if (m.error) Bad else if (busy) Accent else Good, 10)
            HGap(12)
            Column {
                Text(msg, color = if (m.error) Bad else Fg, style = MaterialTheme.typography.titleMedium)
                m.detail?.let { Text(it, color = Muted, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
internal fun CodeField(enabled: Boolean, onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val submit = { if (enabled && (text.length == 11 || text.length == 21)) onSubmit(text) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Field(text, { v -> text = v.filter { it.isDigit() }.take(21) }, "0000-000-0000",
            enabled = enabled, keyboard = KeyboardType.Number, transformation = CodeDashes, onDone = submit)
        HGap(12)
        ConnectButton(enabled = true, onClick = submit)
    }
}

@Composable
private fun ConnectButton(enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.height(FIELD_HEIGHT),
        shape = ButtonDefaults.shape(RoundedCornerShape(12.dp)),
    ) {
        Box(Modifier.height(FIELD_HEIGHT - 20.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.matter_connect))
        }
    }
}

/** A one-line text field for the remote: the keyboard's Done hides the keyboard (and runs [onDone]). */
@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
    width: Dp = 300.dp,
    mono: Boolean = true,
    secret: Boolean = false,
    keyboard: KeyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
    transformation: VisualTransformation? = null,
    next: Boolean = false,
    requester: FocusRequester? = null,
    onDone: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val keys = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val style = if (mono) Mono.copy(color = Fg, fontSize = 22.sp) else MaterialTheme.typography.titleLarge.copy(color = Fg)
    // The cursor is kept here, so ▶ at the end of the text can leave the field for the button next to it.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        value = field,
        onValueChange = { field = it; if (it.text != value) onChange(it.text) },
        singleLine = true,
        enabled = enabled,
        textStyle = style,
        cursorBrush = SolidColor(Accent),
        visualTransformation = transformation ?: if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        // ➔ on the TV's keyboard: on to the next field, and from the last one, start.
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = if (next) ImeAction.Next else ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }, onDone = { keys?.hide(); onDone() }),
        modifier = Modifier.width(width).height(FIELD_HEIGHT)
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                val atEnd = field.selection.collapsed && field.selection.end >= field.text.length
                // One line: ▲ ▼ would only move the cursor to its ends; on a remote they go to the next field.
                if (e.type != KeyEventType.KeyDown) false
                else when (e.key) {
                    Key.DirectionRight -> atEnd && focus.moveFocus(FocusDirection.Right)
                    Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                    Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                    else -> false
                }
            }
            .clip(RoundedCornerShape(12.dp))
            .background(Panel)
            .border(2.dp, if (focused) Accent else Line, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp),
        decorationBox = { inner ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = Muted))
                inner()
            }
        },
    )
}

private val FIELD_HEIGHT = 56.dp

/** Where Matter's codes have a dash: 1234-567-8901, and a 21-digit one goes on -12345-12345 (before these digits). */
private val DASHES = intArrayOf(4, 7, 11, 16)

/** Digits with the dashes Matter prints them with, as they're typed. */
internal fun dashCode(digits: String): String = buildString {
    digits.forEachIndexed { i, c ->
        if (i in DASHES) append('-')
        append(c)
    }
}

/** Shows the digits typed into a code field with dashes; the cursor skips them. */
internal object CodeDashes : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val n = text.length
        return TransformedText(AnnotatedString(dashCode(text.text)), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + DASHES.count { it < offset }
            override fun transformedToOriginal(offset: Int) =
                (offset - DASHES.withIndex().count { (k, d) -> d < n && d + k < offset }).coerceIn(0, n)
        })
    }
}

/** A code of digits as Matter writes it (1234-567-8901); anything else as it is. */
internal fun formatCode(code: String): String =
    if (code.isNotEmpty() && code.all { it.isDigit() }) dashCode(code) else code
