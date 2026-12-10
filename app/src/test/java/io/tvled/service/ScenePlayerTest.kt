package io.tvled.service

import io.tvled.data.DarkMode
import io.tvled.data.Lamp
import io.tvled.data.MatterLight
import io.tvled.data.PauseScene
import io.tvled.data.Settings
import io.tvled.data.matterOnlyId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScenePlayerTest {
    private val m1 = MatterLight(1, 1, hs = true)
    private val m2 = MatterLight(2, 1, hs = true)
    private val cloud = Lamp("cloud", "Торшер")
    private val yandexScenes = Lamp("strip", "Лента", matter = m1)
    private val ownScenes = Lamp("bed", "Лампа", matter = m2, localScenes = true)
    private val alone = MatterLight(3, 1, hs = true).let { Lamp(matterOnlyId(it), "Matter", matter = it) }
    private val all = listOf(cloud, yandexScenes, ownScenes, alone)

    @Test fun eachLightPlaysTheScenesItIsSetTo() {
        val plan = ScenePlayer.plan(PauseScene.GAMING, all, withCloud = true, scenes = emptyMap())
        assertEquals(listOf(m2, alone.matter), plan.own)
        assertEquals(listOf("cloud", "strip"), plan.cloud.map { it.id })
        assertTrue(plan.cloud.all { it.scene == "gaming" })
    }

    @Test fun aWhiteGoesOverMatterWhereverItCan() {
        val plan = ScenePlayer.plan(PauseScene.WHITE, all, withCloud = true, scenes = emptyMap())
        assertEquals(listOf(m1, m2, alone.matter), plan.own)
        assertEquals(listOf("cloud"), plan.cloud.map { it.id })
        assertEquals(4000, plan.cloud.single().temperatureK)
    }

    @Test fun withoutYandexEveryMatterLightPlaysTvLedsScenes() {
        val plan = ScenePlayer.plan(PauseScene.NIGHT, all, withCloud = false, scenes = emptyMap())
        assertEquals(listOf(m1, m2, alone.matter), plan.own)
        assertTrue(plan.cloud.isEmpty())
    }

    @Test fun aSceneALightLacksIsTvLedsOnMatterAndSkippedInTheCloud() {
        val scenes = mapOf("cloud" to listOf("night"), "strip" to listOf("night"))
        val plan = ScenePlayer.plan(PauseScene.GAMING, all, withCloud = true, scenes = scenes)
        assertEquals(listOf(m1, m2, alone.matter), plan.own)
        assertTrue(plan.cloud.isEmpty())
        assertEquals(listOf(cloud), plan.rest) // does what On stop says
    }

    @Test fun onlyALightInTheCloudWithoutTheSceneIsLeftToOnStop() {
        val scenes = mapOf("cloud" to listOf("candle", "night"), "strip" to listOf("gaming"))
        assertEquals(listOf(cloud), ScenePlayer.plan(PauseScene.GAMING, all, withCloud = true, scenes = scenes).rest)
        assertTrue(ScenePlayer.plan(PauseScene.NIGHT, all, withCloud = true, scenes = scenes).rest.isEmpty())
        // A white needs no scene; scenes not known yet (or no key) leave nobody out.
        assertTrue(ScenePlayer.plan(PauseScene.WHITE, all, withCloud = true, scenes = scenes).rest.isEmpty())
        assertTrue(ScenePlayer.plan(PauseScene.GAMING, all, withCloud = true, scenes = emptyMap()).rest.isEmpty())
        assertTrue(ScenePlayer.plan(PauseScene.GAMING, all, withCloud = false, scenes = scenes).rest.isEmpty())
    }

    @Test fun samplesFollowTheSettings() {
        val s = Settings(minBrightness = 10, maxBrightness = 60)
        assertEquals(10, Samples.of(Trial.MIN_BRIGHTNESS, s).single()!!.brightness)
        assertEquals(60, Samples.of(Trial.MAX_BRIGHTNESS, s).single()!!.brightness)
        assertNull(Samples.of(Trial.DARK_SCENES, s.copy(darkMode = DarkMode.OFF)).single())
        assertEquals(30, Samples.of(Trial.NIGHT_BRIGHTNESS, s.copy(nightMax = 30)).single()!!.brightness)
        assertEquals(2, Samples.of(Trial.SPEED, s).size)
    }
}
