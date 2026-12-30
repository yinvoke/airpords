package com.yin.podsdroid

import com.yin.podsdroid.aap.*
import com.yin.podsdroid.ble.BleStatus
import com.yin.podsdroid.feedback.*
import com.yin.podsdroid.feedback.Diagnostics.Event
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class DiagnosticsTest {
    private fun renderDevice(aap: AapState) =
        deviceSummary("test", "phone", "17", "OS", true, true, true, true, aap)

    @Test fun earSwitchDistinguishesAnActualReportFromThePreferenceAndDefault() {
        val connected = AapState(connection = AapConnection.Connected("secret", "address"))
        assertTrue("earEnabled=? earSource=?" in renderDevice(AapState()))
        assertTrue("earEnabled=true earSource=default earPreference=?" in renderDevice(connected))
        val off = connected.withEarPreference(false)
        assertTrue("earEnabled=false earSource=preference earPreference=false" in renderDevice(off))
        assertTrue("EAR_DETECTION=?" in renderDevice(off))
        val reported = renderDevice(off.reported(AapMessage.Control(Aap.Ctl.EAR_DETECTION, 1, 0)))
        assertTrue("earEnabled=true earSource=reported earPreference=false" in reported)
        assertTrue("EAR_DETECTION=true" in reported)
    }

    @Test fun headsetSettingsOnlyIncludeKnownControlsAndUseTheCorrectByte() {
        val aap = AapState(controls = mapOf(
            Aap.Ctl.CONVERSATION_DETECT to 1, Aap.Ctl.SLEEP_DETECTION to 2, Aap.Ctl.ADAPTIVE_VOLUME to 0,
            Aap.Ctl.ONE_BUD_ANC to 2, Aap.Ctl.ALLOW_OFF_OPTION to 1, Aap.Ctl.MIC_MODE to 0,
            Aap.Ctl.LISTENING_MODE_CONFIGS to 14, 250 to 234,
        ), eq = AapMessage.Eq(1, 2, 51, 52, 53))
        val report = renderDevice(aap.reported(AapMessage.Control(Aap.Ctl.CALL_MANAGEMENT, 0, 3)))
        for (value in listOf("CONVERSATION_DETECT=true", "SLEEP_DETECTION=false", "ADAPTIVE_VOLUME=?",
            "ONE_BUD_ANC=false", "IN_CASE_TONE=?", "ALLOW_OFF=true", "MIC_MODE=0", "MODE_CYCLE=14",
            "CALL_MANAGEMENT=3", "EQ=2 bands=51/52/53")) assertTrue(value, value in report)
        assertFalse("234" in report)
    }

    @Test fun deviceIncludesLocalSwitchesEvenWhenTheyAreNotEffective() {
        val settings = Settings(
            batteryNotification = false, connectPopup = false, debug = true, hideRecents = true,
            lowBatteryAlert = false, smartScan = true, batteryTime = false, usageAnalysis = false,
            limitedHintDismissed = true, recordPlace = true, homeLayout = HomeLayout.LIST,
            hiddenHomeItems = setOf(HomeItem.USAGE), themeMode = ThemeMode.DARK, headGestures = true,
            headLearned = true, postureEnabled = false, postureCalibrated = true,
        )
        val summary = settings.settingsSummary(smartScanActive = false, widgetGlass = true)
        for (value in listOf("popup=false", "notification=false", "lowBattery=false", "smartScan=false",
            "smartScanPreference=true", "batteryTime=false", "usageAnalysis=false", "recordPlace=true",
            "headGestures=true", "headLearned=true", "postureEnabled=false", "postureCalibrated=true",
            "hideRecents=true", "debug=true", "limitedHintDismissed=true", "theme=dark", "widgetGlass=true",
            "homeLayout=list", "hiddenHomeItems=usage")) assertTrue(value, value in summary)
    }

    @Test fun adaptiveContextDistinguishesMissingReportsAndPendingStrength() {
        val diagnostics = Diagnostics()
        diagnostics.adaptiveContext(null, 2, 0)
        assertTrue(diagnostics.snapshot().contains("ADAPTIVE_CONTEXT cycle=? allowOff=2 strengthPending=0"))
    }

    @Test fun logsWrapWithoutReadersAndSnapshotsSurviveClear() = runBlocking {
        val buffer = LogBuffer()
        repeat(725) { buffer.append(it.toString()) }
        val history = withTimeout(1000) { buffer.snapshots.first() }
        buffer.clear()
        assertTrue(withTimeout(1000) { buffer.snapshots.first() }.isEmpty())
        assertEquals((425..724).map { it.toString() }, history)
        buffer.append("next")
        assertEquals(listOf("next"), withTimeout(1000) { buffer.snapshots.first() })
    }

    @Test fun simultaneousLogWritersKeepCompleteLines() = runBlocking {
        val buffer = LogBuffer()
        val writers = List(3) { n ->
            Thread { repeat(100) { buffer.append("$n/$it") } }.apply { start() }
        }
        writers.forEach { it.join() }
        val snapshot = withTimeout(1000) { buffer.snapshots.first() }
        assertEquals(300, snapshot.toSet().size)
        repeat(3) { n ->
            assertEquals(List(100) { "$n/$it" }, snapshot.filter { it.startsWith("$n/") })
        }
    }

    private val info = AapMessage.DeviceInfo(
        "secret-name", "A3441", "vendor", "serial", "9B47", "private",
        null, null, null, "left-secret", "right-secret", listOf("raw"),
    )

    @Test fun lastSeenIsSanitizedAndNeverPresentedAsCurrent() {
        val trace = Diagnostics { 0L }
        fun render(state: AapState) = deviceSummary("test", "phone", "17", "OS", true, true,
            true, false, state, lastHeadset = trace.lastHeadset())
        trace.deviceInfo(info)
        trace.record(Event.SOCKET_CLOSED)
        val disconnected = render(AapState())
        assertTrue("Last seen · AirPods A3441 · firmware 9B47" in disconnected)
        assertFalse("A3441" in render(AapState(connection = AapConnection.Connected("secret", "address"))))
        assertFalse("A3441" in trace.snapshot())
        assertFalse("9B47" in trace.snapshot())
        for (word in listOf("secret", "vendor", "serial", "private", "raw")) {
            assertFalse(word in disconnected || word in trace.snapshot())
        }
        trace.deviceInfo(info.copy(modelNumber = "private", firmware = "serial"))
        assertNull(trace.lastHeadset())
        trace.deviceInfo(info)
        trace.record(Event.TARGET_CHANGED)
        assertNull(trace.lastHeadset())
        trace.deviceInfo(info)
        trace.clear()
        assertNull(trace.lastHeadset())
    }

    @Test fun faultContextSurvivesOverflowWithOneExplicitGapAndNoDuplicates() {
        var ms = 0L
        val trace = Diagnostics { ms }
        trace.record(Event.SOCKET_CONNECTED)
        trace.modeTap(ListeningMode.ANC, ListeningMode.ADAPTIVE, null)
        trace.record(Event.MODE_REQUEST, 4)
        trace.record(Event.MODE_WRITTEN, 4)
        ms = 3000
        trace.record(Event.MODE_UNCONFIRMED, 4)
        repeat(200) { trace.record(Event.MODE_REPORTED, it) }
        val history = trace.snapshot(true).lines()
        assertEquals(120, history.size)
        assertEquals(1, history.count { "MODE_UNCONFIRMED" in it })
        assertTrue("+0ms MODE_TAP 2->4" in history)
        assertTrue("+3000ms MODE_REPORTED 4" in history)
        assertTrue("+3000ms EVENTS_OMITTED 87" in history)
        assertEquals("+3000ms MODE_REPORTED 199", history[118])
        assertEquals("+3000ms MODE_WAIT_MS 3000", history.last())
        assertTrue(trace.snapshot().length < 16000)
        trace.record(Event.CONNECT_FAILED, 3)
        repeat(130) { trace.record(Event.BLE_AVAILABLE) }
        assertTrue("CONNECT_FAILED 3" in trace.snapshot())
        assertFalse("MODE_UNCONFIRMED" in trace.snapshot())
        trace.clear()
        repeat(150) { trace.record(Event.STARTUP) }
        assertFalse("CONNECT_FAILED" in trace.snapshot())
    }

    @Test fun equalMillisecondEntriesArePreservedAtWindowBoundary() {
        val trace = Diagnostics { 0L }
        trace.record(Event.NO_SOCKET)
        repeat(119) { trace.record(Event.AUTO_RETRY) }
        assertEquals(119, trace.snapshot().lines().count { it == "+0ms AUTO_RETRY" })
        assertFalse("OMITTED" in trace.snapshot())
        trace.record(Event.AUTO_RETRY)
        assertTrue("EVENTS_OMITTED 2" in trace.snapshot())
        assertEquals(120, trace.snapshot().lines().size)
    }

    @Test fun controlOnlyConfirmsAfterWriteStartsAndUsesTheCorrectByte() {
        val trace = Diagnostics { 0L }
        val request = AapMessage.Control(Aap.Ctl.CALL_MANAGEMENT, 0, 3)
        trace.controlReported(request)
        assertEquals("", trace.snapshot())
        trace.controlRequested(request)
        trace.controlReported(request)
        trace.controlWriting(request)
        trace.controlWritten(request, true)
        trace.controlReported(request.copy(value2 = 2))
        trace.controlReported(request.copy(value = 1))
        trace.controlTimeout(request)
        assertEquals(listOf("REQUEST", "WRITTEN", "MISMATCH", "CONFIRMED"),
            trace.snapshot().lines().map { it.substringAfter("CONTROL_").substringBefore(' ') })
        assertTrue("CONTROL_MISMATCH CALL_MANAGEMENT=2" in trace.snapshot())
        assertTrue("CONTROL_CONFIRMED CALL_MANAGEMENT=3" in trace.snapshot())
    }

    @Test fun controlRetriesDoNotInheritTimeoutsOrSurviveDisconnect() {
        val trace = Diagnostics { 0L }
        val old = AapMessage.Control(Aap.Ctl.MIC_MODE, 1, 0)
        val retry = old.copy()
        trace.controlRequested(old)
        trace.controlRequested(retry)
        trace.controlTimeout(old)
        assertFalse("UNCONFIRMED" in trace.snapshot())
        trace.controlTimeout(retry)
        assertTrue("CONTROL_UNCONFIRMED MIC_MODE=1" in trace.snapshot())
        trace.controlRequested(retry)
        trace.record(Event.SOCKET_CLOSED)
        trace.controlTimeout(retry)
        trace.controlReported(retry)
        assertTrue("CONTROL_INTERRUPTED MIC_MODE=1" in trace.snapshot())
        assertEquals(1, trace.snapshot().lines().count { "UNCONFIRMED" in it })
        trace.controlRequested(old)
        trace.controlWritten(old, false)
        trace.controlTimeout(old)
        assertTrue(trace.snapshot().endsWith("CONTROL_FAILED MIC_MODE=1"))
        trace.controlRequested(retry)
        trace.clear()
        trace.controlTimeout(retry)
        assertEquals("", trace.snapshot())
    }

    @Test fun packetCountersAreBoundedAndSeparatedByConnection() {
        val trace = Diagnostics { 0L }
        trace.record(Event.SOCKET_CONNECTED)
        repeat(500) { trace.packet(AapMessage.Other(0x17)) }
        trace.packet(null)
        val summary = "+0ms PACKET_COUNTS unparsed=1 unsupported=500 opcodes=17x500"
        assertEquals(listOf("+0ms SOCKET_CONNECTED", "+0ms PACKETS total=501 idle=0ms battery=0 ear=0", summary),
            trace.snapshot().lines())
        trace.record(Event.SOCKET_CLOSED)
        trace.record(Event.SOCKET_CONNECTED)
        assertEquals(1, trace.snapshot().lines().count { it == summary })
        trace.packet(null)
        assertTrue(trace.snapshot().endsWith("unparsed=1 unsupported=0"))
        trace.clear()
        assertEquals("", trace.snapshot())
        // 编号再多也不会把日志撑大
        repeat(400) { trace.packet(AapMessage.Other(it)) }
        assertTrue(trace.snapshot().length < 300)
    }

    @Test fun snapshotTellsAnUnchangedHeadsetFromASilentOne() {
        var ms = 0L
        val trace = Diagnostics { ms }
        trace.record(Event.SOCKET_CONNECTED)
        val battery = AapMessage.Battery(PodBattery(100, true), PodBattery(100, true), PodBattery(46, false))
        repeat(3) { trace.packet(battery) }
        trace.packet(AapMessage.EarDetection(PodPlacement.IN_CASE, PodPlacement.IN_CASE))
        ms = 160_000
        assertTrue(trace.snapshot().endsWith("PACKETS total=4 idle=160000ms battery=3 ear=1"))
        trace.packet(battery)
        assertTrue(trace.snapshot().endsWith("PACKETS total=5 idle=0ms battery=4 ear=1"))
    }

    @Test fun startOfTheConnectionSurvivesManyModeTaps() {
        var ms = 0L
        val trace = Diagnostics { ms }
        repeat(50) { trace.record(Event.STARTUP) }
        trace.record(Event.ACL_CONNECTED)
        trace.record(Event.SOCKET_CONNECTED)
        trace.record(Event.HANDSHAKE_REPLY, 0)
        ms = 400
        trace.record(Event.SESSION_TAKEN)
        // 像 #08A0B1E0 那样连点几十次，每次都没有回应
        repeat(60) {
            ms += 4000
            trace.modeTap(ListeningMode.ANC, ListeningMode.ADAPTIVE, null)
            trace.record(Event.MODE_REQUEST, 4)
            trace.record(Event.MODE_WRITTEN, 4)
            trace.record(Event.MODE_UNCONFIRMED, 4)
        }
        val lines = trace.snapshot().lines()
        assertEquals(120, lines.size)
        for (line in listOf("+0ms ACL_CONNECTED", "+0ms SOCKET_CONNECTED", "+0ms HANDSHAKE_REPLY 0", "+400ms SESSION_TAKEN")) {
            assertEquals(line, 1, lines.count { it == line })
        }
        assertEquals("+240400ms MODE_UNCONFIRMED 4", lines.last())
        assertEquals(1, lines.count { "EVENTS_OMITTED" in it })
    }

    @Test fun onlyFailureSignalsProvideFallbackMailCategories() {
        fun category(event: String) = Feedback("id", "?", "", "+7ms $event").category()
        assertEquals("弹窗通知", category("SERVICE_BLOCKED"))
        assertEquals("电量显示", category("BLE_SCAN_FAILED 2"))
        assertEquals("连接识别", category("NO_DEVICE_DATA"))
        assertEquals("电量显示", category("NO_BATTERY"))
        assertEquals("连接识别", category("SESSION_TAKEN"))
        assertEquals("连接识别", category("CHANNEL_SILENT"))
        assertEquals("其他", category("SERVICE_STARTED"))
        assertEquals("其他", category("SERVICE_BLOCKED untrusted"))
    }

    @Test fun mixedBatterySourcesDoNotExposeBleIdentity() {
        val trace = Diagnostics { 0L }
        val battery = AapMessage.Battery(PodBattery(72, false), null, PodBattery(40, true))
        val ble = BleStatus(123, "private", 60, 80, 50, false, false, true, false, false, true, false, -45, 1000)
        assertEquals("AAP/BLE/AAP", batterySources(battery, ble))
        assertEquals("AAP/?/AAP", batterySources(battery, null))
        trace.battery(battery)
        trace.ear(AapMessage.EarDetection(PodPlacement.IN_EAR, PodPlacement.IN_CASE))
        assertEquals("+0ms BATTERY L=72 R=? C=40+\n+0ms EAR IN_EAR/IN_CASE", trace.snapshot())
    }

    @Test fun textAndPhotoFormsRespectIndependentSelectionsEvenAfterOverflow() {
        val trace = Diagnostics { 0L }
        trace.deviceInfo(info)
        trace.record(Event.CONNECT_FAILED, 2)
        repeat(150) { trace.record(Event.AUTO_RETRY) }
        val report = Feedback("abcdef01-1122-43aa-bbcc-0123456789ab", "test", "A3441", trace.snapshot())
        for (photos in listOf(emptyList(), listOf(byteArrayOf(42)))) {
            val logsOnly = report.copy(device = "").multipart("boundary", photos).decodeToString()
            assertTrue(report.logs in logsOnly)
            assertFalse("A3441" in logsOnly)
            val deviceOnly = report.copy(logs = "").multipart("boundary", photos).decodeToString()
            assertTrue("A3441" in deviceOnly)
            assertFalse("CONNECT_FAILED" in deviceOnly)
            assertFalse(".txt" in deviceOnly)
        }
    }
}
