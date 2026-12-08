package io.tvled.yandex

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Hsv(val h: Int, val s: Int, val v: Int)

/** A light's state as Yandex reports it (kept to restore it later). */
data class LightState(
    val on: Boolean? = null,
    val hsv: Hsv? = null,
    val temperatureK: Int? = null,
    val brightness: Int? = null,
    /** The light's scene (gaming, candle…). When set, it wins over the color. */
    val scene: String? = null,
)

data class Light(
    val id: String,
    val name: String,
    val room: String?,
    val online: Boolean,
    val state: LightState,
    /** Ids of the scenes the light accepts (gaming, candle…). */
    val scenes: List<String> = emptyList(),
)

/** A command for one light. Empty fields are not sent. */
data class LampCommand(
    val id: String,
    val on: Boolean,
    val hsv: Hsv? = null,
    val temperatureK: Int? = null,
    val brightness: Int? = null,
    val scene: String? = null,
)

/** The lights in Yandex: [YandexIot] for real, [io.tvled.demo.DemoYandex] in a demo build. Blocking. */
interface YandexApi {
    /** The account's color lights. Throws [YandexIot.HttpError] or another IOException. */
    fun lights(): List<Light>

    fun send(commands: List<LampCommand>)

    companion object {
        /** The client for [token]: made-up lights in a demo build. */
        fun of(token: String): YandexApi = if (io.tvled.BuildConfig.DEMO) io.tvled.demo.DemoYandex else YandexIot(token)
    }
}

/** A blocking client for the Yandex IoT API (https://yandex.ru/dev/dialogs/smart-home/doc/concepts/platform-protocol). */
class YandexIot(private val token: String) : YandexApi {

    /** [retryAfterMs]: how long Yandex asked to wait (its Retry-After header), if it said. */
    class HttpError(val code: Int, message: String, val retryAfterMs: Long? = null) : IOException(message) {
        val unauthorized get() = code == 401 || code == 403

        /** Too many requests (429), or trouble on Yandex's side (5xx): worth waiting longer before the next try. */
        val busy get() = code == 429 || code >= 500

        /**
         * How long to wait before the next command, after [failures] failures in a row: as long as Yandex asked
         * (up to 2 minutes); when busy 5 s, 10 s, 20 s… up to a minute; otherwise 1 s, 2 s, 4 s… up to 15 s.
         */
        fun retryDelayMs(failures: Int): Long {
            val n = (failures - 1).coerceIn(0, 6)
            return retryAfterMs?.coerceIn(1_000, 120_000)
                ?: if (busy) (5_000L shl n).coerceAtMost(60_000) else (1_000L shl n).coerceAtMost(15_000)
        }
    }

    /** The account's color lights (the ones that take HSV). */
    override fun lights(): List<Light> = YandexJson.parseLights(request("GET", "/user/info"))

    override fun send(commands: List<LampCommand>) {
        if (commands.isEmpty()) return
        request("POST", "/devices/actions", YandexJson.actionsBody(commands))
    }

    private fun request(method: String, path: String, body: JSONObject? = null): JSONObject {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/json")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).optString("message") }.getOrNull()
                val retryAfter = c.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.times(1000)
                throw HttpError(code, msg?.takeIf { it.isNotBlank() } ?: "HTTP $code", retryAfter)
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            c.disconnect()
        }
    }

    private companion object {
        const val BASE = "https://api.iot.yandex.net/v1.0"
    }
}

/** What the API's JSON means and says: no network here, so tests can check it. */
internal object YandexJson {
    private const val ON_OFF = "devices.capabilities.on_off"
    private const val COLOR = "devices.capabilities.color_setting"
    private const val RANGE = "devices.capabilities.range"

    /** The color lights (the ones that take HSV) in a `/user/info` answer, sorted by room and name. */
    fun parseLights(info: JSONObject): List<Light> {
        val rooms = info.optJSONArray("rooms").objects().associate { it.optString("id") to it.optString("name") }
        return info.optJSONArray("devices").objects()
            .filter { d ->
                d.optString("type").startsWith("devices.types.light") &&
                    d.optJSONArray("capabilities").objects().any {
                        it.optString("type") == COLOR &&
                            it.optJSONObject("parameters")?.optString("color_model") == "hsv"
                    }
            }
            .map { d ->
                Light(
                    id = d.getString("id"),
                    name = d.optString("name"),
                    room = rooms[d.optString("room")]?.takeIf { it.isNotBlank() },
                    online = d.optString("state", "online") == "online",
                    state = parseState(d.optJSONArray("capabilities")),
                    scenes = d.optJSONArray("capabilities").objects()
                        .firstOrNull { it.optString("type") == COLOR }
                        ?.optJSONObject("parameters")?.optJSONObject("color_scene")
                        ?.optJSONArray("scenes").objects()
                        .map { it.optString("id") }.filter { it.isNotBlank() },
                )
            }
            .sortedWith(compareBy({ it.room ?: "" }, { it.name }))
    }

    /** The body of `/devices/actions` for [commands]: a scene wins over a color, a color over a temperature. */
    fun actionsBody(commands: List<LampCommand>): JSONObject {
        val devices = JSONArray()
        for (c in commands) {
            val actions = JSONArray().put(action(ON_OFF, "on", c.on))
            if (c.on) {
                c.scene?.let { actions.put(action(COLOR, "scene", it)) }
                if (c.scene == null) c.hsv?.let {
                    actions.put(action(COLOR, "hsv", JSONObject().put("h", it.h).put("s", it.s).put("v", it.v)))
                }
                if (c.scene == null && c.hsv == null) c.temperatureK?.let { actions.put(action(COLOR, "temperature_k", it)) }
                c.brightness?.let { actions.put(action(RANGE, "brightness", it)) }
            }
            devices.put(JSONObject().put("id", c.id).put("actions", actions))
        }
        return JSONObject().put("devices", devices)
    }

    private fun action(type: String, instance: String, value: Any) =
        JSONObject().put("type", type).put("state", JSONObject().put("instance", instance).put("value", value))

    private fun parseState(caps: JSONArray?): LightState {
        var s = LightState()
        for (c in caps.objects()) {
            val st = c.optJSONObject("state") ?: continue
            when (c.optString("type") to st.optString("instance")) {
                ON_OFF to "on" -> s = s.copy(on = st.optBoolean("value"))
                RANGE to "brightness" -> s = s.copy(brightness = st.optDouble("value").takeIf { !it.isNaN() }?.toInt())
                COLOR to "hsv" -> st.optJSONObject("value")?.let {
                    s = s.copy(hsv = Hsv(it.optInt("h"), it.optInt("s"), it.optInt("v", 100)))
                }
                COLOR to "temperature_k" -> s = s.copy(temperatureK = st.optInt("value"))
                // Yandex reports a scene as an object {"id": "gaming", …} but accepts it as a string "gaming".
                COLOR to "scene" -> s = s.copy(
                    scene = (st.optJSONObject("value")?.optString("id") ?: st.optString("value"))
                        .takeIf { it.isNotBlank() && !it.startsWith("{") }
                )
            }
        }
        return s
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}

/** Takes the OAuth token out of what a person pasted: the token itself, "OAuth …" or a URL with access_token. */
object TokenText {
    private val inUrl = Regex("""access_token=([^&\s#]+)""")
    private val shape = Regex("""^[A-Za-z0-9_\-.]{20,300}$""")

    fun clean(raw: String): String? {
        var t = raw.trim()
        inUrl.find(t)?.let { t = it.groupValues[1] }
        t = t.removePrefix("OAuth ").removePrefix("Bearer ").trim()
        return t.takeIf { shape.matches(it) }
    }
}
