package io.tvled.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/** Settings in SharedPreferences; the token is stored encrypted with a key from the Android Keystore. */
class SettingsStore(context: Context) {
    // A demo build keeps its own, so it never mixes its made-up lights with real ones.
    private val prefs = context.getSharedPreferences(if (io.tvled.BuildConfig.DEMO) "settings-demo" else "settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _hasToken = MutableStateFlow(prefs.contains(KEY_TOKEN))
    val hasToken: StateFlow<Boolean> = _hasToken.asStateFlow()

    fun update(transform: (Settings) -> Settings) {
        _settings.update { old ->
            transform(old).normalized().also { save(it) }
        }
    }

    fun token(): String? = prefs.getString(KEY_TOKEN, null)?.let(TokenCipher::decrypt)

    fun setToken(token: String?) {
        prefs.edit {
            if (token == null) remove(KEY_TOKEN) else putString(KEY_TOKEN, TokenCipher.encrypt(token))
        }
        _hasToken.value = token != null
    }

    private fun Settings.normalized(): Settings {
        val min = minBrightness.coerceIn(1, 100)
        return copy(
            minBrightness = min,
            maxBrightness = maxBrightness.coerceIn(min, 100),
            saturation = saturation.coerceIn(50, 250),
            whiteBalance = whiteBalance.coerceIn(-3, 3),
            nightMax = nightMax?.coerceIn(1, 100),
            nightFrom = nightFrom.mod(24),
            nightTo = nightTo.mod(24),
            lamps = lamps.map { it.copy(brightness = it.brightness.coerceIn(10, 100), whiteBalance = it.whiteBalance.coerceIn(-3, 3)) },
        )
    }

    private fun load(): Settings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return Settings()
        return runCatching {
            val o = JSONObject(raw)
            Settings(
                lamps = lamps(o.optJSONArray("lamps")),
                gone = lamps(o.optJSONArray("gone")),
                minBrightness = o.optInt("min", 5),
                maxBrightness = o.optInt("max", 100),
                saturation = o.optInt("sat", 130),
                whiteBalance = o.optInt("wb", 0),
                profile = enumOr(o.optString("profile"), Profile.CUSTOM),
                softenFlashes = o.optBoolean("softenFlashes", false),
                savedCustom = o.optJSONObject("custom")?.let {
                    val min = it.optInt("min", 5).coerceIn(1, 100)
                    Tuning(min, it.optInt("max", 100).coerceIn(min, 100),
                        it.optInt("sat", 130).coerceIn(50, 250), enumOr(it.optString("speed"), Speed.NORMAL))
                },
                speed = enumOr(o.optString("speed"), Speed.NORMAL),
                darkMode = enumOr(o.optString("dark"), DarkMode.DIM),
                stopAction = enumOr(o.optString("stop"), StopAction.RESTORE),
                hdmiScene = enumOr(o.optString("hdmiScene"), PauseScene.GAMING),
                standbyScene = enumOr(o.optString("standbyScene"), PauseScene.NIGHT),
                protectedScene = o.optString("protectedScene").let {
                    if (it == OFF) null else enumOr(it, PauseScene.NIGHT)
                },
                autostart = o.optBoolean("autostart", false),
                overlay = o.optBoolean("overlay", false),
                nightMax = o.optInt("nightMax", -1).takeIf { it > 0 },
                appScenes = o.optJSONObject("apps")?.let { apps ->
                    apps.keys().asSequence().mapNotNull { pkg ->
                        PauseScene.entries.firstOrNull { it.name == apps.optString(pkg) }?.let { pkg to it }
                    }.toMap()
                }.orEmpty(),
                newMatter = o.optJSONObject("newMatter")?.let(::matterLight),
                nightFrom = o.optInt("nightFrom", 23),
                nightTo = o.optInt("nightTo", 7),
            ).normalized()
        }.getOrElse {
            Log.w(TAG, "settings unreadable, using defaults", it)
            Settings()
        }
    }

    private fun save(s: Settings) {
        val o = JSONObject()
            .put("lamps", json(s.lamps))
            .put("gone", json(s.gone))
            .put("min", s.minBrightness)
            .put("max", s.maxBrightness)
            .put("sat", s.saturation)
            .put("wb", s.whiteBalance)
            .put("profile", s.profile.name)
            .put("softenFlashes", s.softenFlashes)
            .put("custom", s.savedCustom?.let {
                JSONObject().put("min", it.min).put("max", it.max).put("sat", it.saturation).put("speed", it.speed.name)
            })
            .put("speed", s.speed.name)
            .put("dark", s.darkMode.name)
            .put("stop", s.stopAction.name)
            .put("hdmiScene", s.hdmiScene.name)
            .put("standbyScene", s.standbyScene.name)
            .put("protectedScene", s.protectedScene?.name ?: OFF)
            .put("autostart", s.autostart)
            .put("overlay", s.overlay)
            .put("nightMax", s.nightMax ?: -1)
            .put("apps", JSONObject().also { o -> s.appScenes.forEach { (pkg, scene) -> o.put(pkg, scene.name) } })
            .apply { s.newMatter?.let { put("newMatter", json(it)) } }
            .put("nightFrom", s.nightFrom)
            .put("nightTo", s.nightTo)
        prefs.edit { putString(KEY_SETTINGS, o.toString()) }
    }

    private fun lamps(a: JSONArray?): List<Lamp> = (0 until (a?.length() ?: 0)).map { i ->
        val l = a!!.getJSONObject(i)
        Lamp(
            id = l.getString("id"),
            name = l.optString("name"),
            zone = enumOr(l.optString("zone"), Zone.ALL),
            matter = l.optJSONObject("matter")?.let(::matterLight),
            cloudColors = l.optBoolean("cloudColors", false),
            localScenes = l.optBoolean("localScenes", false),
            active = l.optBoolean("active", true),
            brightness = l.optInt("bright", 100),
            whiteBalance = l.optInt("wb", 0),
        )
    }

    private fun json(lamps: List<Lamp>) = JSONArray(lamps.map {
        JSONObject().put("id", it.id).put("name", it.name).put("zone", it.zone.name).apply {
            it.matter?.let { m -> put("matter", json(m)) }
            if (it.cloudColors) put("cloudColors", true)
            if (it.localScenes) put("localScenes", true)
            if (!it.active) put("active", false)
            if (it.brightness != 100) put("bright", it.brightness)
            if (it.whiteBalance != 0) put("wb", it.whiteBalance)
        }
    })

    private fun matterLight(m: JSONObject) = MatterLight(m.getLong("node"), m.getInt("ep"), m.optBoolean("hs", true))

    private fun json(m: MatterLight) = JSONObject().put("node", m.node).put("ep", m.endpoint).put("hs", m.hs)

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback

    private companion object {
        const val TAG = "SettingsStore"
        const val KEY_SETTINGS = "settings"
        const val KEY_TOKEN = "token"
        const val OFF = "OFF"
    }
}

private object TokenCipher {
    private const val ALIAS = "yandex_token"
    private const val TRANSFORM = "AES/GCM/NoPadding"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun decrypt(stored: String): String? = runCatching {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(c.doFinal(bytes, 12, bytes.size - 12))
    }.getOrNull()
}
