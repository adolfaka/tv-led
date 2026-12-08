package io.tvled.service

import io.tvled.data.PauseScene
import io.tvled.matter.ColorXy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalScenesTest {
    @Test fun everySceneButAsStopHasALocalOne() {
        for (p in PauseScene.entries) {
            if (p == PauseScene.AS_STOP) assertNull(LocalScenes.of(p)) else assertNotNull(p.name, LocalScenes.of(p))
        }
    }

    @Test fun stillScenesAreSetOnce() {
        assertTrue(LocalScenes.of(PauseScene.NIGHT)!!.still)
        assertTrue(LocalScenes.of(PauseScene.WHITE)!!.still)
        assertTrue(!LocalScenes.of(PauseScene.CANDLE)!!.still)
    }

    @Test fun looksLoopAndFlickerStaysInRange() {
        val party = LocalScenes.of(PauseScene.PARTY)!!
        assertEquals(party.at(0), party.at(party.looks.size.toLong()))
        val candle = LocalScenes.of(PauseScene.CANDLE)!!
        for (n in 0L until 100) {
            val b = candle.at(n).brightness
            assertTrue("$b", b in 26 - 12..45 + 12)
        }
    }

    @Test fun whitesLieOnTheBlackBodyCurve() {
        // 6500 K is close to D65 (x 0.3127, y 0.3290).
        val (x, y) = ColorXy.fromKelvin(6500)
        assertEquals(0.3135, x / 65536.0, 0.003)
        assertEquals(0.3237, y / 65536.0, 0.006)
        // Warmer is redder: x grows.
        assertTrue(ColorXy.fromKelvin(2700).first > ColorXy.fromKelvin(4000).first)
    }
}
