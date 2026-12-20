package io.tvled.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.tvled.App
import io.tvled.R
import io.tvled.capture.ForegroundApp
import io.tvled.capture.HdmiDetector
import io.tvled.capture.HdmiSource
import io.tvled.capture.ScreenCapture
import io.tvled.capture.ShellCapture
import io.tvled.capture.VideoPlane
import io.tvled.data.Lamp
import io.tvled.data.MatterLight
import io.tvled.data.PauseScene
import io.tvled.data.Settings
import io.tvled.data.StopAction
import io.tvled.data.chosen
import io.tvled.data.forHour
import io.tvled.data.withLights
import io.tvled.engine.ColorEngine
import io.tvled.engine.ColorMath
import io.tvled.engine.LightValue
import io.tvled.engine.ZoneColor
import io.tvled.matter.Matter
import io.tvled.matter.MatterState
import io.tvled.ui.MainActivity
import io.tvled.yandex.Hsv
import io.tvled.yandex.LampCommand
import io.tvled.yandex.Light
import io.tvled.yandex.YandexApi
import io.tvled.yandex.YandexIot
import java.io.IOException
import java.util.Calendar
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the screen capture going and sends colors to Yandex. A foreground service (mediaProjection or
 * special use); pauses itself when the TV screen turns off or an HDMI input is on screen.
 */
class AmbientService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val overlay by lazy { Overlay(this) }
    private val store by lazy { App.store(this) }
    private val engine = ColorEngine()
    private var projection: MediaProjection? = null
    private var capture: java.io.Closeable? = null
    private var api: YandexApi? = null
    private val sender by lazy { LightSender(this) { store.settings.value.lamps } }
    /**
     * Held while the screen's colors go out. A pause waits for it, so a color already on its way can't land after the
     * pause's scene and cover it (a light on Matter gets colors faster than Yandex's scene).
     */
    private val sending = Mutex()
    private var loop: Job? = null
    /** How the cloud lights were before, from Yandex. */
    private var original: List<Light> = emptyList()
    /** How the Matter lights were before, read from them (lamp id → state). */
    private var matterOriginal: Map<String, MatterState> = emptyMap()
    /** Each Yandex light's scenes, as Yandex listed them at start: a light without a pause scene doesn't get it. */
    @Volatile private var scenes: Map<String, List<String>> = emptyMap()
    /** TV LED's own scene playing on the Matter lights while paused. */
    private var effects: Job? = null
    private val sent = HashMap<String, LightValue>()
    @Volatile private var screenOn = true
    /** Not null: an HDMI input (a PS5, say) is on screen; its picture can't be captured, so the backlight is paused. */
    @Volatile private var hdmi: String? = null
    /**
     * The TV's firmware says which input is on ([HdmiSource], a Yandex TV): on HDMI the capture is held, and the app
     * on screen tells when the person has left it. Elsewhere the capture keeps running: a picture means apps again.
     */
    @Volatile private var hdmiFromFirmware = false
    /** Paused on video protected from capture (SmartTube, DRM), with the scene from the settings. */
    @Volatile private var protectedPause = false
    /** The app on screen has been checked against the settings' Apps at least once since the start. */
    @Volatile private var appsChecked = true
    /** The capture is held (see [holdCapture]). */
    @Volatile private var captureHeld = false
    /** Paused on an app with a scene of its own ("package:SCENE"), from the settings' Apps. */
    @Volatile private var appPause: String? = null
    /** What [VideoPlane] last said about the video on screen (see [watchPlane]). */
    @Volatile private var plane = VideoPlane.State.NONE
    /** The video plane has been checked at least once since the start (or since the TV woke up). */
    @Volatile private var planeChecked = true
    /** Paused on video that any capture would freeze (the chip's video plane), with the protected video's scene. */
    @Volatile private var planePause = false
    /** When the video surface on screen started waiting for its first frame (0: none waits). */
    private var pendingSince = 0L
    /** When an app with a scene of its own left the screen (see [watchPlane]). */
    private var appLeftAt = 0L
    /** Since when the app on screen has had no name (0: it has one; see [watchApp]). */
    private var appUnknownSince = 0L
    /** Pauses' scenes go one at a time (see [applyPause]); [pauseTurn] counts the requests. */
    private val pausing = Mutex()
    private val pauseTurn = AtomicInteger()
    /** Since when [VideoPlane] has answered "safe" in a row (0: it hasn't): the capture comes back after [SAFE_MS]. */
    private var safeSince = 0L
    private var watcher: Job? = null
    /** The scene of the last pause, to bring it back after a try from the settings. */
    @Volatile private var lastPause: PauseScene? = null
    @Volatile private var stopping = false
    private var receiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    protectedPause = false
                    appPause = null
                    forgetPlane()
                    // On waking up, a video may already be on screen: hold the capture until it's checked.
                    planeChecked = capture !is ShellCapture
                    AmbientRuntime.update { it.copy(phase = Phase.PAUSED, pauseReason = getString(R.string.pause_standby), message = null) }
                    holdCapture()
                    scope.launch { applyPause(store.settings.value.standbyScene) }
                }
                Intent.ACTION_SCREEN_ON -> {
                    synchronized(sent) { sent.clear() }
                    screenOn = true
                    holdCapture()
                    val source = hdmi
                    if (source == null) {
                        AmbientRuntime.update { it.copy(phase = Phase.RUNNING, pauseReason = null, message = null) }
                    } else {
                        // Woke up straight on HDMI (a PS5): bring back the HDMI scene instead of the standby one.
                        pauseForHdmi(source)
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> shutdown(null)
            ACTION_START, ACTION_START_SHELL -> begin(intent)
            else -> stopSelf() // restarted by the system without capture consent: nothing to do
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        val shell = intent.action == ACTION_START_SHELL
        startInForeground(shell)
        if (capture != null) return
        stopping = false
        setWasRunning(this, true)
        val token = store.token()
        val settings = store.settings.value
        when {
            settings.chosen.isEmpty() -> return shutdown(getString(R.string.msg_pick_lights))
            // Lights on Matter need no Yandex: only the others do.
            token == null && settings.chosen.any { !it.viaMatter } -> return shutdown(getString(R.string.msg_add_key))
        }
        api = token?.let(YandexApi::of)
        AmbientRuntime.update { AmbientStatus(phase = Phase.STARTING) }

        val onFrame: (io.tvled.engine.Frame) -> Unit = { frame ->
            val now = SystemClock.elapsedRealtime()
            val tuning = store.settings.value
            engine.onFrame(frame, tuning.speed.smoothMs, now, tuning.speed == io.tvled.data.Speed.ADAPTIVE, tuning.softenFlashes)
            Sight.onFrame(frame, engine.content, now)
        }
        appsChecked = settings.appScenes.isEmpty()
        // Through the TV's debugging the capture waits for the first look at the video on screen: starting on a
        // video (even a preview on a menu) that the capture would freeze must not touch it.
        planeChecked = !shell
        // Started while the TV sleeps (autostart after the TV restarted itself in standby): no SCREEN_OFF comes, and
        // a capture of the dark screen would look like protected video and put its scene on. Wait for the screen,
        // and leave the lights as they are until then.
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        if (!screenOn) Log.i(TAG, "started while the screen is off: waiting for it")
        captureHeld = !appsChecked || !planeChecked || !screenOn
        Sight.started()
        Sight.held(captureHeld)
        capture = if (shell) {
            startShellCapture(onFrame, held = captureHeld)
        } else {
            val code = intent.getIntExtra(EXTRA_CODE, 0)
            @Suppress("DEPRECATION")
            val data: Intent = intent.getParcelableExtra(EXTRA_DATA) ?: return shutdown(getString(R.string.msg_no_consent))
            val mp = runCatching {
                getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            }.getOrNull() ?: return shutdown(getString(R.string.msg_no_consent))
            projection = mp
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() = shutdown(null)
            }, Handler(Looper.getMainLooper()))
            runCatching { ScreenCapture(mp, onFrame = onFrame) }.getOrElse {
                Log.e(TAG, "capture failed", it)
                return shutdown(getString(R.string.msg_capture_failed))
            }
        }

        ContextCompat.registerReceiver(this, screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        if (!screenOn) {
            if (getSystemService(PowerManager::class.java).isInteractive) {
                // Woke up before the receiver was there: its SCREEN_ON was missed.
                screenOn = true
                holdCapture()
            } else {
                AmbientRuntime.update { it.copy(phase = Phase.PAUSED, pauseReason = getString(R.string.pause_standby)) }
            }
        }
        loop = scope.launch { run() }
        scope.launch(Dispatchers.Main) {
            while (!stopping) {
                val left = SleepTimer.active.value?.remaining(SystemClock.elapsedRealtime())
                if (left == 0L) {
                    shutdown(null, sleep = true)
                    break
                }
                delay(minOf(left ?: 1000L, 1000L))
            }
        }
        scope.launch { followTryout() }
        scope.launch { followOverlay() }
        (capture as? ShellCapture)?.let { shell -> watcher = scope.launch { watchHdmi(shell) } }
    }

    /**
     * *Window over the screen*: shown over every app while the backlight runs (not over TV LED itself, nor while the
     * TV sleeps), refreshed twice a second. On a TV without a capture dialog (a Yandex TV) Android has no screen to
     * allow windows over apps: TV LED allows them itself over the TV's debugging, as the person asked by turning it
     * on.
     */
    private suspend fun followOverlay() {
        var asked = false
        while (scope.isActive && !stopping) {
            val s = store.settings.value
            val want = s.overlay && screenOn && !Sight.isOpen
            if (want && !asked && !android.provider.Settings.canDrawOverlays(this)) {
                val shell = capture as? ShellCapture
                val answer = shell?.let { withContext(Dispatchers.IO) { it.query("appops set $packageName SYSTEM_ALERT_WINDOW allow") } }
                // Not connected yet: ask again next time.
                if (shell == null || answer != null) asked = true
                if (answer != null) Log.i(TAG, "overlay allowed over the TV's debugging")
            }
            val show = want && android.provider.Settings.canDrawOverlays(this)
            val st = AmbientRuntime.status.value
            val sight = Sight.state.value
            val now = SystemClock.elapsedRealtime()
            val title = when {
                sight.held && st.phase != Phase.PAUSED -> getString(R.string.overlay_held)
                st.phase == Phase.RUNNING -> getString(R.string.overlay_running)
                st.phase == Phase.PAUSED -> getString(R.string.overlay_paused, st.pauseReason.orEmpty())
                else -> getString(R.string.status_starting)
            }
            val line = buildList {
                when {
                    sight.held || st.phase == Phase.PAUSED -> Unit
                    sight.frameAt == 0L -> add(getString(R.string.overlay_waiting))
                    now - sight.frameAt >= 2_000 -> add(getString(R.string.overlay_still))
                    else -> add(getString(R.string.overlay_fps, sight.fps))
                }
                if (s.chosen.any { it.viaMatter }) sight.matterMs?.let { add(getString(R.string.overlay_matter, it)) }
                if (s.chosen.any { !it.viaMatter }) sight.cloudMs?.let { add(getString(R.string.overlay_cloud, it)) }
            }.joinToString(" · ")
            withContext(Dispatchers.Main) {
                if (show) overlay.show() else overlay.hide()
                overlay.update(
                    Sight.latest(), s.chosen.map { it.zone }.distinct(), title, st.phase == Phase.RUNNING && !sight.held,
                    line, dim = sight.held || st.phase == Phase.PAUSED,
                )
            }
            engine.hidden = overlay.area
            delay(OVERLAY_MS)
        }
    }

    /** Capture through the TV's debugging: says so when the TV waits for consent or debugging is unavailable. */
    private fun startShellCapture(onFrame: (io.tvled.engine.Frame) -> Unit, held: Boolean): ShellCapture {
        var hint: Job? = null
        lateinit var cap: ShellCapture
        cap = ShellCapture(this, onFrame, held) { event ->
            hint?.cancel()
            when (event) {
                ShellCapture.Event.CONNECTING -> hint = scope.launch {
                    delay(3_000)
                    AmbientRuntime.update {
                        it.copy(message = getString(R.string.msg_allow_debugging))
                    }
                }
                ShellCapture.Event.STREAMING -> AmbientRuntime.update { it.copy(message = null) }
                ShellCapture.Event.FAILED -> AmbientRuntime.update {
                    it.copy(message = getString(R.string.msg_no_debugging, cap.lastError.orEmpty()))
                }
            }
        }
        return cap
    }

    private suspend fun run() {
        val client = api
        val startedAt = SystemClock.elapsedRealtime()
        // Remember how the lights were before, to restore them later: the cloud ones from Yandex (only when there
        // are any, or lights on Matter that take Yandex's scenes), the Matter ones from themselves.
        original = if (client == null || store.settings.value.chosen.all { it.ownScenes }) emptyList() else try {
            val all = withContext(Dispatchers.IO) { client.lights() }
            scenes = all.associate { it.id to it.scenes }
            // Lights deleted in Yandex (or removed and added again, with a new id) leave the choice.
            store.update { it.withLights(all.associate { l -> l.id to l.name }) }
            if (store.settings.value.chosen.isEmpty()) return shutdown(getString(R.string.msg_pick_lights))
            val ids = store.settings.value.chosen.filter { !it.viaMatter }.map { it.id }.toSet()
            all.filter { it.id in ids }.onEach { Log.i(TAG, "lamp ${it.name}: scenes=${it.scenes}") }
        } catch (e: YandexIot.HttpError) {
            if (e.unauthorized) return shutdown(getString(R.string.msg_key_rejected))
            emptyList()
        } catch (e: IOException) {
            emptyList()
        }
        matterOriginal = readMatterStates()
        // "Running" only once frames come (through the TV's debugging this may wait for consent), unless a pause
        // began first (it holds the capture, so no frames may come at all).
        while (engine.frames == 0L && !paused() && scope.isActive && !stopping) delay(200)
        if (!paused()) AmbientRuntime.update { it.copy(phase = Phase.RUNNING) }

        var failures = 0
        // The lights turned off by "Turn off" in dark scenes.
        val off = HashSet<String>()
        // The lights through the cloud get colors no sooner than this: their pace, or a wait after an error.
        var cloudDueAt = 0L
        while (scope.isActive && !stopping) {
            val base = store.settings.value.forHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
            val settings = SleepTimer.active.value?.fade(base, SystemClock.elapsedRealtime()) ?: base
            // Lights on Matter get their colors more often: over the LAN there's no rate limit, and a step lands at
            // once. The ones through the cloud keep its pace.
            val cloudIds = settings.chosen.filter { !it.viaMatter }.map { it.id }.toSet()
            val tick = if (settings.chosen.any { it.viaMatter }) settings.speed.matterMs else settings.speed.intervalMs
            delay(tick)
            if (Tryout.active.value) continue
            if (!paused()) stopEffects()
            // A held capture gives no new frames: the last one says nothing about the screen now.
            if (!screenOn || hdmi != null || appPause != null || planePause || captureHeld) continue
            val now = SystemClock.elapsedRealtime()
            val darkFor = engine.darkFor(now)
            val black = engine.emptyFor(now) > 6_000 && now - startedAt > 6_000
            val colors = engine.snapshot(now, settings.speed.smoothMs)
            val zones = colors.mapValues { ColorMath.toLight(it.value, settings) }
            AmbientRuntime.update { it.copy(zones = zones, blackScreen = black) }

            // Protected video: fully black frames for a while. When the video plane says it's protected, a moment is
            // enough, and the player's buttons over it may touch the sides. Pause on the chosen scene until a picture
            // comes back.
            val protectedScene = settings.protectedScene
            val secure = plane == VideoPlane.State.SECURE
            val protectedAfter = if (secure) SECURE_AFTER_MS else PROTECTED_AFTER_MS
            val emptyFor = engine.emptyFor(now, anywhere = secure)
            if (protectedPause) {
                if (emptyFor > 0 && protectedScene != null) continue
                protectedPause = false
                Log.i(TAG, "resume after protected video")
                synchronized(sent) { sent.clear() }
                off.clear()
                AmbientRuntime.update { it.copy(phase = Phase.RUNNING, pauseReason = null) }
            } else if (protectedScene != null && emptyFor > protectedAfter &&
                now - startedAt > protectedAfter
            ) {
                protectedPause = true
                Log.i(TAG, "pause: protected video")
                AmbientRuntime.update {
                    it.copy(phase = Phase.PAUSED, pauseReason = getString(R.string.pause_protected), message = null)
                }
                applyPause(protectedScene)
                continue
            }
            if (zones.isEmpty()) continue

            // Skip short blackouts (a cut, a transition): the cloud can't keep up and the lights would only twitch.
            if (darkFor in DARK_AFTER_MS..BLACKOUT_HOLD_MS) continue
            val blackNow = darkFor > BLACKOUT_HOLD_MS
            val cloudDue = now >= cloudDueAt
            val due = { l: Lamp -> l.id !in cloudIds || cloudDue }
            val commands: List<Pair<LightValue?, LampCommand>> = when {
                blackNow && settings.darkMode.offOnBlack ->
                    settings.chosen.filter { it.id !in off && due(it) }.map { null to LampCommand(it.id, on = false) }
                // After "Turn off" in dark scenes they have nothing in [sent]: they get colors, so turn back on.
                else -> changedCommands(settings, colors, due)
            }
            if (commands.isEmpty()) continue
            val toCloud = commands.any { it.second.id in cloudIds }
            try {
                val went = sending.withLock {
                    // A pause may have begun while the colors were worked out.
                    if (paused()) false
                    else true.also { sender.send(client, commands.map { it.second }, tick.toInt()) }
                }
                if (!went) continue
                if (toCloud) cloudDueAt = now + settings.speed.intervalMs - tick / 2
                commands.forEach { (_, cmd) -> if (cmd.on) off -= cmd.id else off += cmd.id }
                synchronized(sent) { commands.forEach { (value, cmd) -> if (value != null) sent[cmd.id] = value else sent.remove(cmd.id) } }
                // A message about the cloud stays until the cloud answers.
                if (toCloud) failures = 0
                AmbientRuntime.update { it.copy(updates = it.updates + 1, message = if (toCloud || cloudIds.isEmpty()) null else it.message) }
            } catch (e: YandexIot.HttpError) {
                if (e.unauthorized) return shutdown(getString(R.string.msg_key_rejected))
                failures++
                val wait = e.retryDelayMs(failures)
                Log.w(TAG, "Yandex HTTP ${e.code}: ${e.message}; next try in ${wait / 1000} s")
                val message = if (e.code == 429) getString(R.string.msg_yandex_busy, ((wait + 999) / 1000).toInt())
                else getString(R.string.msg_yandex_error, e.message.orEmpty())
                AmbientRuntime.update { it.copy(message = message) }
                // The lights on Matter go on meanwhile (they got this round's colors before the cloud's failed).
                cloudDueAt = SystemClock.elapsedRealtime() + wait
            } catch (e: IOException) {
                failures++
                Log.w(TAG, "network: $e")
                AmbientRuntime.update { it.copy(message = getString(R.string.msg_no_connection)) }
                cloudDueAt = SystemClock.elapsedRealtime() + backoff(failures)
            }
        }
    }

    /**
     * Every 2 s asks the TV whether an HDMI input is on, in-process via [HdmiSource] on a Yandex TV
     * (else `dumpsys tv_input`, [HdmiDetector]). On HDMI: pause, and the scene from the "On HDMI"
     * setting (Gaming by default). On a Yandex TV the capture is held meanwhile (the mirror would only compose black
     * 60 times a second under a game), and HDMI lasts while the TV's input player is on screen. Elsewhere, if the TV
     * still reports HDMI but a picture has been on screen for 3 s in a row, we're back in apps, so carry on.
     * Every 0.5 s the video on screen is asked about ([watchPlane], about 40 ms of the TV's time, 150 ms while a
     * player's surface is on screen), and with apps that have scenes the app on screen too (about 0.1 s): until then
     * the capture still runs and may freeze such an app's video (see [holdCapture]).
     */
    private suspend fun watchHdmi(shell: ShellCapture) {
        var first = true
        var hdmiAt = 0L
        while (scope.isActive && !stopping) {
            // The first check at once: the capture waits for it.
            if (!first) delay(CHECK_MS)
            first = false
            if (!screenOn) continue
            if (SystemClock.elapsedRealtime() - hdmiAt >= HDMI_CHECK_MS - 100) {
                val now = SystemClock.elapsedRealtime()
                hdmiAt = now
                // A Yandex TV answers in-process from its source-info provider: "HDMI 2" on an HDMI input,
                // "" on any other source. Other TVs have no such provider (null), so fall back to parsing
                // `dumpsys tv_input` over the shell.
                val detected = withContext(Dispatchers.IO) {
                    val src = HdmiSource.activeHdmi(this@AmbientService)
                    hdmiFromFirmware = src != null
                    when (src) {
                        null -> shell.query("dumpsys tv_input")?.let { dump ->
                            runCatching { HdmiDetector.activeHdmi(dump) }
                                .onFailure { Log.w(TAG, "hdmi check failed", it) }
                                .getOrNull()
                        }
                        "" -> null
                        // The firmware may still name the input for a moment after the person has gone home: HDMI
                        // only while the TV's own input player is on screen.
                        else -> src.takeIf {
                            shell.query(ForegroundApp.QUERY)?.let(ForegroundApp::parse)?.let { it == INPUT_PLAYER } ?: true
                        }
                    }
                }
                // Without the firmware's answer: if a picture has been on screen for 3 s, we're back in apps.
                val source = detected?.takeIf { hdmiFromFirmware || engine.filledFor(now) < 3_000 }
                if (source != hdmi) {
                    hdmi = source
                    if (source != null) {
                        Log.i(TAG, "pause: $source")
                        pauseForHdmi(source)
                        holdCapture()
                        continue
                    }
                    Log.i(TAG, "resume after HDMI")
                    synchronized(sent) { sent.clear() }
                    AmbientRuntime.update { it.copy(phase = Phase.RUNNING, pauseReason = null, message = null) }
                }
            }
            if (hdmi == null) watchApp(shell) else appsChecked = true
            // An app with a scene or HDMI has a pause of its own; the plane is checked again when it ends, before
            // the capture comes back.
            if (hdmi == null && appPause == null) watchPlane(shell) else planeChecked = true
            holdCapture()
        }
    }

    /**
     * Asks [VideoPlane] about the video on screen. Video that any capture would freeze (VK Video, SmartTube without
     * its fix, any other such player) holds the capture and pauses on the protected video's scene. A player's surface
     * still waiting for its first frame holds the capture too, until it shows which kind it is: that frame comes too
     * fast to stop the capture after it (at most [PENDING_MAX_MS], for a surface that never gets a frame). The
     * capture comes back after [SAFE_MS] of safe answers in a row.
     */
    private suspend fun watchPlane(shell: ShellCapture) {
        val dump = withContext(Dispatchers.IO) { shell.query(VideoPlane.QUERY) } ?: return
        val now = SystemClock.elapsedRealtime()
        var state = VideoPlane.parse(dump)
        if (state != VideoPlane.State.PENDING) pendingSince = 0L
        else if (pendingSince == 0L) pendingSince = now
        else if (now - pendingSince > PENDING_MAX_MS) state = VideoPlane.State.NONE
        planeChecked = true
        if (!state.freezes) {
            if (safeSince == 0L) safeSince = now
            if (plane.freezes && now - safeSince < SAFE_MS) return
        } else {
            safeSince = 0L
        }
        if (state != plane) {
            plane = state
            Log.i(TAG, "video plane: ${state.name.lowercase()}")
        }
        when {
            // Just after an app with a scene of its own its video surface is still there for a moment: the capture
            // stays held, but the app's scene stays on rather than the video plane's for a moment.
            state == VideoPlane.State.OPEN && !planePause && now - appLeftAt > AFTER_APP_MS -> {
                planePause = true
                protectedPause = false
                Log.i(TAG, "pause: video plane")
                AmbientRuntime.update {
                    it.copy(phase = Phase.PAUSED, pauseReason = getString(R.string.pause_video), message = null, blackScreen = false)
                }
                // With "Like dark scenes" there's no scene: the lights stay as they are, as nothing comes.
                store.settings.value.protectedScene?.let { scene -> scope.launch { applyPause(scene) } }
            }
            !state.freezes && planePause -> {
                planePause = false
                Log.i(TAG, "resume after video plane")
                synchronized(sent) { sent.clear() }
                AmbientRuntime.update { it.copy(phase = Phase.RUNNING, pauseReason = null, message = null) }
            }
        }
    }

    /** Another pause takes over: the video plane is asked again from scratch when it ends. */
    private fun forgetPlane() {
        plane = VideoPlane.State.NONE
        planePause = false
        pendingSince = 0L
        safeSince = 0L
    }

    /**
     * An app with a scene of its own on screen: hold the capture now, then pause on that scene; another app: carry on.
     * An answer that names no app (between two apps nothing is resumed for a moment) changes nothing: the pause, or
     * the hold at the start, lasts until an app is named, or [APP_UNKNOWN_MS] without one.
     */
    private suspend fun watchApp(shell: ShellCapture) {
        val rules = store.settings.value.appScenes
        val app = if (rules.isEmpty()) null else {
            val dump = withContext(Dispatchers.IO) { shell.query(ForegroundApp.QUERY) } ?: return
            val named = ForegroundApp.parse(dump)
            val now = SystemClock.elapsedRealtime()
            if (named != null) appUnknownSince = 0L
            else if (appUnknownSince == 0L) appUnknownSince = now
            if (named == null && now - appUnknownSince < APP_UNKNOWN_MS) return
            named
        }
        appsChecked = true
        val scene = app?.let { rules[it] }
        val key = scene?.let { "$app:${it.name}" }
        if (key == appPause) return
        appPause = key
        if (scene != null && app != null) {
            protectedPause = false
            forgetPlane()
            Log.i(TAG, "pause: app $app")
            AmbientRuntime.update {
                it.copy(phase = Phase.PAUSED, pauseReason = appLabel(app), message = null, blackScreen = false)
            }
            // The capture stops first: the scene can take seconds through the cloud, and the app's video would freeze.
            holdCapture()
            scope.launch { applyPause(scene) }
        } else {
            Log.i(TAG, "resume after app")
            appLeftAt = SystemClock.elapsedRealtime()
            synchronized(sent) { sent.clear() }
            AmbientRuntime.update { it.copy(phase = Phase.RUNNING, pauseReason = null, message = null) }
        }
    }

    private fun appLabel(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun pauseForHdmi(source: String) {
        protectedPause = false
        appPause = null
        forgetPlane()
        AmbientRuntime.update {
            it.copy(
                phase = Phase.PAUSED, pauseReason = getString(R.string.pause_hdmi, source), blackScreen = false,
                message = getString(R.string.msg_hdmi),
            )
        }
        scope.launch { applyPause(store.settings.value.hdmiScene) }
    }

    /**
     * A try from the settings takes the lights for a few seconds: TV LED's own scene stops meanwhile, and after it
     * the backlight's colors go out again, or the pause's scene comes back.
     */
    private suspend fun followTryout() {
        Tryout.active.drop(1).collect { on ->
            if (on) return@collect stopEffects()
            synchronized(sent) { sent.clear() }
            if (paused() && !stopping) lastPause?.let { applyPause(it) }
        }
    }

    private fun paused() = !screenOn || hdmi != null || appPause != null || protectedPause || planePause

    /**
     * Holds the capture through the TV's debugging while no picture is needed or it must not be touched: the TV
     * asleep, an app with a scene of its own, video on the chip's video plane or a player's surface about to show
     * some, or (at the start) until the app and the video on screen are known. Any capture freezes video that a
     * Yandex TV's chip draws on its own (VK Video, SmartTube). So does HDMI when the firmware tells when it ends. The
     * protected pause keeps it, and HDMI on other TVs: they end when a picture comes back.
     */
    private fun holdCapture() {
        val shell = capture as? ShellCapture ?: return
        val hold = !screenOn || appPause != null || !appsChecked || !planeChecked || plane.freezes ||
            hdmi != null && hdmiFromFirmware
        if (hold == captureHeld) return
        captureHeld = hold
        Sight.held(hold)
        if (!hold) engine.forgetTimes()
        shell.hold(hold)
    }

    /**
     * While paused, turns on the chosen scene: Yandex's own through the cloud, or TV LED's over Matter for the lights
     * set to it (and a light on Matter alone); with no scene chosen, does what On stop says. A white is set over
     * Matter wherever it can be, and without a key every Matter light plays TV LED's scenes.
     *
     * One pause's scene at a time, in order: a scene already on its way through the cloud can't be called back, so
     * a newer one goes after it, and one that waited while a newer came is dropped (leaving VK Video with its own
     * scene and coming back must not end on the video plane's scene).
     */
    private suspend fun applyPause(pause: PauseScene) {
        val turn = pauseTurn.incrementAndGet()
        pausing.withLock {
            if (stopping || turn != pauseTurn.get()) return
            applyPauseNow(pause)
        }
    }

    private suspend fun applyPauseNow(pause: PauseScene) {
        lastPause = pause
        // The colors on their way go first (see [sending]); after that the paused loop sends none.
        sending.withLock { }
        if (pause == PauseScene.AS_STOP) return applyStopAction()
        val client = api
        val plan = ScenePlayer.plan(pause, store.settings.value.chosen, client != null, scenes)
        startEffects(pause, plan.own)
        if (client == null) return
        val scene = pause.name.lowercase()
        if (plan.cloud.isNotEmpty()) {
            Log.i(TAG, "pause scene: $scene")
            val result = ScenePlayer.sendCloud(client, plan.cloud)
            when {
                result == null -> Log.w(TAG, "pause scene timed out: $scene")
                result.isSuccess -> Log.i(TAG, "pause scene sent: $scene")
                else -> Log.w(TAG, "pause scene failed", result.exceptionOrNull())
            }
        }
        // A light without the scene doesn't keep the screen's last color for the whole pause.
        if (plan.rest.isNotEmpty()) {
            Log.i(TAG, "no $scene on ${plan.rest.joinToString { it.name }}: as on stop")
            applyStopAction(plan.rest)
        }
        synchronized(sent) { sent.clear() }
    }

    /** The colors for the [due] lights whose color changed enough: each with its own brightness and white balance. */
    private fun changedCommands(
        settings: Settings, colors: Map<io.tvled.data.Zone, ZoneColor>, due: (Lamp) -> Boolean,
    ): List<Pair<LightValue?, LampCommand>> =
        settings.chosen.mapNotNull { lamp ->
            if (!due(lamp)) return@mapNotNull null
            val value = colors[lamp.zone]?.let { ColorMath.toLight(it, settings, lamp) } ?: return@mapNotNull null
            val prev = synchronized(sent) { sent[lamp.id] }
            if (prev != null && !ColorMath.differs(prev, value)) return@mapNotNull null
            value to LampCommand(lamp.id, on = true, hsv = Hsv(value.h, value.s, 100), brightness = value.brightness)
        }

    private fun backoff(failures: Int) = (1_000L shl (failures - 1).coerceAtMost(4)).coerceAtMost(15_000)

    /** Plays [pause]'s local scene on [lights] until [stopEffects]: a still one is set again now and then. */
    private fun startEffects(pause: PauseScene, lights: List<MatterLight>) {
        stopEffects()
        val scene = LocalScenes.of(pause) ?: return
        if (lights.isEmpty()) return
        Log.i(TAG, "local scene: ${pause.name.lowercase()}")
        effects = scope.launch {
            val link = withContext(Dispatchers.IO) { Matter.get(this@AmbientService) } ?: return@launch
            val share = { l: MatterLight -> store.settings.value.lamps.firstOrNull { it.matter == l }?.brightness ?: 100 }
            ScenePlayer.play(link, scene, lights, share) {
                store.settings.value.forHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)).maxBrightness
            }
        }
    }

    /** Stops the local scene; the backlight's next colors go out whatever was sent before. */
    private fun stopEffects() {
        val job = effects ?: return
        effects = null
        job.cancel()
        synchronized(sent) { sent.clear() }
    }

    /** The Matter lights' state now, to restore it later; a light that doesn't answer is left as it will be. */
    private suspend fun readMatterStates(): Map<String, MatterState> {
        val lamps = store.settings.value.chosen.filter { it.viaMatter }
        if (lamps.isEmpty()) return emptyMap()
        val link = withContext(Dispatchers.IO) { Matter.get(this@AmbientService) } ?: return emptyMap()
        return lamps.mapNotNull { l ->
            withTimeoutOrNull(8_000) { runCatching { link.state(l.matter!!) }.getOrNull() }
                ?.also { Log.i(TAG, "matter ${l.name}: $it") }
                ?.let { l.id to it }
        }.toMap()
    }

    /**
     * Restores the lights, turns them off or leaves them, as the setting says: all the chosen ones, or only [only]
     * (lights only in the cloud that lack a pause's scene; the others play it meanwhile).
     */
    private suspend fun applyStopAction(only: List<Lamp>? = null, sleep: Boolean = false) {
        if (only == null) stopEffects()
        val client = api
        val settings = store.settings.value
        val lamps = only ?: settings.chosen
        val ids = lamps.map { it.id }.toSet()
        val action = if (sleep) StopAction.OFF else settings.stopAction
        if (action == StopAction.RESTORE) restoreMatter(lamps)
        val commands = when (action) {
            StopAction.KEEP -> emptyList()
            StopAction.OFF -> lamps.map { LampCommand(it.id, on = false) }
            StopAction.RESTORE -> original.filter { it.id in ids }.map {
                LampCommand(
                    it.id,
                    on = it.state.on ?: true,
                    hsv = it.state.hsv,
                    temperatureK = it.state.temperatureK,
                    brightness = it.state.brightness,
                    scene = it.state.scene,
                )
            }
        }
        if (commands.isEmpty()) return
        withTimeoutOrNull(6_000) {
            runCatching { sender.send(client, commands, 1_000) }
                .onFailure { Log.w(TAG, "stop action failed", it) }
        }
        synchronized(sent) { sent.clear() }
    }

    /** Puts the Matter lights among [chosen] back as they were at start. */
    private suspend fun restoreMatter(chosen: List<Lamp>) {
        val lamps = chosen.filter { it.viaMatter && it.id in matterOriginal }
        if (lamps.isEmpty()) return
        val link = withContext(Dispatchers.IO) { Matter.get(this@AmbientService) } ?: return
        withTimeoutOrNull(8_000) {
            coroutineScope {
                lamps.map { l ->
                    async {
                        runCatching { link.restore(l.matter!!, matterOriginal.getValue(l.id)) }
                            .onFailure { Log.w(TAG, "restore ${l.name}: ${it.message}") }
                    }
                }.awaitAll()
            }
        }
    }

    private fun shutdown(message: String?, sleep: Boolean = false) {
        if (stopping) return
        stopping = true
        SleepTimer.clear()
        stopEffects()
        setWasRunning(this, false)
        loop?.cancel()
        loop = null
        watcher?.cancel()
        watcher = null
        capture?.close()
        capture = null
        projection?.let { p -> projection = null; runCatching { p.stop() } }
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        AmbientRuntime.update { it.copy(phase = Phase.STOPPING, message = message) }
        scope.launch {
            if (sleep) pausing.withLock {
                sending.withLock { applyStopAction(sleep = true) }
            }
            else if (screenOn && hdmi == null) applyStopAction()
            hdmi = null
            api = null
            AmbientRuntime.update { AmbientStatus(phase = Phase.STOPPED, message = message) }
            withContext(Dispatchers.Main) {
                overlay.hide()
                engine.hidden = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        SleepTimer.clear()
        scope.cancel()
        overlay.hide()
        if (AmbientRuntime.status.value.phase != Phase.STOPPED) {
            AmbientRuntime.update { it.copy(phase = Phase.STOPPED, zones = emptyMap()) }
        }
        super.onDestroy()
    }

    private fun startInForeground(shell: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        when {
            Build.VERSION.SDK_INT >= 34 -> startForeground(
                NOTIFICATION_ID, n,
                if (shell) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !shell ->
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            else -> startForeground(NOTIFICATION_ID, n)
        }
    }

    companion object {
        private const val TAG = "AmbientService"
        private const val CHANNEL = "ambient"
        private const val NOTIFICATION_ID = 1
        /** Blackouts shorter than this don't change the light. */
        private const val BLACKOUT_HOLD_MS = 2_000L
        /** Fully black frames this long mean protected video, not a dark film scene. */
        private const val PROTECTED_AFTER_MS = 10_000L
        /** The same while the video plane holds protected video ([VideoPlane.State.SECURE]): black then is the film. */
        private const val SECURE_AFTER_MS = 1_000L
        /** The screen counts as dark when no bright frame came for longer than this (frames come every ~80 ms). */
        private const val DARK_AFTER_MS = 300L
        private const val HDMI_CHECK_MS = 2_000L
        private const val OVERLAY_MS = 500L
        /** A Yandex TV's player for its inputs (HDMI, aerial): on screen whenever an input is. */
        private const val INPUT_PLAYER = "com.yandex.tv.live"
        /** How often the app and the video on screen are asked about: a player's surface waits ~2.5 s for a frame. */
        private const val CHECK_MS = 500L
        /** A player's surface without a frame for longer than this isn't waiting for one: the capture comes back. */
        private const val PENDING_MAX_MS = 10_000L
        /**
         * Safe answers this long before the capture comes back after video: VK Video takes its surface away and makes
         * a new one about 2 s later (from a preview to the film), and a capture back in between would meet its frame.
         */
        private const val SAFE_MS = 4_000L
        /** For this long after an app with a scene of its own leaves, the video plane doesn't put its scene on. */
        private const val AFTER_APP_MS = 3_000L
        /** An app's name missing this long means no app (a launcher with nothing resumed, a dump of another kind). */
        private const val APP_UNKNOWN_MS = 3_000L
        private const val ACTION_START = "io.tvled.START"
        private const val ACTION_STOP = "io.tvled.STOP"
        private const val ACTION_START_SHELL = "io.tvled.START_SHELL"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            context.startForegroundService(
                Intent(context, AmbientService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_CODE, resultCode)
                    .putExtra(EXTRA_DATA, data)
            )
        }

        /** Starts through the TV's debugging, for systems without a screen capture consent dialog. */
        fun startShell(context: Context) {
            context.startForegroundService(Intent(context, AmbientService::class.java).setAction(ACTION_START_SHELL))
        }

        /**
         * Whether the backlight was on: set on start, cleared on every stop. Installing an update kills the process
         * without a stop, so after one it says whether to turn the backlight back on.
         */
        fun wasRunning(context: Context) = prefs(context).getBoolean(KEY_WAS_RUNNING, false)

        private fun setWasRunning(context: Context, on: Boolean) =
            prefs(context).edit { putBoolean(KEY_WAS_RUNNING, on) }

        private fun prefs(context: Context) = context.getSharedPreferences("runtime", Context.MODE_PRIVATE)
        private const val KEY_WAS_RUNNING = "wasRunning"

        fun stop(context: Context) {
            if (AmbientRuntime.status.value.phase == Phase.STOPPED) return
            context.startService(Intent(context, AmbientService::class.java).setAction(ACTION_STOP))
        }
    }
}
