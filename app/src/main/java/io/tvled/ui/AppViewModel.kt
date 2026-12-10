package io.tvled.ui

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.tvled.App
import io.tvled.R
import io.tvled.data.Lamp
import io.tvled.data.MatterLight
import io.tvled.data.Settings
import io.tvled.data.Zone
import io.tvled.data.step
import io.tvled.data.stepOrOff
import io.tvled.data.matterOnlyId
import io.tvled.data.needsKey
import io.tvled.data.withLights
import io.tvled.data.chosen
import io.tvled.data.lamp
import io.tvled.data.withLamp
import io.tvled.keypage.Html
import io.tvled.keypage.KeyPage
import io.tvled.matter.MatterException
import io.tvled.matter.Matter
import io.tvled.matter.MatterApi
import io.tvled.matter.MatterLink
import io.tvled.matter.ShareCode
import io.tvled.matter.Stage
import io.tvled.service.AmbientRuntime
import io.tvled.service.AmbientService
import io.tvled.service.ConsentActivity
import io.tvled.service.Phase
import io.tvled.service.Trial
import io.tvled.service.Tryout
import io.tvled.update.Updates
import io.tvled.yandex.Hsv
import io.tvled.yandex.LampCommand
import io.tvled.yandex.Light
import io.tvled.yandex.TokenText
import io.tvled.yandex.YandexApi
import io.tvled.yandex.YandexIot
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class KeyPhase { WAITING, CHECKING, ACCEPTED, EXPIRED, NO_NETWORK }

data class KeyUi(
    val url: String? = null,
    val secondsLeft: Int = 0,
    val phase: KeyPhase = KeyPhase.WAITING,
    val message: String? = null,
    val error: Boolean = false,
)

/**
 * The Matter screen: which light is busy and, for a new light, at which [stage]; the last result: a message (with
 * the technical [detail] of an error), or a code for another app and its QR text.
 */
data class MatterUi(
    val busy: String? = null,
    val message: String? = null,
    val error: Boolean = false,
    val detail: String? = null,
    val code: String? = null,
    val qr: String? = null,
    /** Until when (HH:mm) the code works. */
    val until: String? = null,
    val stage: Stage? = null,
    /** Joining a new light failed (not something else on the screen): offer to try again. */
    val newFailed: Boolean = false,
)

/** A new light's code and Wi-Fi, typed on the phone. The password lives only in memory, until it's sent. */
class PhoneEntry(val code: String, val ssid: String, val password: String)

/** The phone page for a new light: its address and time left, and what the phone sent. */
data class WifiPageUi(
    val url: String? = null,
    val secondsLeft: Int = 0,
    val entry: PhoneEntry? = null,
)

sealed interface LampsUi {
    data object Loading : LampsUi
    data class Loaded(val lights: List<Light>) : LampsUi
    data class Failed(val message: String) : LampsUi
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = App.store(app)
    val settings: StateFlow<Settings> = store.settings
    val hasToken: StateFlow<Boolean> = store.hasToken
    val status = AmbientRuntime.status

    private val _key = MutableStateFlow(KeyUi())
    val key: StateFlow<KeyUi> = _key.asStateFlow()
    private var page: KeyPage? = null
    private var ticker: Job? = null

    private val _wifiPage = MutableStateFlow(WifiPageUi())
    val wifiPage: StateFlow<WifiPageUi> = _wifiPage.asStateFlow()
    private var wifiPageServer: KeyPage? = null
    private var wifiTicker: Job? = null

    private val _lamps = MutableStateFlow<LampsUi>(LampsUi.Loading)
    val lamps: StateFlow<LampsUi> = _lamps.asStateFlow()

    private val _matter = MutableStateFlow(MatterUi())
    val matter: StateFlow<MatterUi> = _matter.asStateFlow()

    private fun str(@StringRes id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    // ---- the backlight ----

    /** null when it started; otherwise the screen where the person still has to set something up. */
    fun toggle(): Screen? {
        val running = status.value.phase.let { it == Phase.RUNNING || it == Phase.PAUSED || it == Phase.STARTING }
        if (running) {
            AmbientService.stop(getApplication())
            return null
        }
        val s = settings.value
        // A light on Matter needs no Yandex key; with no lights yet, a new one can come over Bluetooth.
        if (s.chosen.isEmpty()) return if (hasToken.value || Matter.supported) Screen.LAMPS else Screen.KEY
        if (!hasToken.value && s.needsKey(Matter.supported)) return Screen.KEY
        ConsentActivity.launch(getApplication())
        return null
    }

    fun update(transform: (Settings) -> Settings) = store.update(transform)

    /** Shows a setting just changed on the lights for a few seconds. */
    fun tryOut(trial: Trial) = Tryout.show(getApplication(), trial)

    // ---- the key ----

    fun openKeyPage() {
        closeKeyPage()
        val p = KeyPage.open(getApplication(), ::checkKey) { accepted ->
            if (!accepted) _key.update { if (it.phase == KeyPhase.ACCEPTED) it else it.copy(phase = KeyPhase.EXPIRED) }
        }
        if (p == null) {
            _key.value = KeyUi(phase = KeyPhase.NO_NETWORK, message = str(R.string.key_tv_offline), error = true)
            return
        }
        page = p
        _key.value = KeyUi(url = p.url, secondsLeft = (KeyPage.LIFETIME_MS / 1000).toInt())
        ticker = viewModelScope.launch {
            while (isActive) {
                val left = ((p.expiresAt - SystemClock.elapsedRealtime()) / 1000).toInt().coerceAtLeast(0)
                _key.update { it.copy(secondsLeft = left) }
                if (left == 0) break
                delay(1000)
            }
        }
    }

    fun closeKeyPage() {
        ticker?.cancel()
        page?.close()
        page = null
    }

    /** Typed with the remote. */
    fun submitTyped(text: String) {
        viewModelScope.launch {
            _key.update { it.copy(phase = KeyPhase.CHECKING, message = null, error = false) }
            withContext(Dispatchers.IO) { checkKey(text) }
        }
    }

    fun removeKey() {
        store.setToken(null)
        // Without the cloud, every light on Matter takes its colors over Matter.
        store.update { s -> s.copy(lamps = s.lamps.map { if (it.cloudColors) it.copy(cloudColors = false) else it }) }
        AmbientService.stop(getApplication())
        _key.update { it.copy(phase = KeyPhase.WAITING, message = str(R.string.key_removed), error = false) }
    }

    /** Called both from the phone page (on its thread) and from the remote. */
    private fun checkKey(raw: String): KeyPage.Reply {
        _key.update { it.copy(phase = KeyPhase.CHECKING, message = null, error = false) }
        val token = TokenText.clean(raw)
        val reply = if (token == null) {
            KeyPage.Reply(false, str(R.string.key_not_token))
        } else try {
            val lights = YandexApi.of(token).lights()
            store.setToken(token)
            if (settings.value.lamps.isEmpty() && lights.size == 1) {
                store.update { it.copy(lamps = listOf(Lamp(lights[0].id, lights[0].name))) }
            }
            _lamps.value = LampsUi.Loaded(lights)
            val found = if (lights.isEmpty()) str(R.string.key_found_none)
            else getApplication<Application>().resources.getQuantityString(R.plurals.key_found, lights.size, lights.size)
            KeyPage.Reply(true, str(R.string.key_accepted, found))
        } catch (e: YandexIot.HttpError) {
            KeyPage.Reply(false, if (e.unauthorized) str(R.string.key_rejected) else str(R.string.key_yandex_error, e.message.orEmpty()))
        } catch (e: IOException) {
            KeyPage.Reply(false, str(R.string.key_unreachable, e.message.orEmpty()))
        }
        _key.update {
            it.copy(
                phase = if (reply.ok) KeyPhase.ACCEPTED else KeyPhase.WAITING,
                message = reply.message,
                error = !reply.ok,
            )
        }
        if (reply.ok) {
            ticker?.cancel()
        }
        return reply
    }

    // ---- apps with a scene of their own ----

    /** An app on the TV: its package and its name. */
    data class TvApp(val pkg: String, val label: String)

    private val _apps = MutableStateFlow<List<TvApp>?>(null)
    val apps: StateFlow<List<TvApp>?> = _apps.asStateFlow()

    /** The TV's apps (the ones on its home screen), those with a scene first, then by name. */
    fun loadApps() {
        val app = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val pm = app.packageManager
            val found = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).flatMap { category ->
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            }
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .filter { it.first != app.packageName }
                .distinctBy { it.first }
                .map { TvApp(it.first, it.second) }
            val rules = settings.value.appScenes
            _apps.value = found.sortedWith(compareBy({ it.pkg !in rules }, { it.label.lowercase() }))
        }
    }

    /** ◀ ▶ on an app: "as usual" and the scenes, in a loop. */
    fun stepApp(pkg: String, dir: Int) {
        val next = settings.value.appScenes[pkg].stepOrOff(dir)
        store.update { s -> s.copy(appScenes = if (next == null) s.appScenes - pkg else s.appScenes + (pkg to next)) }
        Tryout.showScene(getApplication(), next)
    }

    // ---- updates ----

    val update = Updates.state
    val installedVersion: String = Updates.installedVersion(app)

    /** OK on *Updates*: installs a ready update, otherwise checks now. */
    fun updateNow() {
        val app = getApplication<Application>()
        if (Updates.state.value.busy) return
        val ready = Updates.ready(app)
        viewModelScope.launch(Dispatchers.IO) { if (ready) Updates.install(app) else Updates.check(app) }
    }

    /** The home screen says once per version that an update is ready (the week's check found it). */
    fun tellUpdateOnce(): String? {
        val app = getApplication<Application>()
        val s = Updates.state.value
        if (!Updates.ready(app, s)) return null
        val prefs = app.getSharedPreferences("update", 0)
        if (prefs.getString("told", null) == s.version) return null
        prefs.edit { putString("told", s.version) }
        return s.version
    }

    // ---- the lights ----

    fun loadLamps() {
        val token = store.token() ?: return run { _lamps.value = LampsUi.Failed(str(R.string.lights_need_key)) }
        if (_lamps.value !is LampsUi.Loaded) _lamps.value = LampsUi.Loading
        viewModelScope.launch {
            _lamps.value = try {
                val lights = withContext(Dispatchers.IO) { YandexApi.of(token).lights() }
                // Pick up the current names of the chosen lights, and drop those deleted in Yandex.
                store.update { it.withLights(lights.associate { l -> l.id to l.name }) }
                LampsUi.Loaded(lights)
            } catch (e: YandexIot.HttpError) {
                LampsUi.Failed(if (e.unauthorized) str(R.string.msg_key_rejected) else str(R.string.key_yandex_error, e.message.orEmpty()))
            } catch (e: IOException) {
                LampsUi.Failed(str(R.string.msg_no_connection))
            }
        }
    }

    // ---- Matter ----

    /**
     * Joins the light [lampId] ([name]) to TV LED's Matter fabric with the code of a window another admin opened. A
     * Yandex light TV LED didn't know yet becomes known, out of the backlight until the person puts it in.
     */
    fun linkMatter(lampId: String, name: String, code: String) = matterJob(lampId, R.string.matter_connecting) { link ->
        val light = link.commission(code.filter { it.isDigit() }.ifEmpty { code.trim() })
        store.update { s ->
            if (s.lamp(lampId) != null) s.withLamp(lampId) { it.copy(matter = light) }
            else s.copy(lamps = s.lamps + Lamp(lampId, name, matter = light, active = false))
        }
        MatterUi(message = str(R.string.matter_connected))
    }

    /** Opens a window on the light for another app and shows its code. */
    fun shareMatter(lampId: String) = matterJob(lampId, R.string.matter_opening) { link ->
        val light = settings.value.lamp(lampId)?.matter ?: return@matterJob MatterUi()
        shareCode(link, light)
    }

    /** The codes given out, per node, while their windows are open: shown again rather than opening another. */
    private val codes = HashMap<Long, Pair<ShareCode, Long>>()

    /** A code for [light]: the one given out, while its window is still open for a while, or a new one. */
    private suspend fun shareCode(link: MatterApi, light: MatterLight): MatterUi {
        val now = System.currentTimeMillis()
        val (code, until) = codes[light.node]?.takeIf { it.second - now > 60_000 }
            ?: (link.share(light) to now + MatterLink.SHARE_WINDOW_S * 1000L).also { codes[light.node] = it }
        val time = android.text.format.DateFormat.getTimeFormat(getApplication()).format(java.util.Date(until))
        return MatterUi(code = code.manual, qr = code.qr, until = time)
    }

    /**
     * Colors for [lampId] go through Yandex again (a light on Matter only is forgotten); TV LED leaves the light's
     * admins if it can reach it.
     */
    fun unlinkMatter(lampId: String) = matterJob(lampId, R.string.matter_disconnecting) { link ->
        val lamp = settings.value.lamp(lampId)
        val light = lamp?.matter
        store.update { s ->
            s.copy(lamps = s.lamps.mapNotNull {
                if (it.id != lampId) it else if (it.matterOnly) null
                else it.copy(matter = null, cloudColors = false, localScenes = false)
            })
        }
        if (light != null) link.forget(light)
        MatterUi(message = if (lamp?.matterOnly == true) str(R.string.matter_removed, lamp.name) else str(R.string.matter_disconnected))
    }

    /**
     * Joins a new (reset) light over Bluetooth with the code from its box, gives it the Wi-Fi, and opens a window
     * for Yandex right away. It waits in [Settings.newMatter] until it's tied to a chosen light.
     */
    fun commissionNewMatter(code: String, ssid: String, password: String) = matterJob(
        NEW_LIGHT, R.string.matter_new_connecting, failed = { it.copy(newFailed = true) },
    ) { link ->
        val stage = { st: Stage -> _matter.update { if (it.busy == NEW_LIGHT) it.copy(stage = st) else it } }
        val light = link.commissionNew(code, ssid, password, stage)
        store.update { it.copy(newMatter = light) }
        stage(Stage.SHARE)
        runCatching { shareCode(link, light) }.getOrDefault(MatterUi())
    }

    /** A new window on the light joined over Bluetooth, for Yandex. */
    fun shareNewMatter() = matterJob(NEW_LIGHT, R.string.matter_opening) { link ->
        val light = settings.value.newMatter ?: return@matterJob MatterUi()
        shareCode(link, light)
    }

    /**
     * Ties the light joined over Bluetooth to the Yandex light [id] ([name]): its colors go over Matter from now on.
     * A light not chosen yet joins the choice, in the zone of a gone light of the same name (the one it replaces).
     */
    fun bindNewMatter(id: String, name: String) {
        store.update { s ->
            val light = s.newMatter ?: return@update s
            val lamps = if (s.lamps.any { it.id == id }) s.lamps.map { if (it.id == id) it.copy(matter = light) else it }
            else s.lamps + Lamp(id, name, s.gone.lastOrNull { it.name == name }?.zone ?: Zone.ALL, light)
            s.copy(lamps = lamps, newMatter = null)
        }
        _matter.value = MatterUi(message = str(R.string.matter_bound, name))
    }

    /** Uses the light joined over Bluetooth on Matter alone, without Yandex: it joins the choice. Returns its id. */
    fun useNewMatterAlone(): String? {
        val light = settings.value.newMatter ?: return null
        val id = matterOnlyId(light)
        store.update { s ->
            s.copy(lamps = s.lamps.filterNot { it.id == id } + Lamp(id, str(R.string.matter_light_name), matter = light), newMatter = null)
        }
        _matter.value = MatterUi(message = str(R.string.matter_alone_done))
        return id
    }

    /**
     * Ties the light on Matter only [lampId] to the Yandex light [id] ([name]) it was added as: the same light,
     * with its zone, now with its Yandex name (and its Yandex scenes nowhere: Matter lights play TV LED's own).
     */
    fun bindAlone(lampId: String, id: String, name: String) {
        store.update { s ->
            if (s.lamps.none { it.id == lampId }) return@update s
            s.copy(lamps = s.lamps.filterNot { it.id == id }.map { if (it.id == lampId) it.copy(id = id, name = name) else it })
        }
        _matter.value = MatterUi(message = str(R.string.matter_bound, name))
    }

    /** Forgets a light that is no longer in Yandex; TV LED leaves its admins if it still can reach it. */
    fun removeGone(id: String) {
        val lamp = settings.value.gone.firstOrNull { it.id == id } ?: return
        store.update { s -> s.copy(gone = s.gone.filterNot { it.id == id }) }
        val light = lamp.matter ?: return
        viewModelScope.launch { withContext(Dispatchers.IO) { Matter.get(getApplication()) }?.forget(light) }
    }

    /**
     * Opens the phone page for a new light: its code, the Wi-Fi network and password. What the phone sends lands in
     * [wifiPage] (`entry`), for the screen to fill its fields and, with a code, to start right away.
     */
    fun openWifiPage() {
        closeWifiPage()
        val ssid = currentWifi()
        val p = KeyPage.open(getApplication(), { Html.wifiForm(it, ssid) }, { field ->
            val code = field("code").filter { it.isDigit() }
            val net = field("ssid").trim()
            val password = field("password")
            when {
                code.isNotEmpty() && code.length != 11 && code.length != 21 -> KeyPage.Reply(false, str(R.string.matter_phone_bad_code))
                net.isEmpty() || net.toByteArray().size > 32 -> KeyPage.Reply(false, str(R.string.matter_phone_bad_ssid))
                password.isNotEmpty() && password.length !in 8..64 -> KeyPage.Reply(false, str(R.string.matter_phone_bad_password))
                else -> {
                    _wifiPage.update { it.copy(entry = PhoneEntry(code, net, password)) }
                    KeyPage.Reply(true, str(if (code.isEmpty()) R.string.matter_phone_got else R.string.matter_phone_started))
                }
            }
        }) { _ -> _wifiPage.update { it.copy(url = null, secondsLeft = 0) } } ?: return
        wifiPageServer = p
        _wifiPage.value = WifiPageUi(url = p.url, secondsLeft = (KeyPage.LIFETIME_MS / 1000).toInt())
        wifiTicker = viewModelScope.launch {
            while (isActive) {
                val left = ((p.expiresAt - SystemClock.elapsedRealtime()) / 1000).toInt().coerceAtLeast(0)
                _wifiPage.update { if (it.url == p.url) it.copy(secondsLeft = left) else it }
                if (left == 0) break
                delay(1000)
            }
        }
    }

    /** The screen took what the phone sent: forget it (the password too). */
    fun takePhoneEntry() = _wifiPage.update { it.copy(entry = null) }

    fun closeWifiPage() {
        wifiTicker?.cancel()
        wifiPageServer?.close()
        wifiPageServer = null
        _wifiPage.value = WifiPageUi()
    }

    /** The Wi-Fi network the TV is on, to offer to a new light; empty if Android won't say. */
    fun currentWifi(): String {
        val wifi = getApplication<Application>().getSystemService(android.net.wifi.WifiManager::class.java)
        @Suppress("DEPRECATION")
        val ssid = runCatching { wifi?.connectionInfo?.ssid }.getOrNull().orEmpty()
        return ssid.removeSurrounding("\"").takeUnless { it == "<unknown ssid>" }.orEmpty()
    }

    fun clearMatterMessage() = _matter.update { if (it.busy == null) MatterUi() else it }

    private fun matterJob(
        lampId: String,
        @StringRes progress: Int,
        failed: (MatterUi) -> MatterUi = { it },
        work: suspend (MatterApi) -> MatterUi,
    ) {
        if (_matter.value.busy != null) return
        _matter.value = MatterUi(busy = lampId, message = str(progress))
        viewModelScope.launch {
            _matter.value = try {
                val link = withContext(Dispatchers.IO) { Matter.get(getApplication()) }
                    ?: throw MatterException(str(R.string.matter_unsupported))
                work(link)
            } catch (e: MatterException) {
                val hint = when (e.hint) {
                    MatterException.Hint.BLUETOOTH_OFF -> R.string.matter_hint_bluetooth
                    MatterException.Hint.NOT_FOUND -> R.string.matter_hint_window
                    MatterException.Hint.NOT_FOUND_BLE -> R.string.matter_hint_pairing_mode
                    MatterException.Hint.BLE_CONNECT -> R.string.matter_hint_closer
                    MatterException.Hint.WIFI -> R.string.matter_hint_wifi
                    null -> null
                }
                failed(MatterUi(message = hint?.let { str(it) } ?: str(R.string.matter_failed, e.message.orEmpty()), error = true,
                    detail = e.message.takeIf { hint != null }))
            }
        }
    }

    /** Puts the light [id] ([name]) in the backlight or takes it out; one taken out stays known. */
    fun toggleLamp(id: String, name: String) = store.update { s ->
        if (s.lamp(id) != null) s.withLamp(id) { it.copy(active = !it.active) }
        else s.copy(lamps = s.lamps + Lamp(id, name))
    }

    /** On Matter and in Yandex: colors through the cloud ([cloud]) or over Matter. */
    fun setCloudColors(id: String, cloud: Boolean) = store.update { s -> s.withLamp(id) { it.copy(cloudColors = cloud) } }

    /** On Matter and in Yandex: TV LED's own scenes over Matter ([own]) or Yandex's through the cloud. */
    fun setLocalScenes(id: String, own: Boolean) = store.update { s -> s.withLamp(id) { it.copy(localScenes = own) } }

    /**
     * Makes the light show itself, to tell which one it is: over Matter it blinks on its own; through the cloud it
     * turns bright blue for a moment and goes back as it was ([light]: what Yandex says of it now).
     */
    fun blink(lampId: String, light: Light?) {
        val lamp = settings.value.lamp(lampId)
        val matter = lamp?.matter
        if (matter != null) return matterJob(lampId, R.string.light_blinking) { link ->
            link.identify(matter, 6)
            MatterUi(message = str(R.string.light_blinked))
        }
        val token = store.token() ?: return
        val was = light?.state ?: return
        if (_matter.value.busy != null) return
        _matter.value = MatterUi(busy = lampId, message = str(R.string.light_blinking))
        viewModelScope.launch {
            _matter.value = try {
                withContext(Dispatchers.IO) {
                    val api = YandexApi.of(token)
                    api.send(listOf(LampCommand(lampId, on = true, hsv = Hsv(210, 100, 100), brightness = 100)))
                    delay(2_500)
                    api.send(listOf(LampCommand(lampId, on = was.on ?: true, hsv = was.hsv, temperatureK = was.temperatureK,
                        brightness = was.brightness, scene = was.scene)))
                }
                MatterUi(message = str(R.string.light_blinked))
            } catch (e: IOException) {
                MatterUi(message = str(R.string.key_yandex_error, e.message.orEmpty()), error = true)
            }
        }
    }

    fun stepZone(id: String, dir: Int) = store.update { s ->
        s.withLamp(id) { it.copy(zone = it.zone.step(dir)) }
    }

    /** A light's share of the brightness, in steps of 10%; shown on that light for a few seconds. */
    fun stepLampBrightness(id: String, dir: Int) {
        store.update { s -> s.withLamp(id) { it.copy(brightness = (it.brightness + 10 * dir).coerceIn(10, 100)) } }
        Tryout.showLamp(getApplication(), id, Trial.MAX_BRIGHTNESS)
    }

    /** A light's own white balance step; shown on that light for a few seconds. */
    fun stepLampWhite(id: String, dir: Int) {
        store.update { s -> s.withLamp(id) { it.copy(whiteBalance = (it.whiteBalance + dir).coerceIn(-3, 3)) } }
        Tryout.showLamp(getApplication(), id, Trial.WHITE_BALANCE)
    }

    override fun onCleared() {
        closeKeyPage()
        closeWifiPage()
    }
}

/** For the preview: which zones are in use at all. */
fun Settings.usedZones(): Set<Zone> = chosen.map { it.zone }.toSet()

/** The Matter screen's entry for a new light over Bluetooth, in place of a light's id. */
const val NEW_LIGHT = "+new"
