package com.yin.podsdroid

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.aap.ListeningMode.*
import org.junit.Assert.*
import org.junit.Test

class ModeSwitchTest {
    private fun AapState.receive(mode: ListeningMode) =
        reported(AapMessage.Control(Aap.Ctl.LISTENING_MODE, mode.code, 0))

    private fun AapState.write(mode: ListeningMode) =
        requestMode(mode).let { it.beginModeWrite(requireNotNull(it.pendingMode)) }

    @Test fun delayedPreviousReportCannotMoveSelectionAwayFromAdaptive() {
        // 0.5.2 真机顺序：先点降噪，再点自适应。旧回包比目标回包早 1344 ms。
        for (previous in listOf(ANC, OFF, TRANSPARENCY)) {
            val first = AapState().receive(ADAPTIVE).write(previous)
            val last = first.write(ADAPTIVE)
            val stale = last.receive(previous)
            assertEquals(previous, stale.reportedMode)
            assertEquals(ADAPTIVE, stale.displayMode)
            assertSame(last.pendingMode, stale.pendingMode)
            val confirmed = stale.receive(ADAPTIVE)
            assertNull(confirmed.pendingMode)
            assertEquals(ADAPTIVE, confirmed.displayMode)
            assertFalse(confirmed.modeUnconfirmed)
        }
    }

    @Test fun latestChoiceSurvivesObsoleteWriteAndTimeout() {
        val first = AapState().receive(TRANSPARENCY).requestMode(OFF)
        val old = requireNotNull(first.pendingMode)
        val last = first.requestMode(ADAPTIVE)
        assertSame(last, last.requestMode(ADAPTIVE))
        assertSame(last, last.beginModeWrite(old))
        assertSame(last, last.expire(old))
        val waiting = last.beginModeWrite(requireNotNull(last.pendingMode)).receive(OFF)
        assertEquals(TRANSPARENCY, waiting.displayMode)
        assertEquals(ADAPTIVE, waiting.receive(ADAPTIVE).displayMode)
        val expired = waiting.expire(requireNotNull(waiting.pendingMode))
        assertTrue(expired.modeUnconfirmed)
        assertEquals(OFF, expired.displayMode)
        assertEquals(ADAPTIVE, expired.receive(ADAPTIVE).displayMode)
    }

    @Test fun earlierMatchingEchoCannotConsumeAnUnsentRequest() {
        val first = AapState().receive(OFF).write(ADAPTIVE)
        val last = first.write(ANC).requestMode(ADAPTIVE)
        val latest = requireNotNull(last.pendingMode)
        val echo = last.receive(ADAPTIVE).expire(requireNotNull(first.pendingMode))
        assertSame(latest, echo.pendingMode)
        assertTrue(echo.modeQueued)
        assertEquals(OFF, echo.displayMode)
        val written = echo.beginModeWrite(latest).receive(ANC)
        assertEquals(OFF, written.displayMode)
        val confirmed = written.receive(ADAPTIVE)
        assertNull(confirmed.pendingMode)
        assertEquals(ADAPTIVE, confirmed.displayMode)
        assertEquals(TRANSPARENCY, confirmed.receive(TRANSPARENCY).displayMode)
    }
}
