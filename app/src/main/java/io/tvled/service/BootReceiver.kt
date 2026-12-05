package io.tvled.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.tvled.App

/** Starts the backlight once the TV has fully started, if that is on in the settings. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = App.store(context)
        val s = store.settings.value
        if (!s.autostart || !store.hasToken.value || s.lamps.isEmpty()) return
        runCatching { ConsentActivity.launch(context) }
            .onFailure { Log.w("BootReceiver", "autostart blocked", it) }
    }
}
