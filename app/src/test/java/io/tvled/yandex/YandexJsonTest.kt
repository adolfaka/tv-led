package io.tvled.yandex

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YandexJsonTest {
    // A /user/info answer as Yandex gives it, cut down: a color strip, a white-only bulb, a socket.
    private val info = JSONObject(
        """
        {"rooms": [{"id": "r1", "name": "Living room"}, {"id": "r2", "name": "Bedroom"}],
         "devices": [
          {"id": "strip", "name": "LED strip", "room": "r1", "type": "devices.types.light.strip", "state": "online",
           "capabilities": [
            {"type": "devices.capabilities.on_off", "state": {"instance": "on", "value": true}},
            {"type": "devices.capabilities.range", "state": {"instance": "brightness", "value": 42.0}},
            {"type": "devices.capabilities.color_setting",
             "parameters": {"color_model": "hsv", "color_scene": {"scenes": [{"id": "gaming"}, {"id": "night"}]}},
             "state": {"instance": "scene", "value": {"id": "night", "name": "Night"}}}]},
          {"id": "bulb", "name": "Bulb", "room": "r2", "type": "devices.types.light", "state": "offline",
           "capabilities": [
            {"type": "devices.capabilities.color_setting", "parameters": {"color_model": "hsv"},
             "state": {"instance": "hsv", "value": {"h": 30, "s": 80, "v": 100}}}]},
          {"id": "white", "name": "White bulb", "room": "r2", "type": "devices.types.light",
           "capabilities": [{"type": "devices.capabilities.color_setting", "parameters": {"temperature_k": {}}}]},
          {"id": "socket", "name": "Socket", "type": "devices.types.socket",
           "capabilities": [{"type": "devices.capabilities.on_off"}]}]}
        """,
    )

    @Test fun onlyColorLights() {
        assertEquals(listOf("bulb", "strip"), YandexJson.parseLights(info).map { it.id }) // Bedroom before Living room
    }

    @Test fun stripState() {
        val strip = YandexJson.parseLights(info).first { it.id == "strip" }
        assertEquals("Living room", strip.room)
        assertTrue(strip.online)
        assertEquals(true, strip.state.on)
        assertEquals(42, strip.state.brightness)
        assertEquals("night", strip.state.scene) // reported as an object, kept as its id
        assertEquals(listOf("gaming", "night"), strip.scenes)
    }

    @Test fun bulbState() {
        val bulb = YandexJson.parseLights(info).first { it.id == "bulb" }
        assertFalse(bulb.online)
        assertEquals(Hsv(30, 80, 100), bulb.state.hsv)
        assertNull(bulb.state.scene)
        assertTrue(bulb.scenes.isEmpty())
    }

    @Test fun emptyAnswerIsSafe() = assertTrue(YandexJson.parseLights(JSONObject("{}")).isEmpty())

    private fun actions(c: LampCommand) =
        YandexJson.actionsBody(listOf(c)).getJSONArray("devices").getJSONObject(0).getJSONArray("actions")

    private fun instances(c: LampCommand) = actions(c).let { a ->
        (0 until a.length()).map { a.getJSONObject(it).getJSONObject("state").getString("instance") }
    }

    @Test fun sceneIsSentAsAString() {
        val a = actions(LampCommand("strip", on = true, hsv = Hsv(1, 2, 3), scene = "gaming"))
        assertEquals(listOf("on", "scene"), (0 until a.length()).map { a.getJSONObject(it).getJSONObject("state").getString("instance") })
        assertEquals("gaming", a.getJSONObject(1).getJSONObject("state").getString("value"))
    }

    @Test fun colorWinsOverTemperature() {
        assertEquals(
            listOf("on", "hsv", "brightness"),
            instances(LampCommand("b", on = true, hsv = Hsv(120, 50, 100), temperatureK = 4000, brightness = 60)),
        )
        assertEquals(listOf("on", "temperature_k"), instances(LampCommand("b", on = true, temperatureK = 4000)))
    }

    @Test fun offSendsOnlyOff() {
        assertEquals(listOf("on"), instances(LampCommand("b", on = false, hsv = Hsv(1, 2, 3), brightness = 9)))
    }
}
