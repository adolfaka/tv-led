package io.tvled.service

import android.util.Log
import io.tvled.data.Zone
import io.tvled.engine.LightValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class Phase { STOPPED, STARTING, RUNNING, PAUSED, STOPPING }

data class AmbientStatus(
    val phase: Phase = Phase.STOPPED,
    /** The last error or hint, shown on the home screen. */
    val message: String? = null,
    /** The current color of each zone, for the live preview. */
    val zones: Map<Zone, LightValue> = emptyMap(),
    val updates: Int = 0,
    /** Frames come but all black: the app on screen protects its video from capture. */
    val blackScreen: Boolean = false,
    /** Why it's paused: "the TV is in standby", "HDMI 2 is on screen"… */
    val pauseReason: String? = null,
)

/** The service's state for the UI (one process, so a static flow is enough). */
object AmbientRuntime {
    private val _status = MutableStateFlow(AmbientStatus())
    val status: StateFlow<AmbientStatus> = _status.asStateFlow()

    fun update(transform: (AmbientStatus) -> AmbientStatus) {
        val before = _status.value
        _status.update(transform)
        val after = _status.value
        if (after.phase == Phase.STOPPED && before.phase != Phase.STOPPED) Sight.stopped()
        if (after.message != before.message && after.message != null) Log.i("Ambient", "message: ${after.message}")
        if (after.blackScreen != before.blackScreen) Log.i("Ambient", "blackScreen=${after.blackScreen}")
        if (after.phase != before.phase) Log.i("Ambient", "phase=${after.phase}")
    }
}
