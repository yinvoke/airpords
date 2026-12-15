package com.yin.podsdroid

import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.PodBattery
import com.yin.podsdroid.widget.WidgetContent.Link
import com.yin.podsdroid.widget.widgetContent
import org.junit.Assert.*
import org.junit.Test

class WidgetContentTest {
    private fun info(name: String, model: String) =
        AapMessage.DeviceInfo(name, model, "Apple Inc.", null, null, null, null, null, null, null, null)

    private val last = Prefs.LastDevice("y's AirPods Pro", pro = true)

    @Test fun disconnectedAfterRestartKeepsLastDevice() {
        // 进程刚起来，什么都还没读到：名字和 Pro 图标按上次连过的那副
        val c = UiState().widgetContent(last)
        assertEquals("y's AirPods Pro", c.name)
        assertTrue(c.pro)
        assertEquals(Link.OFF, c.link)
        assertFalse(c.hasData)
    }

    @Test fun connectedDeviceWinsOverLastDevice() {
        val battery = AapMessage.Battery(PodBattery(85, false), PodBattery(82, false), PodBattery(60, true))
        val c = UiState(
            aap = AapState(
                connection = AapConnection.Connected("AirPods", "00:11"),
                battery = battery,
                info = info("y's airpods5", "A3441"),
            ),
        ).widgetContent(last)
        assertEquals("y's airpods5", c.name)
        assertFalse(c.pro)
        assertEquals(Link.CONNECTED, c.link)
        assertEquals(85, c.left.level)
        assertTrue(c.case.charging)
        assertNull(c.system)
        assertTrue(c.hasData)
    }

    @Test fun systemBatteryOnlyWhenNoPartIsKnown() {
        val onlySystem = UiState(systemBattery = 70).widgetContent(null)
        assertEquals(70, onlySystem.system)
        assertTrue(onlySystem.hasData)
        assertEquals("AirPods", onlySystem.name)

        val withCase = UiState(
            systemBattery = 70,
            aap = AapState(battery = AapMessage.Battery(null, null, PodBattery(40, false))),
        ).widgetContent(null)
        assertNull(withCase.system)
        assertEquals(40, withCase.case.level)
    }

    @Test fun connectingIsItsOwnState() {
        val c = UiState(aap = AapState(connection = AapConnection.Connecting("AirPods"))).widgetContent(null)
        assertEquals(Link.CONNECTING, c.link)
    }
}
