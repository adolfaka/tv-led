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
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.tvled.App
import io.tvled.R
import io.tvled.capture.ForegroundApp
import io.tvled.capture.HdmiDetector
import io.tvled.capture.ScreenCapture
import io.tvled.capture.ShellCapture
import io.tvled.data.PauseScene
import io.tvled.data.Settings
import io.tvled.data.StopAction
import io.tvled.data.forHour
import io.tvled.data.withLights
import io.tvled.engine.ColorEngine
import io.tvled.engine.ColorMath
import io.tvled.engine.LightValue
import io.tvled.ui.MainActivity
import io.tvled.yandex.Hsv
import io.tvled.yandex.LampCommand
import io.tvled.yandex.Light
import io.tvled.yandex.YandexIot
import java.io.IOException
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the screen capture going and sends colors to Yandex. A foreground service (mediaProjection or
 * special use); pauses itself when the TV screen turns off or an HDMI input is on screen.
 */
class AmbientService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store by lazy { App.store(this) }
    private val engine = ColorEngine()
    private var projection: MediaProjection? = null
    private var capture: java.io.Closeable? = null
    private var api: YandexIot? = null
    private val sender by lazy { LightSender(this) { store.settings.value.lamps } }
    private var loop: Job? = null
    private var original: List<Light> = emptyList()
    private val sent = HashMap<String, LightValue>()
    @Volatile private var screenOn = true
    /** Not null: an HDMI input (a PS5, say) is on screen; its picture can't be captured, so the backlight is paused. */
    @Volatile private var hdmi: String? = null
    /** Paused on video protected from capture (SmartTube, DRM), with the scene from the settings. */
    @Volatile private var protectedPause = false
    /** Paused on an app with a scene of its own ("package:SCENE"), from the settings' Apps. */
    @Volatile private var appPause: String? = null
    private var watcher: Job? = null
    @Volatile private var stopping = false
    private var receiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    protectedPause = false
                    appPause = null
                    AmbientRuntime.update { it.copy(phase = Phase.PAUSED, pauseReason = getString(R.string.pause_standby), message = null) }
                    scope.launch { applyPause(store.settings.value.standbyScene) }
                }
                Intent.ACTION_SCREEN_ON -> {
                    synchronized(sent) { sent.clear() }
                    screenOn = true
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
            token == null -> return shutdown(getString(R.string.msg_add_key))
            settings.lamps.isEmpty() -> return shutdown(getString(R.string.msg_pick_lights))
        }
        api = YandexIot(token!!)
        AmbientRuntime.update { AmbientStatus(phase = Phase.STARTING) }

        val onFrame: (io.tvled.engine.Frame) -> Unit = { frame ->
            engine.onFrame(frame, store.settings.value.speed.smoothMs, SystemClock.elapsedRealtime())
        }
        capture = if (shell) {
            startShellCapture(onFrame)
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
        loop = scope.launch { run() }
        (capture as? ShellCapture)?.let { shell -> watcher = scope.launch { watchHdmi(shell) } }
    }

    /** Capture through the TV's debugging: says so when the TV waits for consent or debugging is unavailable. */
    private fun startShellCapture(onFrame: (io.tvled.engine.Frame) -> Unit): ShellCapture {
        var hint: Job? = null
        lateinit var cap: ShellCapture
        cap = ShellCapture(this, onFrame) { event ->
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
        val client = api ?: return
        val startedAt = SystemClock.elapsedRealtime()
        // Remember how the lights were before, to restore them later.
        original = try {
            val all = withContext(Dispatchers.IO) { client.lights() }
            // Lights deleted in Yandex (or removed and added again, with a new id) leave the choice.
            store.update { it.withLights(all.associate { l -> l.id to l.name }) }
            val ids = store.settings.value.lamps.map { it.id }.toSet()
            if (ids.isEmpty()) return shutdown(getString(R.string.msg_pick_lights))
            all.filter { it.id in ids }.onEach { Log.i(TAG, "lamp ${it.name}: scenes=${it.scenes}") }
        } catch (e: YandexIot.HttpError) {
            if (e.unauthorized) return shutdown(getString(R.string.msg_key_rejected))
            emptyList()
        } catch (e: IOException) {
            emptyList()
        }
        // "Running" only once frames come (through the TV's debugging this may wait for consent).
        while (engine.frames == 0L && scope.isActive && !stopping) delay(200)
        AmbientRuntime.update { it.copy(phase = Phase.RUNNING) }

        var failures = 0
        var lampsOff = false
        while (scope.isActive && !stopping) {
            val settings = store.settings.value.forHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
            delay(settings.speed.intervalMs)
            if (!screenOn || hdmi != null || appPause != null) continue
            val now = SystemClock.elapsedRealtime()
            val darkFor = engine.darkFor(now)
            val black = engine.emptyFor(now) > 6_000 && now - startedAt > 6_000
            val zones = engine.snapshot(now, settings.speed.smoothMs).mapValues { ColorMath.toLight(it.value, settings) }
            AmbientRuntime.update { it.copy(zones = zones, blackScreen = black) }

            // Protected video: fully black frames for a while. Pause on the chosen scene until a picture comes back.
            val protectedScene = settings.protectedScene
            if (protectedPause) {
                if (engine.emptyFor(now) > 0 && protectedScene != null) continue
                protectedPause = false
                Log.i(TAG, "resume after protected video")
                synchronized(sent) { sent.clear() }
                lampsOff = false
                AmbientRuntime.update { it.copy(phase = Phase.RUNNING, pauseReason = null) }
            } else if (protectedScene != null && engine.emptyFor(now) > PROTECTED_AFTER_MS &&
                now - startedAt > PROTECTED_AFTER_MS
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
            val commands: List<Pair<LightValue?, LampCommand>> = when {
                blackNow && settings.darkMode.offOnBlack ->
                    if (lampsOff) emptyList() else settings.lamps.map { null to LampCommand(it.id, on = false) }
                else -> {
                    if (lampsOff) synchronized(sent) { sent.clear() } // after "Turn off" in dark scenes: turn them back on
                    changedCommands(settings, zones)
                }
            }
            if (commands.isEmpty()) continue
            try {
                sender.send(client, commands.map { it.second }, settings.speed.intervalMs.toInt())
                lampsOff = commands.all { !it.second.on }
                synchronized(sent) { commands.forEach { (value, cmd) -> if (value != null) sent[cmd.id] = value else sent.remove(cmd.id) } }
                failures = 0
                AmbientRuntime.update { it.copy(updates = it.updates + 1, message = null) }
            } catch (e: YandexIot.HttpError) {
                if (e.unauthorized) return shutdown(getString(R.string.msg_key_rejected))
                failures++
                val wait = e.retryDelayMs(failures)
                Log.w(TAG, "Yandex HTTP ${e.code}: ${e.message}; next try in ${wait / 1000} s")
                val message = if (e.code == 429) getString(R.string.msg_yandex_busy, ((wait + 999) / 1000).toInt())
                else getString(R.string.msg_yandex_error, e.message.orEmpty())
                AmbientRuntime.update { it.copy(message = message) }
                delay(wait)
            } catch (e: IOException) {
                failures++
                Log.w(TAG, "network: $e")
                AmbientRuntime.update { it.copy(message = getString(R.string.msg_no_connection)) }
                delay(backoff(failures))
            }
        }
    }

    /**
     * Every 2 s asks the TV whether an HDMI input is on. On HDMI: pause, and the scene from the
     * "On HDMI" setting (Gaming by default). If the TV still holds an HDMI session but a picture has
     * been on screen for 3 s in a row, we're back in apps, so carry on.
     */
    private suspend fun watchHdmi(shell: ShellCapture) {
        while (scope.isActive && !stopping) {
            delay(2_000)
            if (!screenOn) continue
            val dump = withContext(Dispatchers.IO) { shell.query("dumpsys tv_input") } ?: continue
            val now = SystemClock.elapsedRealtime()
            val detected = runCatching { HdmiDetector.activeHdmi(dump) }
                .onFailure { Log.w(TAG, "hdmi check failed", it) }
                .getOrNull()
            val source = detected?.takeIf { engine.filledFor(now) < 3_000 }
            if (source != hdmi) {
                hdmi = source
                if (source != null) {
                    Log.i(TAG, "pause: $source")
                    pauseForHdmi(source)
                    continue
                }
                Log.i(TAG, "resume after HDMI")
                synchronized(sent) { sent.clear() }
                AmbientRuntime.update { it.copy(phase = Phase.RUNNING, pauseReason = null, message = null) }
            }
            if (hdmi == null) watchApp(shell)
        }
    }

    /** An app with a scene of its own on screen: pause on that scene; another app: carry on. */
    private suspend fun watchApp(shell: ShellCapture) {
        val rules = store.settings.value.appScenes
        val app = if (rules.isEmpty()) null else {
            val dump = withContext(Dispatchers.IO) { shell.query(ForegroundApp.QUERY) } ?: return
            ForegroundApp.parse(dump)
        }
        val scene = app?.let { rules[it] }
        val key = scene?.let { "$app:${it.name}" }
        if (key == appPause) return
        appPause = key
        if (scene != null && app != null) {
            protectedPause = false
            Log.i(TAG, "pause: app $app")
            AmbientRuntime.update {
                it.copy(phase = Phase.PAUSED, pauseReason = appLabel(app), message = null, blackScreen = false)
            }
            applyPause(scene)
        } else {
            Log.i(TAG, "resume after app")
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
        AmbientRuntime.update {
            it.copy(
                phase = Phase.PAUSED, pauseReason = getString(R.string.pause_hdmi, source), blackScreen = false,
                message = getString(R.string.msg_hdmi),
            )
        }
        scope.launch { applyPause(store.settings.value.hdmiScene) }
    }

    /** While paused, turns on the chosen scene; with no scene chosen, does what On stop says. */
    private suspend fun applyPause(pause: PauseScene) {
        val scene = pause.scene ?: return applyStopAction()
        val client = api ?: return
        val commands = store.settings.value.lamps.map { LampCommand(it.id, on = true, scene = scene) }
        Log.i(TAG, "pause scene: $scene")
        val result = withTimeoutOrNull(6_000) {
            runCatching { withContext(Dispatchers.IO) { client.send(commands) } }
        }
        when {
            result == null -> Log.w(TAG, "pause scene timed out: $scene")
            result.isSuccess -> Log.i(TAG, "pause scene sent: $scene")
            else -> Log.w(TAG, "pause scene failed", result.exceptionOrNull())
        }
        synchronized(sent) { sent.clear() }
    }

    private fun changedCommands(settings: Settings, zones: Map<io.tvled.data.Zone, LightValue>): List<Pair<LightValue?, LampCommand>> =
        settings.lamps.mapNotNull { lamp ->
            val value = zones[lamp.zone] ?: return@mapNotNull null
            val prev = synchronized(sent) { sent[lamp.id] }
            if (prev != null && !ColorMath.differs(prev, value)) return@mapNotNull null
            value to LampCommand(lamp.id, on = true, hsv = Hsv(value.h, value.s, 100), brightness = value.brightness)
        }

    private fun backoff(failures: Int) = (1_000L shl (failures - 1).coerceAtMost(4)).coerceAtMost(15_000)

    /** Restores the lights, turns them off or leaves them, as the setting says. */
    private suspend fun applyStopAction() {
        val client = api ?: return
        val settings = store.settings.value
        val commands = when (settings.stopAction) {
            StopAction.KEEP -> emptyList()
            StopAction.OFF -> settings.lamps.map { LampCommand(it.id, on = false) }
            StopAction.RESTORE -> original.map {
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
            runCatching { sender.send(client, commands, 0) }
                .onFailure { Log.w(TAG, "stop action failed", it) }
        }
        synchronized(sent) { sent.clear() }
    }

    private fun shutdown(message: String?) {
        if (stopping) return
        stopping = true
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
            if (screenOn && hdmi == null) applyStopAction()
            hdmi = null
            api = null
            AmbientRuntime.update { AmbientStatus(phase = Phase.STOPPED, message = message) }
            withContext(Dispatchers.Main) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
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
        /** The screen counts as dark when no bright frame came for longer than this (frames come every ~80 ms). */
        private const val DARK_AFTER_MS = 300L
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
