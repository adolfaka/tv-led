package io.tvled.capture

/**
 * Tells from `dumpsys tv_input` whether the TV is showing an HDMI input right now.
 *
 * The sign: the main TV Input Framework session (mainSessionToken) is on the service of a
 * hardware HDMI port (from the TvInputHardwareManager list). Such a picture bypasses Android's
 * graphics and never reaches the capture, so the backlight has to pause.
 */
object HdmiDetector {
    private val mainToken = Regex("""mainSessionToken:\s*(\S+)""")
    private val hardware = Regex(
        // The braces are escaped: Android's regex engine (ICU) is stricter than the JVM's.
        """hdmi_port=(\d+)[^\}]*\}\s*,\s*mInfo:\s*TvInputInfo\{id=([^,\s]+)"""
    )

    /** The input's name ("HDMI 2"), or null when no HDMI input is on screen. */
    fun activeHdmi(dump: String): String? {
        val token = mainToken.find(dump)?.groupValues?.get(1) ?: return null
        if (token == "null") return null
        val inputId = sessions(dump)[token] ?: return null
        val service = inputId.serviceOf()
        hardware.findAll(dump).forEach { m ->
            if (m.groupValues[2].serviceOf() == service) return "HDMI ${m.groupValues[1]}"
        }
        // Unusual firmware: an input missing from the hardware list but clearly HDMI.
        return if (inputId.contains("hdmi", ignoreCase = true)) "HDMI" else null
    }

    /** sessionToken → inputId for every session in sessionStateMap. */
    private fun sessions(dump: String): Map<String, String> {
        val section = dump.substringAfter("sessionStateMap", "").substringBefore("mainSessionToken")
        return section.split("\$SessionState@").drop(1).mapNotNull { block ->
            val input = Regex("""inputId:\s*(\S+)""").find(block)?.groupValues?.get(1)
            val token = Regex("""sessionToken:\s*(\S+)""").find(block)?.groupValues?.get(1)
            if (input != null && token != null) token to input else null
        }.toMap()
    }

    /** "pkg/.Service/HW6" → "pkg/.Service": a port and the device on it share one service. */
    private fun String.serviceOf() = substringBeforeLast('/')
}
