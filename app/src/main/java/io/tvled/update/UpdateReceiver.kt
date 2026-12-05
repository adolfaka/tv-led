package io.tvled.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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
                    Intent.ACTION_MY_PACKAGE_REPLACED -> Updates.cleanUp(c)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
