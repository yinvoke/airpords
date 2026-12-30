package com.yin.podsdroid

import android.bluetooth.BluetoothProfile
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.feedback.SocketReason
import com.yin.podsdroid.feedback.classifySocketFailure
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

class ConnectionSelectionTest {
    private val linked = HeadsetOption("linked", true, BluetoothProfile.STATE_DISCONNECTED, false)
    private val audio = HeadsetOption("audio", true, BluetoothProfile.STATE_CONNECTED, false)
    private val playing = audio.copy(device = "playing", playing = true)

    @Test fun playingWinsRegardlessOfOrderAndPreviousDevice() {
        val options = listOf(linked, audio, playing)
        assertEquals(playing, selectHeadset(options, audio.device))
        assertEquals(playing, selectHeadset(options.reversed(), linked.device))
        assertEquals(audio, selectHeadset(listOf(linked, audio), linked.device))
    }

    @Test fun perDeviceAudioWorksEvenWhenAclIsUnreadable() {
        val option = audio.copy(linked = null, playing = null)
        assertEquals(option, selectHeadset(listOf(linked, option), null))
        assertTrue(shouldConnect(option.effectiveLink, 2, false))
    }

    @Test fun proxyUnavailableUsesLinkAndStableTieBreaks() {
        val first = linked.copy(audio = null, playing = null)
        val second = first.copy(device = "second")
        assertEquals(first, selectHeadset(listOf(first, second), null))
        assertEquals(second, selectHeadset(listOf(first, second), second.device))
        assertEquals(first, selectHeadset(listOf(second.copy(linked = false), first), second.device))
        assertNull(selectHeadset(emptyList(), "gone"))
    }

    @Test fun globalAudioDoesNotJustifyConnectingToUnknownCandidates() {
        val option = linked.copy(linked = null, audio = null, playing = null)
        assertFalse(shouldConnect(option.effectiveLink, 3, false))
        assertTrue(shouldConnect(option.effectiveLink, 3, true))
    }

    @Test fun genericFailuresDoNotImplyRefusal() {
        assertEquals(SocketReason.IO, classifySocketFailure(IOException("read failed, socket might closed or timeout")).reason)
        assertEquals(SocketReason.TIMEOUT, classifySocketFailure(IOException(SocketTimeoutException())).reason)
        assertEquals(SocketReason.PERMISSION, classifySocketFailure(IOException(SecurityException())).reason)
        assertEquals(SocketReason.RESET, classifySocketFailure(IOException("ECONNRESET")).reason)
        assertEquals(SocketReason.OTHER, classifySocketFailure(IllegalStateException()).reason)
    }

    @Test fun failureHistoryKeepsSelectionAndFourAttemptsWithoutRawErrors() {
        val lines = mutableListOf<String>()
        val trace = Diagnostics(sink = { lines.add(it) })
        trace.record(Event.PAIRED_MATCHES, 3)
        trace.record(Event.CANDIDATES_LINKED, 2)
        trace.record(Event.CANDIDATES_AUDIO, 1)
        trace.record(Event.SELECTED_A2DP, 2)
        trace.record(Event.SELECTED_PLAYING, 1)
        trace.record(Event.MATCH_UUID)
        trace.record(Event.LINK_UP)
        repeat(4) {
            trace.record(Event.SOCKET_CONSTRUCTOR, it + 1)
            trace.socketFailure(it + 1, IOException("secret device 01:23:45:67:89:AB ECONNREFUSED"))
        }
        trace.record(Event.CONNECT_FAILED, 4)
        repeat(150) { trace.record(Event.UI_FOREGROUND) }
        val snapshot = trace.snapshot()
        assertTrue("PAIRED_MATCHES 3" in snapshot)
        assertTrue("SELECTED_PLAYING 1" in snapshot)
        assertTrue("SOCKET_IO_ERROR 1 reason=REFUSED" in snapshot)
        assertTrue("SOCKET_FAILED 4" in snapshot)
        assertTrue("CONNECT_FAILED 4" in snapshot)
        assertFalse(lines.any { "secret" in it || "01:23" in it })
    }
}
