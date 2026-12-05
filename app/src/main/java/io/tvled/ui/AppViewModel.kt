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
import io.tvled.data.Settings
import io.tvled.data.Zone
import io.tvled.data.step
import io.tvled.data.stepOrOff
import io.tvled.data.withLights
import io.tvled.keypage.KeyPage
import io.tvled.matter.MatterException
import io.tvled.matter.MatterLink
import io.tvled.service.AmbientRuntime
import io.tvled.service.AmbientService
import io.tvled.service.ConsentActivity
import io.tvled.service.Phase
import io.tvled.update.Updates
import io.tvled.yandex.Light
import io.tvled.yandex.TokenText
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

/** The Matter screen: which light is busy, and the last result (a message, or a code for another app). */
data class MatterUi(
    val busy: String? = null,
    val message: String? = null,
    val error: Boolean = false,
    val code: String? = null,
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
        if (!hasToken.value) return Screen.KEY
        if (settings.value.lamps.isEmpty()) return Screen.LAMPS
        ConsentActivity.launch(getApplication())
        return null
    }

    fun update(transform: (Settings) -> Settings) = store.update(transform)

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
            val lights = YandexIot(token).lights()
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
    fun stepApp(pkg: String, dir: Int) = store.update { s ->
        val next = s.appScenes[pkg].stepOrOff(dir)
        s.copy(appScenes = if (next == null) s.appScenes - pkg else s.appScenes + (pkg to next))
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
                val lights = withContext(Dispatchers.IO) { YandexIot(token).lights() }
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

    /** Joins the light [lampId] to TV LED's Matter fabric with the code of a window another admin opened. */
    fun linkMatter(lampId: String, code: String) = matterJob(lampId, R.string.matter_connecting) { link ->
        val light = link.commission(code.filter { it.isDigit() }.ifEmpty { code.trim() })
        store.update { s -> s.copy(lamps = s.lamps.map { if (it.id == lampId) it.copy(matter = light) else it }) }
        MatterUi(message = str(R.string.matter_connected))
    }

    /** Opens a window on the light for another app and shows its code. */
    fun shareMatter(lampId: String) = matterJob(lampId, R.string.matter_opening) { link ->
        val light = settings.value.lamps.firstOrNull { it.id == lampId }?.matter ?: return@matterJob MatterUi()
        MatterUi(code = link.share(light))
    }

    /** Colors for [lampId] go through Yandex again; TV LED leaves the light's admins if it can reach it. */
    fun unlinkMatter(lampId: String) = matterJob(lampId, R.string.matter_disconnecting) { link ->
        val light = settings.value.lamps.firstOrNull { it.id == lampId }?.matter
        store.update { s -> s.copy(lamps = s.lamps.map { if (it.id == lampId) it.copy(matter = null) else it }) }
        if (light != null) link.forget(light)
        MatterUi(message = str(R.string.matter_disconnected))
    }

    fun clearMatterMessage() = _matter.update { if (it.busy == null) MatterUi() else it }

    private fun matterJob(lampId: String, @StringRes progress: Int, work: suspend (MatterLink) -> MatterUi) {
        if (_matter.value.busy != null) return
        _matter.value = MatterUi(busy = lampId, message = str(progress))
        viewModelScope.launch {
            _matter.value = try {
                val link = withContext(Dispatchers.IO) { MatterLink.get(getApplication()) }
                    ?: throw MatterException(str(R.string.matter_unsupported))
                work(link)
            } catch (e: MatterException) {
                MatterUi(message = str(R.string.matter_failed, e.message.orEmpty()), error = true)
            }
        }
    }

    fun toggleLamp(light: Light) = store.update { s ->
        if (s.lamps.any { it.id == light.id }) s.copy(lamps = s.lamps.filterNot { it.id == light.id })
        else s.copy(lamps = s.lamps + Lamp(light.id, light.name))
    }

    fun stepZone(id: String, dir: Int) = store.update { s ->
        s.copy(lamps = s.lamps.map { if (it.id == id) it.copy(zone = it.zone.step(dir)) else it })
    }

    override fun onCleared() {
        closeKeyPage()
    }
}

/** For the preview: which zones are in use at all. */
fun Settings.usedZones(): Set<Zone> = lamps.map { it.zone }.toSet()
