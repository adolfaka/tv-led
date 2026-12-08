package io.tvled.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LampsTest {
    @Test fun aLightNoLongerInYandexIsKeptAsGone() {
        val s = Settings(lamps = listOf(Lamp("old", "Strip", Zone.LEFT), Lamp("new", "Strip")))
        val after = s.withLights(mapOf("new" to "Strip", "other" to "Lamp"))
        assertEquals(listOf(Lamp("new", "Strip")), after.lamps)
        assertEquals(listOf(Lamp("old", "Strip", Zone.LEFT)), after.gone)
    }

    @Test fun aGoneLightThatShowsUpAgainComesBack() {
        val s = Settings(lamps = listOf(Lamp("a", "A")), gone = listOf(Lamp("b", "B", Zone.TOP)))
        val after = s.withLights(mapOf("a" to "A", "b" to "B2"))
        assertEquals(listOf(Lamp("a", "A"), Lamp("b", "B2", Zone.TOP)), after.lamps)
        assertEquals(emptyList<Lamp>(), after.gone)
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

    @Test fun aLightOnMatterOnlyStaysWithoutYandex() {
        val m = MatterLight(node = 0xAB, endpoint = 1, hs = true)
        val alone = Lamp(matterOnlyId(m), "Light", matter = m)
        val after = Settings(lamps = listOf(alone)).withLights(mapOf("x" to "Other"))
        assertEquals(listOf(alone), after.lamps)
        assertEquals(emptyList<Lamp>(), after.gone)
    }

    @Test fun aLightOnMatterDeletedInYandexGoesOnOverMatter() {
        val m = MatterLight(node = 0xCD, endpoint = 1, hs = true)
        val s = Settings(lamps = listOf(Lamp("y", "Strip", Zone.RIGHT, m, cloudColors = true)))
        val after = s.withLights(mapOf("x" to "Other"))
        assertEquals(listOf(Lamp(matterOnlyId(m), "Strip", Zone.RIGHT, m)), after.lamps)
        assertEquals(emptyList<Lamp>(), after.gone)
        // An older version kept it as gone: it comes back too.
        val older = Settings(gone = listOf(Lamp("y", "Strip", matter = m))).withLights(emptyMap())
        assertEquals(listOf(Lamp(matterOnlyId(m), "Strip", matter = m)), older.lamps)
    }

    @Test fun aLightOutOfTheBacklightJustGoes() {
        val after = Settings(lamps = listOf(Lamp("y", "A", active = false))).withLights(emptyMap())
        assertEquals(emptyList<Lamp>(), after.lamps)
        assertEquals(emptyList<Lamp>(), after.gone)
    }

    @Test fun aKeyIsNeededOnlyForLightsNotOnMatter() {
        val m = MatterLight(node = 1, endpoint = 1, hs = true)
        assertEquals(false, Settings(lamps = listOf(Lamp("y", "A", matter = m))).needsKey(true))
        assertEquals(true, Settings(lamps = listOf(Lamp("y", "A"), Lamp("z", "B", matter = m))).needsKey(true))
        assertEquals(false, Settings().needsKey(true))
        assertEquals(true, Settings().needsKey(false))
    }
}
