package io.tvled.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.tvled.App

/** Starts the backlight once the TV has fully started, if that is on in the settings. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (App.store(context).settings.value.autostart) startIfReady(context, "autostart")
    }

    companion object {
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
