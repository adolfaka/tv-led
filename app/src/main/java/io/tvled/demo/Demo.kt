package io.tvled.demo

import android.util.Log
import io.tvled.data.Lamp
import io.tvled.data.MatterLight
import io.tvled.data.SettingsStore
import io.tvled.data.Zone
import io.tvled.data.matterOnlyId
import io.tvled.matter.MatterApi
import io.tvled.matter.MatterException
import io.tvled.matter.MatterState
import io.tvled.matter.ShareCode
import io.tvled.matter.Stage
import io.tvled.yandex.Hsv
import io.tvled.yandex.LampCommand
import io.tvled.yandex.Light
import io.tvled.yandex.LightState
import io.tvled.yandex.YandexApi
import io.tvled.yandex.YandexIot
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlin.concurrent.thread

/*
 * A demo build (-Pdemo): made-up lights, as a real home might have them, to try every screen without touching
 * real lights. Nothing goes to Yandex or to a light.
 */

/** The demo's names in the TV's language, so screenshots in English show English names. */
/** The log tag of every command the demo's lights get: `adb logcat -s Demo`. */
private const val TAG = "Demo"

private fun tr(ru: String, en: String) = if (Locale.getDefault().language == "ru") ru else en

private val ALL_SCENES = listOf(
    "candle", "christmas", "fairy", "gaming", "miracle", "night", "northern", "party", "reading", "romance", "snake",
)

/** The ids the demo starts with. */
internal object DemoIds {
    const val STRIP = "d3m0-5tr1p-0001-aaaa-000000000001" // on Matter too
    const val FLOOR = "d3m0-f100r-0002-bbbb-000000000002"
    const val BED = "d3m0-bed00-0003-cccc-000000000003" // offline
    const val NIGHT = "d3m0-n1ght-0004-dddd-000000000004" // no scenes
    const val KITCHEN = "d3m0-k1tch-0005-eeee-000000000005" // no room
    const val OLD = "d3m0-01d00-0006-ffff-000000000006" // chosen once, deleted in Yandex since
    const val STRIP_NODE = 0x5EED0001L
    const val ALONE_NODE = 0x5EED0002L
}

/** The demo's Yandex account: lights in rooms, one offline, one without scenes, one without a room. */
object DemoYandex : YandexApi {
    private val lights = ConcurrentHashMap<String, Light>()

    init {
        listOf(
            Light(DemoIds.STRIP, tr("Лента", "LED strip"), tr("Гостиная", "Living room"), true, LightState(on = true, hsv = Hsv(30, 60, 100), brightness = 80), ALL_SCENES),
            Light(DemoIds.FLOOR, tr("Торшер", "Floor lamp"), tr("Гостиная", "Living room"), true, LightState(on = true, temperatureK = 3000, brightness = 60),
                listOf("candle", "night", "reading", "romance")),
            Light(DemoIds.BED, tr("Лампа у кровати", "Bedside lamp"), tr("Спальня", "Bedroom"), false, LightState(on = false), ALL_SCENES),
            Light(DemoIds.NIGHT, tr("Ночник", "Night light"), tr("Детская", "Kids' room"), true, LightState(on = true, hsv = Hsv(220, 80, 100), brightness = 20)),
            Light(DemoIds.KITCHEN, tr("Подсветка кухни", "Kitchen lights"), null, true, LightState(on = false), ALL_SCENES),
        ).forEach { lights[it.id] = it }
    }

    override fun lights(): List<Light> {
        Thread.sleep(400)
        return lights.values.sortedWith(compareBy({ it.room ?: "" }, { it.name }))
    }

    override fun send(commands: List<LampCommand>) {
        for (c in commands) {
            Log.d(TAG, "yandex ${lights[c.id]?.name ?: c.id}: on=${c.on} hsv=${c.hsv} k=${c.temperatureK} b=${c.brightness} scene=${c.scene}")
            val l = lights[c.id] ?: throw YandexIot.HttpError(404, "device not found")
            if (c.scene != null && c.scene !in l.scenes) throw YandexIot.HttpError(400, "scene ${c.scene} isn't supported")
            lights[c.id] = l.copy(state = if (!c.on) l.state.copy(on = false) else LightState(
                on = true, hsv = c.hsv ?: l.state.hsv.takeIf { c.temperatureK == null && c.scene == null },
                temperatureK = c.temperatureK, brightness = c.brightness ?: l.state.brightness, scene = c.scene,
            ))
        }
    }

    /** A light shared from TV LED shows up in Yandex a while later, with a new id, as a real one does. */
    fun addLater(node: Long, ms: Long) {
        val id = "$NEW%04x-0000-%012x".format(node and 0xFFFF, node)
        if (lights.containsKey(id)) return
        thread(isDaemon = true) {
            Thread.sleep(ms)
            add(id, tr("Лента", "LED strip"))
        }
    }

    /** A light added that way, again after a restart: the made-up account lives only in memory. */
    fun add(id: String, name: String) {
        lights[id] = Light(id, name, tr("Гостиная", "Living room"), true, LightState(on = true, hsv = Hsv(0, 0, 100)), ALL_SCENES)
    }

    const val NEW = "d3m0-n3w00-"
}

/**
 * The demo's Matter: joining takes a few seconds per step. A code of all ones fails as if no light waited for
 * pairing, all twos as if the Wi-Fi password were wrong; any other 11 or 21 digits work.
 */
object DemoMatter : MatterApi {
    private val states = ConcurrentHashMap<Long, MatterState>()

    override suspend fun commission(code: String): MatterLight {
        delay(2_500)
        check(code)
        return MatterLight(0x5EED1000L + (code.hashCode().toLong() and 0xFFF), 1, hs = true)
    }

    override suspend fun commissionNew(code: String, ssid: String, password: String, progress: (Stage) -> Unit): MatterLight {
        progress(Stage.FIND); delay(1_500)
        if (code.all { it == '1' }) throw MatterException("no light is waiting for pairing over Bluetooth", hint = MatterException.Hint.NOT_FOUND_BLE)
        progress(Stage.CONNECT); delay(1_500)
        progress(Stage.SECURE); delay(2_000)
        progress(Stage.WIFI); delay(2_000)
        if (code.all { it == '2' }) throw MatterException("commissioning failed: error 3 (WiFiNetworkEnable)", hint = MatterException.Hint.WIFI)
        progress(Stage.JOIN); delay(2_000)
        return MatterLight(0x5EED2000L + (System.currentTimeMillis() and 0xFFF), 1, hs = true)
    }

    private fun check(code: String) {
        if (code.all { it == '1' }) throw MatterException("no light with this code on the network", hint = MatterException.Hint.NOT_FOUND)
    }

    override suspend fun share(light: MatterLight): ShareCode {
        delay(1_200)
        DemoYandex.addLater(light.node, 20_000)
        return ShareCode("34970112332", "MT:Y.K9042C00KA0648G00")
    }

    override suspend fun forget(light: MatterLight) = delay(600)

    override suspend fun set(light: MatterLight, on: Boolean, hue: Int, saturation: Int, brightness: Int, transitionMs: Int) {
        Log.d(TAG, "matter ${light.node.toString(16)}: on=$on h=$hue s=$saturation b=$brightness")
        states[light.node] = MatterState(on, brightness * 254 / 100, 0, hue * 254 / 360, saturation * 254 / 100)
    }

    override suspend fun white(light: MatterLight, kelvin: Int, brightness: Int, transitionMs: Int) {
        Log.d(TAG, "matter ${light.node.toString(16)}: white ${kelvin}K b=$brightness")
        states[light.node] = MatterState(true, brightness * 254 / 100, 2, 1_000_000 / kelvin, 0)
    }

    override suspend fun state(light: MatterLight): MatterState = states[light.node] ?: MatterState(true, 200, 2, 370, 0)

    override suspend fun restore(light: MatterLight, state: MatterState) { states[light.node] = state }

    override suspend fun identify(light: MatterLight, seconds: Int) = delay(300)
}

/** The demo's first start: a Yandex key and a few chosen lights, among them one on Matter alone and one gone. */
object Demo {
    fun seed(store: SettingsStore) {
        store.settings.value.lamps.filter { it.id.startsWith(DemoYandex.NEW) }.forEach { DemoYandex.add(it.id, it.name) }
        if (store.hasToken.value || store.settings.value.lamps.isNotEmpty()) return
        store.setToken("demo-token-not-a-real-one-0000")
        val strip = MatterLight(DemoIds.STRIP_NODE, 1, hs = true)
        val alone = MatterLight(DemoIds.ALONE_NODE, 1, hs = true)
        store.update {
            it.copy(
                lamps = listOf(
                    Lamp(DemoIds.STRIP, tr("Лента", "LED strip"), Zone.ALL, strip),
                    Lamp(DemoIds.FLOOR, tr("Торшер", "Floor lamp"), Zone.LEFT),
                    Lamp(DemoIds.BED, tr("Лампа у кровати", "Bedside lamp")),
                    Lamp(matterOnlyId(alone), tr("Светильник Matter", "Matter light"), Zone.RIGHT, alone),
                    Lamp(DemoIds.OLD, tr("Старая лента", "Old strip")),
                ),
            )
        }
    }
}
