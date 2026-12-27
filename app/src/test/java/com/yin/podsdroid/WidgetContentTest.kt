package com.yin.podsdroid

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.aap.PodBattery
import com.yin.podsdroid.ble.BleStatus
import com.yin.podsdroid.widget.BatteryWidget.Size
import com.yin.podsdroid.widget.Reading
import com.yin.podsdroid.widget.WidgetContent.Link
import com.yin.podsdroid.widget.widgetPairs
import com.yin.podsdroid.widget.selectedPair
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

    private val failed = AapState(connection = AapConnection.Failed(noSocket = false, detail = null))

    @Test fun limitedModeNeedsOldSystemLinkAndFailedChannel() {
        val old = UiState(linked = true, oldSystem = true, aap = failed)
        assertTrue(old.limited)
        // 系统够新时，连不上就是故障，照常报错
        assertFalse(old.copy(oldSystem = false).limited)
        // 耳机没连着手机（或读不到）时点了连接：不能当成兼容模式
        assertFalse(old.copy(linked = false).limited)
        assertFalse(old.copy(linked = null).limited)
        assertFalse(old.copy(aap = AapState()).limited)
        // 第一次要等连接结果；确认过这个系统不行以后，连接中就直接按兼容模式显示
        val connecting = old.copy(aap = AapState(connection = AapConnection.Connecting("AirPods")))
        assertFalse(connecting.limited)
        assertTrue(connecting.copy(knownLimited = true).limited)
        assertFalse(old.copy(aap = AapState(connection = AapConnection.Connected("AirPods", "00:11")), knownLimited = true).limited)
    }

    @Test fun broadcastBatteryIsOnlyShownWhileLinkedToThisPhone() {
        val nearby = BleStatus(0x0E20, "AirPods Pro", null, 60, null, false, false, false, false, false, true, false, -50, 0L)
        val idle = AapConnection.Idle
        // 耳机没连这台手机（可能连着别的设备，也可能是别人的）：不显示
        assertNull(visibleBroadcast(nearby, false, idle))
        assertNull(visibleBroadcast(nearby, false, AapConnection.Connecting("AirPods")))
        // 系统不让读连接状态时也不猜
        assertNull(visibleBroadcast(nearby, null, idle))
        assertSame(nearby, visibleBroadcast(nearby, true, idle))
        assertSame(nearby, visibleBroadcast(nearby, true, AapConnection.Failed(noSocket = false, detail = null)))
        assertSame(nearby, visibleBroadcast(nearby, null, AapConnection.Connected("AirPods", "00:11")))
    }

    @Test fun fixedSystemsBelowAndroid17AreNotTreatedAsOld() {
        assertTrue(controlChannelFixed(37, "Xiaomi", "CP2A.260605.016"))
        assertFalse(controlChannelFixed(36, "Xiaomi", "BP2A.250605.031"))
        assertFalse(controlChannelFixed(33, "Xiaomi", "TKQ1.221114.001"))
        // Android 16 QPR3 的 Pixel 和 OPPO 系已经修好
        assertTrue(controlChannelFixed(36, "Google", "CP1A.260305.018"))
        assertTrue(controlChannelFixed(36, "Google", "CP11.251209.009"))
        assertFalse(controlChannelFixed(36, "Google", "BP3A.250905.014"))
        for (maker in listOf("OnePlus", "OPPO", "realme")) {
            assertTrue(controlChannelFixed(36, maker, "AP3A.240617.008"))
            assertFalse(controlChannelFixed(35, maker, "AP3A.240617.008"))
        }
        assertFalse(controlChannelFixed(36, "samsung", "BP2A.250605.031"))
        assertFalse(controlChannelFixed(0, null, null))
    }

    @Test fun limitedModeShowsWhateverBatteryTheSystemGives() {
        val limited = UiState(linked = true, oldSystem = true, aap = failed)
        val none = limited.widgetContent(null)
        assertEquals(Link.LIMITED, none.link)
        assertFalse(none.hasData)
        assertFalse(limited.levels().any)

        val system = limited.copy(systemBattery = 80)
        assertEquals(80, system.widgetContent(null).system)
        assertTrue(system.levels().any)
        assertEquals(80, system.levels().lowestPod)
    }

    private val connected = AapConnection.Connected("AirPods", "00:11")
    private fun modeControls(mode: ListeningMode) = mapOf(Aap.Ctl.LISTENING_MODE to mode.code)

    @Test fun togglePairsAreDistinctAndCheckedAgainAgainstTheCurrentDevice() {
        val state = UiState(aap = AapState(connection = connected, info = info("AirPods", "A3441")))
        val pairs = state.widgetPairs()
        assertEquals(3, pairs.size)
        assertTrue(pairs.all { it.first != it.second })
        val custom = pairs.single { it.first == ListeningMode.ANC && it.second == ListeningMode.ADAPTIVE }
        assertEquals(ListeningMode.ADAPTIVE, pairs.selectedPair(custom.code)?.target(ListeningMode.ANC))
        assertEquals(ListeningMode.ANC, custom.target(ListeningMode.ADAPTIVE))
        assertEquals(pairs.first(), pairs.selectedPair(-1))
        fun device(model: String) = state.copy(aap = state.aap.copy(info = info("AirPods", model))).widgetPairs()
        assertEquals(pairs.first(), device("A2084").selectedPair(custom.code))
        assertTrue(device("A3053").isEmpty())
        assertTrue(device("unknown").isEmpty())
        assertTrue(UiState(linked = true, oldSystem = true, aap = failed).widgetPairs().isEmpty())
        val unlocked = state.copy(aap = state.aap.copy(controls = mapOf(Aap.Ctl.ALLOW_OFF_OPTION to 1)))
        assertEquals(6, unlocked.widgetPairs().size)
    }

    @Test fun modeButtonsFollowTheMainScreenRule() {
        // 连着、耳机支持降噪：显示模式按钮，选中耳机报的模式
        val anc = UiState(aap = AapState(connection = connected, info = info("y's airpods5", "A3441"), controls = modeControls(ListeningMode.ANC)))
            .widgetContent(null)
        assertTrue(anc.modes)
        assertEquals(ListeningMode.ANC, anc.mode)
        // AirPods 4（不带降噪）不显示
        assertFalse(UiState(aap = AapState(connection = connected, info = info("AirPods", "A3053"))).widgetContent(null).modes)
        // 没连上、兼容模式都不显示
        assertFalse(UiState().widgetContent(null).modes)
        assertFalse(UiState(linked = true, oldSystem = true, aap = failed).widgetContent(null).modes)
    }

    @Test fun tappedModeShowsBeforeTheHeadsetConfirms() {
        val aap = AapState(connection = connected, controls = modeControls(ListeningMode.ANC))
            .requestMode(ListeningMode.TRANSPARENCY)
        assertEquals(ListeningMode.TRANSPARENCY, UiState(aap = aap).widgetContent(null).mode)
    }

    @Test fun toggleOnlyGoesBetweenTransparencyAndAnc() {
        val pair = UiState(aap = AapState(connection = connected, info = info("AirPods", "A3441")))
            .widgetPairs().selectedPair(0)!!
        fun toggleTarget(mode: ListeningMode?) = pair.target(mode)
        assertEquals(ListeningMode.TRANSPARENCY, toggleTarget(ListeningMode.ANC))
        assertEquals(ListeningMode.ANC, toggleTarget(ListeningMode.TRANSPARENCY))
        // 在别处切到了关闭、自适应，或者还没读到：点一下回到降噪
        assertEquals(ListeningMode.ANC, toggleTarget(ListeningMode.OFF))
        assertEquals(ListeningMode.ANC, toggleTarget(ListeningMode.ADAPTIVE))
        assertEquals(ListeningMode.ANC, toggleTarget(null))
    }

    @Test fun refreshOnlyWidgetsThatShowTheChangedValue() {
        val c = UiState(aap = AapState(connection = connected, controls = modeControls(ListeningMode.ANC)))
            .widgetContent(null).copy(left = Reading(75))
        val mode = c.copy(mode = ListeningMode.TRANSPARENCY)
        assertEquals(listOf(Size.SMALL, Size.WIDE, Size.MODE, Size.MODE_WIDE), Size.entries.filter { mode.changedFor(it, c) })
        val charging = c.copy(left = Reading(75, true))
        assertEquals(listOf(Size.MINI, Size.SMALL, Size.WIDE), Size.entries.filter { charging.changedFor(it, c) })
        val renamed = c.copy(name = "New name")
        assertEquals(listOf(Size.WIDE), Size.entries.filter { renamed.changedFor(it, c) })
        val disconnected = c.copy(link = Link.OFF, modes = false)
        assertTrue(Size.entries.all { disconnected.changedFor(it, c) })
        assertTrue(Size.entries.none { c.changedFor(it, c) })
    }

    @Test fun connectingIsItsOwnState() {
        val c = UiState(aap = AapState(connection = AapConnection.Connecting("AirPods"))).widgetContent(null)
        assertEquals(Link.CONNECTING, c.link)
    }

    @Test fun `the same connection reported twice is handled once`() {
        // 连接广播和伴生设备先后报同一副耳机
        assertTrue(sameArrival("AA:BB:CC:00:11:22", 1_000, "aa:bb:cc:00:11:22", 1_040))
        // 第一次、另一副耳机、隔了很久（重新戴上）都算新的连接
        assertFalse(sameArrival(null, 0, "AA:BB:CC:00:11:22", 1_040))
        assertFalse(sameArrival("AA:BB:CC:00:11:22", 1_000, "AA:BB:CC:00:11:33", 1_040))
        assertFalse(sameArrival("AA:BB:CC:00:11:22", 1_000, "AA:BB:CC:00:11:22", 11_000))
    }
}
