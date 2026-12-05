package io.tvled.update

import android.app.job.JobParameters
import android.app.job.JobService
import kotlin.concurrent.thread

/** The week's update check (scheduled by [Updates.init] on the APK from the releases). */
class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread(name = "update-check") { jobFinished(params, Updates.check(applicationContext)) }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
