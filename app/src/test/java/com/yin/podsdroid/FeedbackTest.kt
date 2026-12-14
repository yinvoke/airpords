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
}
