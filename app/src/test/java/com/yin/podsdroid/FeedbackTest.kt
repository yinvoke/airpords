package com.yin.podsdroid

import com.yin.podsdroid.aap.*
import com.yin.podsdroid.feedback.*
import org.junit.Assert.*
import org.junit.Test

class FeedbackTest {
    private fun mode(value: ListeningMode) = AapMessage.Control(Aap.Ctl.LISTENING_MODE, value.code, 0)

    @Test fun unknownLinkCanTryOneCandidateButDoesNotGuessBetweenHeadsets() {
        assertTrue(shouldConnect(null, 1, false))
        assertFalse(shouldConnect(null, 2, false))
        assertFalse(shouldConnect(false, 1, false))
        assertTrue(shouldConnect(false, 1, true))
        assertTrue(shouldConnect(true, 2, false))
        assertFalse(shouldConnect(null, 0, true))
    }

    @Test fun audioIsRequestedOnlyWhenTheSystemSaysItIsDisconnected() {
        assertTrue(audioMissing(0))   // 未连接
        assertFalse(audioMissing(1))  // 正在连
        assertFalse(audioMissing(2))  // 已连接
        assertFalse(audioMissing(3))  // 正在断开
        assertFalse(audioMissing(null))
    }

    @Test fun modeRequiresMatchingReport() {
        val request = ModeRequest(ListeningMode.ANC)
        val waiting = AapState(pendingMode = request)
            .reported(mode(ListeningMode.TRANSPARENCY))
            .reported(AapMessage.Control(Aap.Ctl.AUTO_ANC_STRENGTH, 2, 0))
        assertSame(request, waiting.pendingMode)
        assertEquals(ListeningMode.TRANSPARENCY.code, waiting.controls[Aap.Ctl.LISTENING_MODE])
        val confirmed = waiting.reported(mode(ListeningMode.ANC))
        assertNull(confirmed.pendingMode)
        assertFalse(confirmed.expire(request).modeUnconfirmed)
        assertFalse(confirmed.needsModeRetry())
    }

    @Test fun noConfirmationPreservesActualModeAndAllowsRetry() {
        val first = ModeRequest(ListeningMode.ANC)
        val waiting = AapState(pendingMode = first).reported(mode(ListeningMode.ADAPTIVE))
        val expired = waiting.expire(first)
        assertNull(expired.pendingMode)
        assertTrue(expired.modeUnconfirmed)
        assertEquals(ListeningMode.ADAPTIVE.code, expired.controls[Aap.Ctl.LISTENING_MODE])
        assertFalse(expired.reported(mode(ListeningMode.ANC)).modeUnconfirmed)
        val second = ModeRequest(ListeningMode.ANC)
        assertSame(second, waiting.copy(pendingMode = second).expire(first).pendingMode)
        assertTrue(AapState(battery = AapMessage.Battery(null, null, null)).needsModeRetry())
    }

    @Test fun refreshOpensANewChannelOnlyWhenTheHeadsetIsConnectedButNotAnswering() {
        val battery = AapMessage.Battery(PodBattery(90, false), null, null)
        val connected = AapState(connection = AapConnection.Connected("AirPods", "address"))
        // 真机上遇到过：模式到了，电量一直没到
        assertTrue(connected.reported(mode(ListeningMode.ANC)).stuck)
        assertFalse(connected.copy(battery = battery).stuck)
        assertTrue(connected.copy(battery = battery, modeUnconfirmed = true).stuck)
        assertFalse(AapState().stuck)
        assertFalse(AapState(connection = AapConnection.Connecting("AirPods")).stuck)
    }

    @Test fun rawIdentityAndFailureMessagesNeverReachReport() {
        val info = AapMessage.DeviceInfo(
            "Private Name", "A3441", "Apple", "SERIAL", "9B47", "INTERNAL", null, null, null,
            "LEFT", "RIGHT", listOf("private raw data"),
        )
        fun render(aap: AapState) = deviceSummary("0.5.2", "Xiaomi 14", "17", "OS4", true, true, true, true, aap)
        val state = AapState(connection = AapConnection.Connected("Private Name", "01:23:45:67:89:ab"), info = info)
        val summary = render(state)
        assertTrue(summary.contains("A3441"))
        assertTrue(summary.contains("9B47"))
        val failure = render(state.copy(connection = AapConnection.Failed(false, "Private failure"),
            info = info.copy(modelNumber = "Private", firmware = "SERIAL")))
        for (secret in listOf("Private", "01:23", "SERIAL", "INTERNAL", "LEFT", "RIGHT", "raw data")) {
            assertFalse(summary.contains(secret))
            assertFalse(failure.contains(secret))
        }
        assertFalse(state.copy(info = info.copy(modelNumber = "A3053")).needsModeRetry())
    }

    @Test fun contactIsOptionalPrivateAndSingle() {
        val email = "user.test+pods@example.co.uk"
        assertTrue(validContact(""))
        assertTrue(validContact(email))
        for (bad in listOf("a", "a@@a.b", "a..b@c.d", "a@-b.c", "$email\r\nCc: $email",
            "$email,$email", "a".repeat(65) + "@example.com", "a@b.")) {
            assertFalse(validContact(bad))
        }
        assertFalse(Feedback("id", "text", "", "", contact = email).preview().contains(email))
    }

    @Test fun boundedLogIsFrozenAndClearable() {
        val trace = Diagnostics()
        repeat(122) { trace.record(Diagnostics.Event.MODE_REPORTED, it) }
        val snapshot = trace.snapshot()
        trace.clear()
        assertEquals("", trace.snapshot())
        assertEquals(120, snapshot.lines().size)
        assertTrue(snapshot.lines().first().endsWith("MODE_REPORTED 2"))
        assertTrue(snapshot.endsWith("MODE_REPORTED 121"))
    }

    @Test fun connectionActionsAreDistinctFromAutomaticConnection() {
        val trace = Diagnostics { 0L }
        trace.record(Diagnostics.Event.ACL_CONNECTED)
        trace.record(ConnectAction.CONNECT_TAP)
        trace.record(ConnectAction.MANUAL_RETRY)
        trace.record(ConnectAction.PULL_REFRESH)
        trace.record(Diagnostics.Event.ALREADY_CONNECTED)
        assertEquals(listOf("ACL_CONNECTED", "CONNECT_TAP", "MANUAL_RETRY", "PULL_REFRESH", "ALREADY_CONNECTED"),
            trace.snapshot().lines().map { it.removePrefix("+0ms ") })
    }

    @Test fun modeTapDistinguishesPendingTargetFromHighlightAndEarbudReport() {
        var now = 0L
        val trace = Diagnostics { now }
        trace.modeTap(null, ListeningMode.TRANSPARENCY, null)
        trace.record(Diagnostics.Event.MODE_SHOWN, 3)
        trace.modeTap(ListeningMode.TRANSPARENCY, ListeningMode.OFF, null)
        now += 977
        trace.modeTap(ListeningMode.TRANSPARENCY, ListeningMode.ADAPTIVE, ListeningMode.OFF)
        now += 732
        trace.modeReported(1, ListeningMode.ADAPTIVE)
        now += 1303
        trace.modeReported(4, ListeningMode.ADAPTIVE)
        trace.record(Diagnostics.Event.MODE_SHOWN, 4)
        val log = trace.snapshot().lines()
        assertEquals("+0ms MODE_TAP ?->3", log.first())
        assertTrue("+977ms MODE_TAP 3->4 pending=1" in log)
        assertTrue("+1709ms MODE_MISMATCH 1" in log)
        assertTrue("+3012ms MODE_CONFIRMED 4" in log)
        assertEquals(listOf("+0ms MODE_SHOWN 3", "+3012ms MODE_SHOWN 4"), log.filter { "MODE_SHOWN" in it })
        trace.clear()
        assertEquals("", trace.snapshot())
    }

    @Test fun firstModeTimingIgnoresInvalidReportsAndResetsOnReconnect() {
        var ms = 100L
        val trace = Diagnostics { ms }
        trace.record(Diagnostics.Event.SOCKET_CONNECTED)
        ms += 20
        trace.modeReported(255, null)
        ms += 380
        trace.modeReported(3, ListeningMode.ANC)
        ms += 30
        trace.modeReported(2, ListeningMode.ANC)
        trace.record(Diagnostics.Event.SOCKET_CLOSED)
        ms += 5000
        trace.record(Diagnostics.Event.SOCKET_CONNECTED)
        ms += 120
        trace.modeReported(4, null)
        val log = trace.snapshot().lines()
        assertEquals(listOf("+400ms MODE_FIRST_MS 400", "+5550ms MODE_FIRST_MS 120"),
            log.filter { "MODE_FIRST_MS" in it })
        assertTrue("+20ms MODE_INVALID 255" in log)
        assertTrue("+400ms MODE_MISMATCH 3" in log)
        assertTrue("+430ms MODE_CONFIRMED 2" in log)
        trace.record(Diagnostics.Event.SOCKET_CONNECTED)
        trace.clear()
        trace.modeReported(3, null)
        assertFalse("MODE_FIRST_MS" in trace.snapshot())
    }

    @Test fun missingModeDurationIsSnapshotOnlyAndBounded() {
        var now = 0L
        val trace = Diagnostics { now }
        repeat(120) { trace.record(ConnectAction.MANUAL_RETRY) }
        now = 500
        trace.record(Diagnostics.Event.SOCKET_CONNECTED)
        now = 6200
        val snapshot = trace.snapshot(waitingForMode = true)
        assertEquals(120, snapshot.lines().size)
        assertTrue(snapshot.endsWith("+6200ms MODE_WAIT_MS 5700"))
        assertFalse("MODE_WAIT_MS" in trace.snapshot())
        trace.record(Diagnostics.Event.SOCKET_CLOSED)
        assertFalse("MODE_WAIT_MS" in trace.snapshot(waitingForMode = true))
    }

    @Test fun strengthSummaryRequiresRealReportAndOldTimeoutCannotClearNewRequest() {
        val id = Aap.Ctl.AUTO_ANC_STRENGTH
        val first = StrengthRequest(75)
        val next = StrengthRequest(75)
        val pending = AapState(pendingStrength = first, controls = mapOf(id to 75))
        fun render(state: AapState) = deviceSummary("test", "phone", "17", "OS", true, true, true, true, state)
        assertTrue("strength=? pendingStrength=75" in render(pending))
        val mismatch = pending.reported(AapMessage.Control(id, 50, 0))
        assertTrue("strength=50 pendingStrength=75" in render(mismatch))
        val expired = mismatch.expire(first)
        assertNull(expired.pendingStrength)
        assertEquals(50, expired.reportedStrength)
        val retry = expired.copy(pendingStrength = next).expire(first).reported(mode(ListeningMode.ANC))
        assertSame(next, retry.pendingStrength)
        val confirmed = retry.reported(AapMessage.Control(id, 75, 0))
        assertNull(confirmed.pendingStrength)
        assertEquals(75, confirmed.reportedStrength)
    }

    @Test fun categorizeOnlyStrengthFailuresWhenDescriptionIsAmbiguous() {
        fun category(event: String) = Feedback("id", "?", "", "+50ms $event 50").category()
        assertEquals("降噪模式", category("STRENGTH_UNCONFIRMED"))
        assertEquals("降噪模式", category("STRENGTH_WRITE_FAILED"))
        assertEquals("其他", category("STRENGTH_CONFIRMED"))
    }
}
