package io.tvled.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.tvled.service.AmbientService
import io.tvled.service.BootReceiver
import kotlin.concurrent.thread

/** Android's installer's answer, and the app replaced by an update. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val pending = goAsync()
        thread(name = "update-status") {
            try {
                when (intent.action) {
                    Updates.ACTION_STATUS -> Updates.status(c, intent)
                    Intent.ACTION_MY_PACKAGE_REPLACED -> {
                        Updates.cleanUp(c)
                        // The install killed the backlight: turn it back on, as it was.
                        if (AmbientService.wasRunning(c)) BootReceiver.startIfReady(c, "after update")
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
