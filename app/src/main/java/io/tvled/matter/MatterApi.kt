package io.tvled.matter

import android.content.Context
import io.tvled.BuildConfig
import io.tvled.data.MatterLight
import io.tvled.demo.DemoMatter

/** What TV LED does with lights over Matter: [MatterLink] on a real TV, [DemoMatter] in a demo build. */
interface MatterApi {
    /** Joins the light whose window another admin opened, with its [code]. */
    suspend fun commission(code: String): MatterLight

    /** Joins a new (reset) light over Bluetooth and gives it the Wi-Fi. */
    suspend fun commissionNew(code: String, ssid: String, password: String, progress: (Stage) -> Unit): MatterLight

    /** Opens a window on the light for another app (Yandex…). */
    suspend fun share(light: MatterLight): ShareCode

    /** Leaves the light's admins, best effort. */
    suspend fun forget(light: MatterLight)

    suspend fun set(light: MatterLight, on: Boolean, hue: Int, saturation: Int, brightness: Int, transitionMs: Int)

    suspend fun white(light: MatterLight, kelvin: Int, brightness: Int, transitionMs: Int)

    suspend fun state(light: MatterLight): MatterState

    suspend fun restore(light: MatterLight, state: MatterState)

    /** Makes the light show itself (it blinks) for [seconds], to tell it from the others. */
    suspend fun identify(light: MatterLight, seconds: Int)
}

/** The Matter side of TV LED, real or made up. */
object Matter {
    /** Whether Matter runs here at all. */
    val supported: Boolean get() = BuildConfig.DEMO || MatterLink.supported

    /** The link, started on first use; null where Matter can't run. */
    fun get(context: Context): MatterApi? = if (BuildConfig.DEMO) DemoMatter else MatterLink.get(context)
}
