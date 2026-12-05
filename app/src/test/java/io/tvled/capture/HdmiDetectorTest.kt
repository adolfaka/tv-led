package io.tvled.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HdmiDetectorTest {
    /** Real output from a Yandex TV with a PS5 on HDMI 2 on screen. */
    private val onHdmi2 = javaClass.classLoader!!.getResource("tv_input_hdmi2.txt")!!.readText()

    @Test fun detectsHdmi2() {
        assertEquals("HDMI 2", HdmiDetector.activeHdmi(onHdmi2))
    }

    @Test fun noMainSessionMeansNoHdmi() {
        val apps = onHdmi2.replace(Regex("""mainSessionToken:\s*\S+"""), "mainSessionToken: null")
        assertNull(HdmiDetector.activeHdmi(apps))
    }

    @Test fun softwareInputIsNotHdmi() {
        // Yandex's broadcast channels are a software input: their picture is captured.
        val efir = onHdmi2.replace(
            "inputId: com.droidlogic.tvinput/.services.Hdmi2InputService/HDMI200004",
            "inputId: com.yandex.tv.input.efir/com.yandex.tv.live.efir.rich.RichTvInputService",
        )
        assertNull(HdmiDetector.activeHdmi(efir))
    }

    @Test fun emptyDumpIsSafe() {
        assertNull(HdmiDetector.activeHdmi(""))
    }
}
