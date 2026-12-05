package io.tvled.capture

/** Which app is on screen, from `dumpsys activity activities` (read through the TV's debugging). */
object ForegroundApp {
    /** Asks only for the line that matters: the dump is long. */
    const val QUERY = "dumpsys activity activities | grep mResumedActivity"

    // mResumedActivity: ActivityRecord{d718aef u0 org.smarttube.stable/com.liskovsoft….PlaybackActivity t8336}
    private val resumed = Regex("""mResumedActivity: ActivityRecord\{\S+ u\d+ ([A-Za-z0-9_.]+)/""")

    /** The package of the app on screen; null when the dump doesn't say. */
    fun parse(dump: String): String? = resumed.find(dump)?.groupValues?.get(1)
}
