package io.tvled.service

import io.tvled.data.Lamp
import io.tvled.data.MatterLight
import io.tvled.yandex.Hsv
import io.tvled.yandex.LampCommand
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LightSenderTest {
    private val linked = Lamp("a", "Strip", matter = MatterLight(node = 0x1234, endpoint = 1, hs = true))
    private val cloud = Lamp("b", "Lamp")

    @Test fun colorsAndOffGoOverMatter() {
        assertTrue(goesOverMatter(LampCommand("a", on = true, hsv = Hsv(120, 80, 100), brightness = 60), linked))
        assertTrue(goesOverMatter(LampCommand("a", on = false), linked))
    }

    @Test fun scenesAndWhitesStayWithYandex() {
        assertFalse(goesOverMatter(LampCommand("a", on = true, scene = "night"), linked))
        assertFalse(goesOverMatter(LampCommand("a", on = true, temperatureK = 4500), linked))
        assertFalse(goesOverMatter(LampCommand("a", on = true), linked))
    }

    @Test fun lightsWithoutMatterStayWithYandex() {
        assertFalse(goesOverMatter(LampCommand("b", on = true, hsv = Hsv(0, 100, 100)), cloud))
        assertFalse(goesOverMatter(LampCommand("c", on = false), null))
    }
}
