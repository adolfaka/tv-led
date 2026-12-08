package io.tvled.matter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StageTest {
    @Test fun theSdksStagesMapToTheScreensSteps() {
        assertEquals(Stage.WIFI, Stage.of("WiFiNetworkSetup"))
        assertEquals(Stage.WIFI, Stage.of("WiFiNetworkEnable"))
        assertEquals(Stage.JOIN, Stage.of("FindOperationalForStayActive"))
        assertEquals(Stage.JOIN, Stage.of("SendComplete"))
        assertNull(Stage.of("SendNOC"))
        assertNull(Stage.of(null))
    }
}
