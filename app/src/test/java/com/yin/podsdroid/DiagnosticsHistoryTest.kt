package com.yin.podsdroid

import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.feedback.DiagnosticsHistory
import com.yin.podsdroid.feedback.exitSummary
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executor

class DiagnosticsHistoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { folder.root.resolve("diagnostics.log") }
    private fun open(at: String) = DiagnosticsHistory(file, "RUN_START $at 1.0", Executor { it.run() })

    @Test fun logSurvivesBeingKilledWithoutWarning() {
        val trace = Diagnostics(open("12-22 10:00:00")::append) { 0L }
        trace.record(Event.SOCKET_CONNECTED)
        trace.record(Event.NO_BATTERY)
        // 没有任何收尾动作，直接开始下一次运行
        val history = open("12-22 10:30:00")
        val next = Diagnostics(history::append) { 0L }
        next.previousExit("SYSTEM_CLEANED SwipeUpClean at 12-22 10:10:00")
        assertEquals(
            listOf(
                "RUN_START 12-22 10:00:00 1.0", "+0ms SOCKET_CONNECTED", "+0ms NO_BATTERY",
                "RUN_START 12-22 10:30:00 1.0", "+0ms PREVIOUS_EXIT SYSTEM_CLEANED SwipeUpClean at 12-22 10:10:00",
            ),
            history.report(next.snapshot()).lines(),
        )
    }

    @Test fun longRunsAreTrimmedButKeepTheirStartTime() {
        val first = open("12-22 09:00:00")
        repeat(5000) { first.append("+${it}ms AUTO_RETRY") }
        assertTrue(file.readLines().size <= 601)
        val second = open("12-22 12:00:00")
        repeat(3) { second.append("+${it}ms STARTUP") }
        val lines = open("12-22 13:00:00").report("+1ms STARTUP").lines()
        assertEquals("RUN_START 12-22 09:00:00 1.0", lines.first())
        assertTrue("+4999ms AUTO_RETRY" in lines)
        assertFalse("+100ms AUTO_RETRY" in lines)
        assertEquals(3, lines.count { it.startsWith("RUN_START") })
        assertEquals("+1ms STARTUP", lines.last())
        assertTrue(lines.size <= 83)
    }

    @Test fun fileNeverGrowsPastItsLimit() {
        var biggest = 0L
        repeat(20) { run ->
            val history = open("12-22 09:00:$run")
            repeat(1000) {
                history.append("+${it}ms " + "X".repeat(it % 700))
                biggest = maxOf(biggest, file.length())
            }
        }
        assertTrue("最大 $biggest", biggest in 40_000..DiagnosticsHistory.MAX_BYTES.toLong())
        assertEquals(listOf("diagnostics.log"), folder.root.list()!!.toList())
        assertTrue(open("12-22 10:00:00").report("now").length < 80 * 301 + 200)
    }

    @Test fun damagedLinesAreDroppedAndClearForgetsEverything() {
        file.writeText("RUN_START 12-22 08:00:00 1.0\n+1ms STARTUP\n\u0000\u0000\u0000\nsecret name\n+2ms BT_ON\n")
        val history = open("12-22 09:00:00")
        assertEquals(
            listOf("RUN_START 12-22 08:00:00 1.0", "+1ms STARTUP", "+2ms BT_ON", "RUN_START 12-22 09:00:00 1.0", "now"),
            history.report("now").lines(),
        )
        history.clear()
        assertEquals("RUN_START 12-22 09:00:00 1.0\nnow", history.report("now"))
        assertEquals(listOf("RUN_START 12-22 09:00:00 1.0"), file.readLines())
    }

    @Test fun unwritableStorageDoesNotBreakTheLog() {
        val history = DiagnosticsHistory(folder.root.resolve("missing/dir/log"), "RUN_START now", Executor { it.run() })
        history.append("+1ms STARTUP")
        assertEquals("RUN_START now\n+1ms STARTUP", history.report("+1ms STARTUP"))
    }

    @Test fun exitReasonKeepsCleanerNamesAndDropsFreeText() {
        assertEquals("SYSTEM_CLEANED SwipeUpClean", exitSummary(13, 0, "SwipeUpClean"))
        assertEquals("USER_REQUESTED SwipeUpClean", exitSummary(10, 0, "stop com.example.app due to SwipeUpClean"))
        assertEquals("CRASH", exitSummary(4, 0, "secret name is null"))
        assertEquals("LOW_MEMORY", exitSummary(3, 0, "null"))
        assertEquals("SIGNALED status=9", exitSummary(2, 9, null))
        assertEquals("USER_REQUESTED", exitSummary(10, 0, "stop com.example due to from process:1"))
        assertEquals("REASON_99", exitSummary(99, 0, null))
    }

    @Test fun totalsKeepCountingAfterEventsScrollOut() {
        val trace = Diagnostics { 0L }
        assertNull(trace.totals())
        repeat(2) { trace.record(Event.SOCKET_CONNECTED) }
        trace.record(Event.NO_BATTERY)
        repeat(500) { trace.record(Event.STARTUP) }
        assertEquals("NO_BATTERY=1 SOCKET_CONNECTED=2", trace.totals())
        trace.clear()
        assertNull(trace.totals())
    }
}
