package io.tvled.ui

import io.tvled.data.Lamp
import io.tvled.data.MatterLight
import io.tvled.data.Settings
import io.tvled.data.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupTest {
    @Test fun firstStartOffersOnlyAvailableRoutes() {
        val s = Settings()
        assertEquals(SetupStep.CHOOSE, s.setupStep(false, true))
        assertEquals(SetupStep.KEY, s.setupStep(false, false))
        assertEquals(SetupStep.LIGHTS, s.setupStep(true, false))
        assertEquals(SetupStep.LIGHTS, s.copy(newMatter = MatterLight(1L, 1, true)).setupStep(false, true))
    }

    @Test fun disabledOrMissingLightsDoNotRestartSetup() {
        val light = Lamp("a", "Strip", active = false)
        assertNull(Settings(lamps = listOf(light)).setupStep(false, true))
        assertNull(Settings(gone = listOf(light)).setupStep(false, true))
    }

    @Test fun previewFollowsOnlySelectedZones() {
        val s = Settings(lamps = listOf(Lamp("a", "A", Zone.TOP), Lamp("b", "B", active = false)))
        assertEquals(setOf(Zone.TOP), s.usedZones())
    }
}
