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
 * [scene] is the Yandex scene id; [whiteK] a white light of that temperature instead; neither (AS_STOP) means
 * "do what On stop says". A light with [Lamp.ownScenes] gets TV LED's own version of each (`service/LocalScenes`).
 *
 * The list is what a Yandex LED strip accepts (it reports its scenes at start, see
 * `lamp …: scenes=[…]` in the log). It has no "sunset": Yandex refuses that one for the strip.
 */
enum class PauseScene(@StringRes val title: Int, val scene: String?, val whiteK: Int? = null) {
    AS_STOP(R.string.scene_as_stop, null),
    WHITE(R.string.scene_white, null, whiteK = 4000),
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
 * How fast the lights react. [intervalMs] is how often commands go to the cloud, [matterMs] how often they go to the
 * lights on Matter (over the LAN: no rate limit, a step lands in tens of ms), [smoothMs] is the time constant of the smoothing (longer is smoother): in that time a color goes about two
 * thirds of the way to a new one.
 */
enum class Speed(@StringRes val title: Int, @StringRes val hint: Int, val intervalMs: Long, val matterMs: Long, val smoothMs: Long) {
    FAST(R.string.speed_fast, R.string.speed_fast_hint, 450, 150, 120),
    NORMAL(R.string.speed_normal, R.string.speed_normal_hint, 800, 250, 300),
    ADAPTIVE(R.string.speed_adaptive, R.string.speed_adaptive_hint, 650, 180, 450),
    SMOOTH(R.string.speed_smooth, R.string.speed_smooth_hint, 1500, 400, 800),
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

/**
 * A chosen light. [id] is its Yandex id, or [MATTER_ONLY] and its node for one not in Yandex. With [matter], its
 * colors go over the LAN ([viaMatter]) unless the person sent them through the cloud ([cloudColors]); its pause
 * scenes are Yandex's own, through the cloud, unless TV LED plays its own over the LAN ([ownScenes]).
 */
data class Lamp(
    val id: String,
    val name: String,
    val zone: Zone = Zone.ALL,
    val matter: MatterLight? = null,
    /** On Matter but in Yandex too: colors through the cloud anyway (the person's choice). */
    val cloudColors: Boolean = false,
    /** On Matter and in Yandex: TV LED's own scenes over the LAN rather than Yandex's through the cloud. */
    val localScenes: Boolean = false,
    /** In the backlight. One taken out stays known, with its zone and its Matter link. */
    val active: Boolean = true,
    /** Its share of the backlight's brightness, in % (10..100): a light near the sofa may want less than the strip. */
    val brightness: Int = 100,
    /** Its own white balance step (-3..3), added to [Settings.whiteBalance]: lights of different makes tint differently. */
    val whiteBalance: Int = 0,
) {
    /** On Matter only, not in Yandex. */
    val matterOnly: Boolean get() = id.startsWith(MATTER_ONLY)

    /** In Yandex: reachable through the cloud. */
    val inYandex: Boolean get() = !matterOnly

    /** Colors, off and restore go over Matter, not through the cloud. */
    val viaMatter: Boolean get() = matter != null && (matterOnly || !cloudColors)

    /** Pause scenes are TV LED's own, played over Matter; otherwise Yandex's, through the cloud. */
    val ownScenes: Boolean get() = viaMatter && (matterOnly || localScenes)
}

/** The id prefix of a light on Matter only: "matter:" and its node in hex. */
const val MATTER_ONLY = "matter:"

fun matterOnlyId(m: MatterLight) = MATTER_ONLY + m.node.toString(16)

/**
 * Whether the backlight needs a Yandex key: for a light whose colors go through the cloud, or with no lights at all
 * where Matter can't run (lights then only come from Yandex). Yandex's scenes on a Matter light need it too, but
 * without it that light plays TV LED's own.
 */
fun Settings.needsKey(matterSupported: Boolean): Boolean = chosen.any { !it.viaMatter } || (chosen.isEmpty() && !matterSupported)

/** The lights in the backlight. */
val Settings.chosen: List<Lamp> get() = lamps.filter { it.active }

/** A known light, in the backlight or not. */
fun Settings.lamp(id: String): Lamp? = lamps.firstOrNull { it.id == id }

/** [transform] applied to the known light [id]. */
fun Settings.withLamp(id: String, transform: (Lamp) -> Lamp): Settings = copy(lamps = lamps.map { if (it.id == id) transform(it) else it })

/**
 * The chosen lights as Yandex has them now ([found]: id → name), with current names. A light no longer in Yandex
 * (deleted there, or removed and added again with a new id) moves to [Settings.gone]: it gets no commands, and the
 * person sees it and removes it. One that shows up again comes back.
 */
fun Settings.withLights(found: Map<String, String>): Settings {
    val (here, missing) = lamps.partition { it.id in found || it.matterOnly }
    val (back, still) = gone.partition { it.id in found }
    // One on Matter still works without Yandex: it stays, as a light on Matter alone, in the backlight or not.
    val (kept, lost) = (missing + still).partition { it.matter != null }
    val alone = kept.map { it.copy(id = matterOnlyId(it.matter!!), cloudColors = false, localScenes = false) }
        .filter { a -> here.none { it.id == a.id } }.distinctBy { it.id }
    return copy(
        lamps = (here + back).map { l -> found[l.id]?.let { l.copy(name = it) } ?: l } + alone,
        // One out of the backlight, with nothing to keep, just goes.
        gone = lost.filter { it in still || it.active },
    )
}

data class Settings(
    /** The known lights: those in the backlight ([chosen]) and those taken out of it. */
    val lamps: List<Lamp> = emptyList(),
    /** Chosen lights no longer in Yandex: kept, and shown, until the person removes them. */
    val gone: List<Lamp> = emptyList(),
    val minBrightness: Int = 5,
    val maxBrightness: Int = 100,
    val saturation: Int = 130,
    /** White balance, -3 (cooler) to 3 (warmer); 0 is as is. See [io.tvled.engine.ColorMath.whiteGains]. */
    val whiteBalance: Int = 0,
    val speed: Speed = Speed.NORMAL,
    val softenFlashes: Boolean = false,
    val profile: Profile = Profile.CUSTOM,
    val savedCustom: Tuning? = null,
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
    /** A small window over every app while the backlight runs: what TV LED sees ([io.tvled.service.Overlay]). */
    val overlay: Boolean = false,
    /** At night (from [nightFrom] to [nightTo] o'clock) the lights are no brighter than this, in %. null: off. */
    val nightMax: Int? = null,
    /** Apps with a scene of their own: while one is on screen the backlight pauses on its scene (package → scene). */
    val appScenes: Map<String, PauseScene> = emptyMap(),
    /**
     * A light TV LED joined over Bluetooth that isn't tied to a chosen light yet: once it shows up in Yandex (shared
     * there from TV LED, it gets a new id), the person ties it to that light on the Matter screen.
     */
    val newMatter: MatterLight? = null,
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
