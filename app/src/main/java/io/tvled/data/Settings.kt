package io.tvled.data

import androidx.annotation.StringRes
import io.tvled.R

/** The part of the screen a light takes its color from. */
enum class Zone(@StringRes val title: Int) {
    ALL(R.string.zone_all),
    LEFT(R.string.zone_left),
    RIGHT(R.string.zone_right),
    TOP(R.string.zone_top),
    BOTTOM(R.string.zone_bottom),
}

/** What to do with the lights when the backlight stops or the TV goes to sleep. */
enum class StopAction(@StringRes val title: Int, @StringRes val hint: Int) {
    RESTORE(R.string.stop_restore, R.string.stop_restore_hint),
    OFF(R.string.stop_off, R.string.stop_off_hint),
    KEEP(R.string.stop_keep, R.string.stop_keep_hint),
}

/**
 * The light scene to turn on while the backlight is paused (an HDMI input, standby).
 * [scene] is the Yandex scene id, null means "do what On stop says".
 *
 * The list is what a Yandex LED strip accepts (it reports its scenes at start, see
 * `lamp …: scenes=[…]` in the log). It has no "sunset": Yandex refuses that one for the strip.
 */
enum class PauseScene(@StringRes val title: Int, val scene: String?) {
    AS_STOP(R.string.scene_as_stop, null),
    GAMING(R.string.scene_gaming, "gaming"),
    NIGHT(R.string.scene_night, "night"),
    CANDLE(R.string.scene_candle, "candle"),
    ROMANCE(R.string.scene_romance, "romance"),
    READING(R.string.scene_reading, "reading"),
    PARTY(R.string.scene_party, "party"),
    NORTHERN(R.string.scene_northern, "northern"),
    FAIRY(R.string.scene_fairy, "fairy"),
    MIRACLE(R.string.scene_miracle, "miracle"),
    CHRISTMAS(R.string.scene_christmas, "christmas"),
    SNAKE(R.string.scene_snake, "snake"),
}

/**
 * How fast the lights react. [intervalMs] is how often commands go to the cloud,
 * [smoothMs] is the time constant of the smoothing (longer is smoother): in that time a color goes about two
 * thirds of the way to a new one.
 */
enum class Speed(@StringRes val title: Int, @StringRes val hint: Int, val intervalMs: Long, val smoothMs: Long) {
    FAST(R.string.speed_fast, R.string.speed_fast_hint, 450, 120),
    NORMAL(R.string.speed_normal, R.string.speed_normal_hint, 800, 300),
    SMOOTH(R.string.speed_smooth, R.string.speed_smooth_hint, 1500, 800),
}

/**
 * Behavior in dark scenes. [gamma] is the brightness curve: below 1 lifts dark scenes.
 * [offOnBlack] turns the light off on a black screen.
 */
enum class DarkMode(@StringRes val title: Int, @StringRes val hint: Int, val gamma: Float, val offOnBlack: Boolean) {
    DIM(R.string.dark_dim, R.string.dark_dim_hint, 0.75f, false),
    SOFT(R.string.dark_soft, R.string.dark_soft_hint, 0.45f, false),
    OFF(R.string.dark_off, R.string.dark_off_hint, 1f, true),
}

/** A light in TV LED's Matter fabric: its node, the endpoint with color, and whether it takes hue and saturation. */
data class MatterLight(val node: Long, val endpoint: Int, val hs: Boolean)

/** A chosen light. With [matter], colors go to it over the LAN; scenes and the rest still go through Yandex. */
data class Lamp(val id: String, val name: String, val zone: Zone = Zone.ALL, val matter: MatterLight? = null)

/**
 * The chosen lights as Yandex has them now ([found]: id → name): current names, and none that were
 * deleted there. A light removed and added again comes back with a new id, and the old one would
 * otherwise stay chosen, hidden from the list and failing every command sent with it.
 */
fun Settings.withLights(found: Map<String, String>): Settings =
    copy(lamps = lamps.mapNotNull { l -> found[l.id]?.let { l.copy(name = it) } })

data class Settings(
    val lamps: List<Lamp> = emptyList(),
    val minBrightness: Int = 5,
    val maxBrightness: Int = 100,
    val saturation: Int = 130,
    /** White balance, -3 (cooler) to 3 (warmer); 0 is as is. See [io.tvled.engine.ColorMath.whiteGains]. */
    val whiteBalance: Int = 0,
    val speed: Speed = Speed.NORMAL,
    val darkMode: DarkMode = DarkMode.DIM,
    val stopAction: StopAction = StopAction.RESTORE,
    /** The scene while an HDMI input (a PS5) is on screen. */
    val hdmiScene: PauseScene = PauseScene.GAMING,
    /** The scene while the TV is in standby. */
    val standbyScene: PauseScene = PauseScene.NIGHT,
    /**
     * The scene while video protected from capture plays (SmartTube, DRM): the frames have been fully black for
     * a while. null: no pause, the lights do what *Dark scenes* says.
     */
    val protectedScene: PauseScene? = PauseScene.NIGHT,
    val autostart: Boolean = false,
    /** At night (from [nightFrom] to [nightTo] o'clock) the lights are no brighter than this, in %. null: off. */
    val nightMax: Int? = null,
    /** Apps with a scene of their own: while one is on screen the backlight pauses on its scene (package → scene). */
    val appScenes: Map<String, PauseScene> = emptyMap(),
    val nightFrom: Int = 23,
    val nightTo: Int = 7,
)

/** Whether [hour] (0..23) is in the night hours; they may wrap past midnight (23 → 7). */
fun Settings.isNight(hour: Int): Boolean = when {
    nightMax == null || nightFrom == nightTo -> false
    nightFrom < nightTo -> hour in nightFrom until nightTo
    else -> hour >= nightFrom || hour < nightTo
}

/** The settings for this hour: at night the brightness range is capped at [Settings.nightMax]. */
fun Settings.forHour(hour: Int): Settings {
    val cap = nightMax?.takeIf { isNight(hour) } ?: return this
    return copy(minBrightness = minOf(minBrightness, cap), maxBrightness = minOf(maxBrightness, cap))
}

/** Steps through "off" (null) and the scenes, in a loop. */
fun PauseScene?.stepOrOff(dir: Int): PauseScene? {
    val all = listOf(null) + PauseScene.entries
    return all[(all.indexOf(this) + dir).mod(all.size)]
}

/** Steps through an enum's values in a loop: +1 forward, -1 back. */
inline fun <reified E : Enum<E>> E.step(dir: Int): E {
    val all = enumValues<E>()
    return all[(ordinal + dir).mod(all.size)]
}
