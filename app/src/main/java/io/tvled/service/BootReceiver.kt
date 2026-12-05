package io.tvled.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.tvled.App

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

        /** Turns the backlight on, if it has a key and lights. */
        fun startIfReady(context: Context, why: String) {
            val store = App.store(context)
            if (!store.hasToken.value || store.settings.value.lamps.isEmpty()) return
            Log.i("BootReceiver", "start: $why")
            runCatching { ConsentActivity.launch(context) }
                .onFailure { Log.w("BootReceiver", "$why blocked", it) }
        }
    }
}
