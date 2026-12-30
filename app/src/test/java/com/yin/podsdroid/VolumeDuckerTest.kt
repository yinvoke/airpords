package com.yin.podsdroid

import com.yin.podsdroid.react.Ducked
import com.yin.podsdroid.react.VolumeDucker
import com.yin.podsdroid.react.VolumePort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class VolumeDuckerTest {
    /** @param echo 耳机收到音量后又报回来，按蓝牙的 0–127 换算过一遍 */
    private class FakePort(start: Int, override val max: Int, val echo: Boolean = false) : VolumePort {
        val sets = mutableListOf<Int>()
        override var ducked: Ducked? = null
        override var onHeadset = true
        override var volume = start
            set(value) {
                sets += value
                field = if (echo) ((value * 127f / max).roundToInt() * max / 127f).roundToInt() else value
            }
    }

    private var now = 0L
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val moved = mutableListOf<Int>()

    private fun ducker(port: VolumePort) = VolumeDucker(port, { ms, block ->
        val timer = (now + ms) to block
        timers += timer
        val cancel: () -> Unit = { timers -= timer }
        cancel
    }, { moved += it })

    private fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = timers.minByOrNull { it.first }?.takeIf { it.first <= end } ?: break
            timers -= next
            now = next.first
            next.second()
        }
        now = end
    }

    @Test fun fadesDownAndBackInSmallSteps() {
        val port = FakePort(60, 150)
        val ducker = ducker(port)
        assertTrue(ducker.duck())
        advance(VolumeDucker.DUCK_MS)
        assertEquals(listOf(55, 50, 45, 40, 35, 30, 25, 20), port.sets)
        assertEquals(Ducked(60, 20), port.ducked)

        port.sets.clear()
        assertTrue(ducker.restore(now = false))
        advance(VolumeDucker.RESTORE_MS)
        assertEquals(60, port.volume)
        assertEquals(16, port.sets.size)
        assertEquals(port.sets.sorted(), port.sets)
        assertNull(port.ducked)
        assertTrue(timers.isEmpty())
    }

    @Test fun coarseVolumeOnlySetsEachLevelOnce() {
        val port = FakePort(5, 15)
        ducker(port).duck()
        advance(VolumeDucker.DUCK_MS)
        assertEquals(listOf(4, 3, 2), port.sets)
    }

    @Test fun stopsAsSoonAsTheUserChangesTheVolume() {
        val port = FakePort(60, 150)
        val ducker = ducker(port)
        ducker.duck()
        advance(100)
        port.volume = 90
        advance(VolumeDucker.DUCK_MS)
        assertEquals(90, port.volume)
        assertEquals(1, moved.size)
        assertFalse(ducker.restore(now = false))
        assertEquals(90, port.volume)

        // 还原途中也一样
        ducker.duck()
        advance(VolumeDucker.DUCK_MS)
        ducker.restore(now = false)
        advance(100)
        port.volume = 10
        advance(VolumeDucker.RESTORE_MS)
        assertEquals(10, port.volume)
        assertNull(port.ducked)
    }

    @Test fun talkingAgainWhileRestoringKeepsTheOriginal() {
        val port = FakePort(60, 150)
        val ducker = ducker(port)
        ducker.duck()
        advance(VolumeDucker.DUCK_MS)
        ducker.restore(now = false)
        advance(300)
        assertTrue(port.volume in 21..59)
        assertTrue(ducker.duck())
        advance(VolumeDucker.DUCK_MS)
        assertEquals(20, port.volume)
        ducker.restore(now = false)
        advance(VolumeDucker.RESTORE_MS)
        assertEquals(60, port.volume)
    }

    @Test fun restoringAtOnceSkipsTheFade() {
        val port = FakePort(60, 150)
        val ducker = ducker(port)
        ducker.duck()
        advance(100) // 压低到一半就断开
        assertTrue(ducker.restore(now = true))
        assertEquals(60, port.volume)
        assertNull(port.ducked)
        assertTrue(timers.isEmpty())
        assertFalse(ducker.restore(now = true))
    }

    @Test fun roundingOnTheHeadsetSideIsNotAUserChange() {
        for (start in 16..150) {
            val port = FakePort(start, 150, echo = true)
            val ducker = ducker(port)
            ducker.duck()
            advance(VolumeDucker.DUCK_MS)
            ducker.restore(now = false)
            advance(VolumeDucker.RESTORE_MS)
            assertEquals("从 $start 开始", start, port.sets.last())
        }
        assertTrue(moved.isEmpty())
        assertEquals(0, VolumeDucker.tolerance(15))
        assertEquals(0, VolumeDucker.tolerance(127))
        assertEquals(1, VolumeDucker.tolerance(150))
    }

    @Test fun aNewProcessRestoresWhatTheLastOneLeft() {
        val port = FakePort(60, 150)
        ducker(port).duck()
        advance(200)
        timers.clear() // 进程没了
        assertTrue(ducker(port).restore(now = true))
        assertEquals(60, port.volume)
    }

    @Test fun aNewProcessRestoresEvenIfTheLastStepWasNotSaved() {
        // 真机上遇到过：原来 56，存下的是 38，音量其实已经到了 33
        val port = FakePort(33, 150)
        port.ducked = Ducked(56, 38)
        assertTrue(ducker(port).restore(now = true))
        assertEquals(56, port.volume)
        assertTrue(moved.isEmpty())

        // 期间调到了压低范围以外，就是用户自己调的
        val changed = FakePort(90, 150)
        changed.ducked = Ducked(56, 38)
        assertFalse(ducker(changed).restore(now = true))
        assertEquals(90, changed.volume)
        assertNull(changed.ducked)
    }

    @Test fun neverTouchesTheSpeakerAndRestoresWhenTheHeadsetIsBack() {
        val port = FakePort(60, 150)
        val ducker = ducker(port)
        ducker.duck()
        advance(200)
        val headset = port.volume
        port.onHeadset = false
        port.volume = headset // 扬声器碰巧也是这个音量
        port.sets.clear()
        advance(VolumeDucker.DUCK_MS)
        assertFalse(ducker.restore(now = true))
        assertTrue(port.sets.isEmpty())

        port.onHeadset = true
        assertTrue(ducker.restore(now = true))
        assertEquals(60, port.volume)
        assertNull(port.ducked)
    }

    @Test fun leavesAVeryLowVolumeAlone() {
        val port = FakePort(1, 15)
        assertFalse(ducker(port).duck())
        assertTrue(port.sets.isEmpty())
        assertNull(port.ducked)
    }
}
