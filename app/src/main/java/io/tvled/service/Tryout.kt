package io.tvled.service

import android.content.Context
import android.util.Log
import io.tvled.App
import io.tvled.data.Lamp
import io.tvled.data.PauseScene
import io.tvled.data.Settings
import io.tvled.data.StopAction
import io.tvled.data.chosen
import io.tvled.data.forHour
import io.tvled.data.isNight
import io.tvled.engine.ColorMath
import io.tvled.engine.LightValue
import io.tvled.engine.ZoneColor
import io.tvled.matter.Matter
import io.tvled.matter.MatterState
import io.tvled.yandex.Hsv
import io.tvled.yandex.LampCommand
import io.tvled.yandex.Light
import io.tvled.yandex.YandexApi
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A setting tried on the lights: what the strip shows for it. */
enum class Trial {
    MIN_BRIGHTNESS, DARK_SCENES, MAX_BRIGHTNESS, NIGHT_BRIGHTNESS, SATURATION, WHITE_BALANCE, SPEED,
    HDMI, STANDBY, PROTECTED,
}

/** The made-up screen colors a setting is shown with, on the lights and in its row. */
object Samples {
    /** A bright warm picture, at full level: what the brightest colors look like. */
    val BRIGHT = ZoneColor(1f, 0.55f, 0.2f, 1f)
    /** The same, nearly black: the dimmest the lights go. */
    val DIM = ZoneColor(1f, 0.55f, 0.2f, 0f)
    /** A dark film scene. */
    val DARK = ZoneColor(1f, 0.55f, 0.2f, 0.12f)
    /** A pale sea green, to see how much color is added. */
    val MUTED = ZoneColor(0.35f, 0.6f, 0.62f, 0.8f)
    /** A white picture, to see its tint. */
    val WHITE = ZoneColor(1f, 1f, 1f, 0.8f)
    /** Two calm colors in turn (amber, sea green), at the chosen speed. */
    val SWING = listOf(ZoneColor(1f, 0.62f, 0.25f, 0.9f), ZoneColor(0.25f, 0.72f, 0.62f, 0.9f))

    /** A bulb's warm white (hue, saturation): brightness is shown in a lamp's light, not in a color. */
    private const val BULB_HUE = 33
    private const val BULB_SAT = 45
    private fun LightValue.bulb() = copy(h = BULB_HUE, s = BULB_SAT)

    /** What the lights show for [trial] with [s] (on [lamp], with its own settings); null: they go off (dark scenes: Turn off). */
    fun of(trial: Trial, s: Settings, lamp: Lamp? = null): List<LightValue?> = when (trial) {
        Trial.MIN_BRIGHTNESS -> listOf(ColorMath.toLight(DIM, s, lamp).bulb())
        Trial.DARK_SCENES -> listOf(if (s.darkMode.offOnBlack) null else ColorMath.toLight(DARK, s, lamp).bulb())
        Trial.MAX_BRIGHTNESS -> listOf(ColorMath.toLight(BRIGHT, s, lamp).bulb())
        Trial.NIGHT_BRIGHTNESS -> listOf(ColorMath.toLight(BRIGHT, s.atNight(), lamp).bulb())
        Trial.SATURATION -> listOf(ColorMath.toLight(MUTED, s, lamp))
        Trial.WHITE_BALANCE -> listOf(ColorMath.toLight(WHITE, s, lamp))
        Trial.SPEED -> SWING.map { ColorMath.toLight(it, s, lamp) }
        Trial.HDMI, Trial.STANDBY, Trial.PROTECTED -> emptyList()
    }

    /** The settings at night: capped at the night brightness, if it's on. */
    fun Settings.atNight(): Settings = if (nightMax == null) this else forHour((0..23).first { isNight(it) })
}

/**
 * Shows a setting on the lights as it's changed: a scene plays, a brightness or a tint shows on a sample color.
 * After a few seconds without a change the lights go back as they were: to the backlight's colors if it runs (it
 * waits meanwhile, see [active]), or to how they were before the first try.
 */
object Tryout {
    private const val TAG = "Tryout"
    /** Presses closer than this make one try: ◀ ▶ held down sends nothing until it stops. */
    private const val SETTLE_MS = 400L
    private const val SCENE_MS = 10_000L
    private const val LOOK_MS = 5_000L
    private const val BLINK_HUE = 210
    private const val BLINKS = 3
    private const val BLINK_ON_MS = 600L
    private const val BLINK_OFF_MS = 400L
    private const val CLOUD_BLINK_MS = 2_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _active = MutableStateFlow(false)
    /** A try has the lights: the backlight sends nothing meanwhile. */
    val active: StateFlow<Boolean> = _active.asStateFlow()
    @Volatile private var job: Job? = null
    @Volatile private var session: Session? = null

    /** How the lights were before the first try, to put them back; [restore] false: the backlight does that. */
    private class Session(
        val client: YandexApi?,
        val scenes: Map<String, List<String>>,
        val restore: Boolean,
        val cloud: List<Light>,
        val matter: Map<String, MatterState>,
    )

    /**
     * Shows what the setting [trial] does now. A brightness or a tint shows only while the backlight is off: while
     * it runs, its own colors show the change already.
     */
    fun show(context: Context, trial: Trial) {
        val scene = trial == Trial.HDMI || trial == Trial.STANDBY || trial == Trial.PROTECTED
        if (!scene && AmbientRuntime.status.value.phase != Phase.STOPPED) return
        start(context) { s -> play(trial, s) }
    }

    /**
     * Shows a light's own setting ([Trial.MAX_BRIGHTNESS] for its brightness, [Trial.WHITE_BALANCE] for its white) on
     * that light alone; the others are left as they are. Only while the backlight is off, as for [show].
     */
    fun showLamp(context: Context, id: String, trial: Trial) {
        if (AmbientRuntime.status.value.phase != Phase.STOPPED) return
        start(context) { look(trial, only = id) }
    }

    private suspend fun Runner.play(trial: Trial, s: Settings) {
        when (trial) {
            Trial.HDMI -> scene(s.hdmiScene)
            Trial.STANDBY -> scene(s.standbyScene)
            Trial.PROTECTED -> scene(s.protectedScene)
            else -> look(trial)
        }
    }

    /** Plays [scene] (an app's, say); null or "as on stop": the lights go back now. */
    fun showScene(context: Context, scene: PauseScene?) = start(context) { scene(scene) }

    /**
     * Makes [lamp] blink bright blue, to tell which one it is: three times over Matter, once for a while through the
     * cloud (slower); the backlight waits meanwhile, then the light goes back. True when the light took a command.
     * (Matter's own Identify is no use here: the Yandex strip accepts it and doesn't blink.)
     */
    fun blink(context: Context, lamp: Lamp): Deferred<Boolean> {
        val app = context.applicationContext
        val before = job
        return scope.async {
            before?.cancelAndJoin()
            val store = App.store(app)
            val running = AmbientRuntime.status.value.phase != Phase.STOPPED
            // While the backlight runs it puts back the lights it drives; any other light is put back here.
            val restore = !running || store.settings.value.chosen.none { it.id == lamp.id }
            val s = session ?: begin(app, listOf(lamp), restore).also { session = it }
            _active.value = true
            try {
                Runner(app, s, store.settings.value).blink(lamp)
            } finally {
                end(app)
            }
        }.also { job = it }
    }

    private fun start(context: Context, what: suspend Runner.(Settings) -> Unit) {
        val app = context.applicationContext
        val before = job
        job = scope.launch {
            before?.cancelAndJoin()
            delay(SETTLE_MS)
            val store = App.store(app)
            if (store.settings.value.chosen.isEmpty()) return@launch end(app)
            val running = AmbientRuntime.status.value.phase != Phase.STOPPED
            val s = session ?: begin(app, store.settings.value.chosen, restore = !running).also { session = it }
            _active.value = true
            Runner(app, s, store.settings.value).what(store.settings.value)
            end(app)
        }
    }

    /** Plays one try, then waits; cancelled by the next try. */
    private class Runner(val context: Context, val session: Session, val settings: Settings) {
        private val lamps: List<Lamp> = settings.chosen
        private val sender = LightSender(context) { lamps }

        suspend fun scene(pause: PauseScene?) {
            if (pause == null || pause == PauseScene.AS_STOP) return
            val client = session.client
            val plan = ScenePlayer.plan(pause, lamps, client != null, session.scenes)
            if (client != null && plan.cloud.isNotEmpty()) {
                ScenePlayer.sendCloud(client, plan.cloud)?.onFailure { Log.w(TAG, "scene: ${it.message}") }
            }
            if (client != null) asOnStop(client, plan.rest)
            val local = LocalScenes.of(pause)
            val link = if (plan.own.isEmpty() || local == null) null else withContext(Dispatchers.IO) { Matter.get(context) }
            withTimeoutOrNull(SCENE_MS) {
                if (link != null && local != null) {
                    ScenePlayer.play(link, local, plan.own, { l -> lamps.firstOrNull { it.matter == l }?.brightness ?: 100 }) { settings.maxBrightness }
                }
                else delay(SCENE_MS)
            }
        }

        /**
         * The lights without the scene do what *On stop* says, as in a real pause: off, or as they were before the
         * tries (while the backlight runs, it has their earlier colors: they keep the screen's meanwhile).
         */
        private suspend fun asOnStop(client: YandexApi, rest: List<Lamp>) {
            val ids = rest.map { it.id }.toSet()
            val commands = when (settings.stopAction) {
                StopAction.OFF -> rest.map { LampCommand(it.id, on = false) }
                StopAction.RESTORE -> if (!session.restore) emptyList() else session.cloud.filter { it.id in ids }.map { it.asCommand() }
                StopAction.KEEP -> emptyList()
            }
            if (commands.isEmpty()) return
            runCatching { withContext(Dispatchers.IO) { client.send(commands) } }.onFailure { Log.w(TAG, "as on stop: ${it.message}") }
        }

        suspend fun blink(lamp: Lamp): Boolean {
            val sender = LightSender(context) { listOf(lamp) }
            val blue = LampCommand(lamp.id, on = true, hsv = Hsv(BLINK_HUE, 100, 100), brightness = 100)
            val off = LampCommand(lamp.id, on = false)
            suspend fun send(c: LampCommand) = runCatching { sender.send(session.client, listOf(c), 0) }
                .onFailure { Log.w(TAG, "blink: ${it.message}") }.isSuccess
            if (!lamp.viaMatter) return send(blue).also { delay(CLOUD_BLINK_MS) }
            var ok = false
            repeat(BLINKS) {
                ok = send(blue) or ok
                delay(BLINK_ON_MS)
                send(off)
                delay(BLINK_OFF_MS)
            }
            return ok
        }

        suspend fun look(trial: Trial, only: String? = null) {
            val shown = if (only == null) lamps else lamps.filter { it.id == only }
            val values = shown.associate { it.id to Samples.of(trial, settings, it) }
            val count = values.values.firstOrNull()?.size ?: return
            val step = if (trial == Trial.SPEED) settings.speed.intervalMs else LOOK_MS
            val transition = if (trial == Trial.SPEED) step.toInt() else 400
            withTimeoutOrNull(if (trial == Trial.SPEED) LOOK_MS + 2_000 else LOOK_MS) {
                var n = 0
                while (true) {
                    val i = n++ % count
                    val commands = shown.map {
                        val v = values.getValue(it.id)[i]
                        if (v == null) LampCommand(it.id, on = false)
                        else LampCommand(it.id, on = true, hsv = Hsv(v.h, v.s, 100), brightness = v.brightness)
                    }
                    runCatching { sender.send(session.client, commands, transition) }
                        .onFailure { Log.w(TAG, "look: ${it.message}") }
                    delay(if (count > 1) step else LOOK_MS)
                }
            }
        }
    }

    /** Reads how [lamps] are, if they're to be put back ([restore]; while the backlight runs it does that itself). */
    private suspend fun begin(context: Context, lamps: List<Lamp>, restore: Boolean): Session {
        val store = App.store(context)
        val client = store.token()?.let(YandexApi::of)
        val all = if (client == null || lamps.none { it.inYandex }) emptyList() else try {
            withContext(Dispatchers.IO) { client.lights() }
        } catch (e: IOException) {
            Log.w(TAG, "lights: ${e.message}")
            emptyList()
        }
        val cloudIds = lamps.filter { it.inYandex }.map { it.id }.toSet()
        val matter = if (!restore) emptyMap() else readMatter(context, lamps.filter { it.matter != null })
        return Session(client, all.associate { it.id to it.scenes }, restore, all.filter { it.id in cloudIds }, matter)
    }

    private suspend fun readMatter(context: Context, lamps: List<Lamp>): Map<String, MatterState> {
        if (lamps.isEmpty()) return emptyMap()
        val link = withContext(Dispatchers.IO) { Matter.get(context) } ?: return emptyMap()
        return lamps.mapNotNull { l ->
            withTimeoutOrNull(5_000) { runCatching { link.state(l.matter!!) }.getOrNull() }?.let { l.id to it }
        }.toMap()
    }

    /** Puts the lights back (or leaves that to the backlight) and ends the try. */
    private suspend fun end(context: Context) {
        val s = session
        session = null
        try {
            if (s != null && s.restore) withTimeoutOrNull(8_000) { restore(context, s) }
        } finally {
            _active.value = false
        }
    }

    private suspend fun restore(context: Context, s: Session) {
        val lamps = App.store(context).settings.value.lamps.associateBy { it.id }
        // A Matter light back over Matter; one through the cloud (or playing Yandex's scene) back through Yandex.
        val link = if (s.matter.isEmpty()) null else withContext(Dispatchers.IO) { Matter.get(context) }
        if (link != null) for ((id, state) in s.matter) {
            val light = lamps[id]?.matter ?: continue
            runCatching { link.restore(light, state) }.onFailure { Log.w(TAG, "restore $id: ${it.message}") }
        }
        val client = s.client ?: return
        val commands = s.cloud.filter { it.id !in s.matter }.map { it.asCommand() }
        if (commands.isEmpty()) return
        runCatching { withContext(Dispatchers.IO) { client.send(commands) } }.onFailure { Log.w(TAG, "restore: ${it.message}") }
    }
}

/** The command that puts a light back as Yandex reported it. */
private fun Light.asCommand() = LampCommand(
    id, on = state.on ?: true, hsv = state.hsv, temperatureK = state.temperatureK, brightness = state.brightness, scene = state.scene,
)
