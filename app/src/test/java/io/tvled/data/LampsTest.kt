package io.tvled.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LampsTest {
    @Test fun aLightAddedAgainLeavesItsOldIdBehind() {
        val s = Settings(lamps = listOf(Lamp("old", "Strip", Zone.LEFT), Lamp("new", "Strip")))
        assertEquals(listOf(Lamp("new", "Strip")), s.withLights(mapOf("new" to "Strip", "other" to "Lamp")).lamps)
    }

    @Test fun namesFollowYandexAndZonesStay() {
        val s = Settings(lamps = listOf(Lamp("a", "Old name", Zone.TOP)))
        assertEquals(listOf(Lamp("a", "New name", Zone.TOP)), s.withLights(mapOf("a" to "New name")).lamps)
    }

    @Test fun aMatterLinkSurvivesARename() {
        val m = MatterLight(node = 7, endpoint = 1, hs = true)
        val s = Settings(lamps = listOf(Lamp("a", "Old", matter = m)))
        assertEquals(listOf(Lamp("a", "New", matter = m)), s.withLights(mapOf("a" to "New")).lamps)
    }
}
