package io.tvled.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.tvled.App
import io.tvled.data.chosen
import io.tvled.data.needsKey
import io.tvled.matter.Matter

/** Starts the backlight once the TV has fully started, if that is on in the settings. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The receiver is exported for the system's boot broadcasts: anything else, sent by another app, is ignored.
        if (intent.action !in BOOT_ACTIONS) return
        if (App.store(context).settings.value.autostart) startIfReady(context, "autostart")
    }

    companion object {
        private val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
        )

        /** Turns the backlight on, if it has lights (and a key, for those not on Matter). */
        fun startIfReady(context: Context, why: String) {
            val store = App.store(context)
            val s = store.settings.value
            if (s.chosen.isEmpty() || (!store.hasToken.value && s.needsKey(Matter.supported))) return
            Log.i("BootReceiver", "start: $why")
            runCatching { ConsentActivity.launch(context) }
                .onFailure { Log.w("BootReceiver", "$why blocked", it) }
        }
    }
}
