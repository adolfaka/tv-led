package io.tvled.service

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** A transparent screen: asks for screen capture consent and starts the service. */
class ConsentActivity : ComponentActivity() {
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            AmbientService.start(this, r.resultCode, data)
        } else {
            AmbientRuntime.update { it.copy(phase = Phase.STOPPED, message = getString(io.tvled.R.string.msg_no_consent)) }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            AmbientRuntime.update { it.copy(phase = Phase.STARTING, message = null) }
            try {
                consent.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
            } catch (e: ActivityNotFoundException) {
                AmbientService.startShell(this) // no consent dialog: capture through the TV's debugging
                finish()
            }
        }
    }

    companion object {
        /** Whether the system has a screen capture consent dialog (Yandex TVs don't). */
        fun systemConsentAvailable(context: Context): Boolean {
            val intent = context.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent()
            return context.packageManager.resolveActivity(intent, 0) != null
        }

        /** Starts the backlight the way this TV allows. */
        fun launch(context: Context) {
            if (!systemConsentAvailable(context)) {
                AmbientRuntime.update { it.copy(phase = Phase.STARTING, message = null) }
                AmbientService.startShell(context)
                return
            }
            context.startActivity(
                Intent(context, ConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
