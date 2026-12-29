package com.yin.podsdroid

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.earPreferenceOf
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.PodPlacement
import com.yin.podsdroid.aap.PodPlacement.IN_CASE
import com.yin.podsdroid.aap.PodPlacement.IN_EAR
import com.yin.podsdroid.aap.PodPlacement.OUT_OF_EAR
import com.yin.podsdroid.aap.PodPlacement.UNKNOWN
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.react.MediaPort
import com.yin.podsdroid.react.MediaPort.Playback
import com.yin.podsdroid.react.Reactions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReactionsTest {
    private class FakeMedia(var playing: Boolean = true, var volume: Int = 12) : MediaPort {
        val calls = mutableListOf<String>()
        var restoredAtOnce = false
        private var saved: Pair<Int, Int>? = null
        var unavailable: Playback? = null
        var dispatch = true
        var onQuery: () -> Unit = {}
        override fun playback(): Playback {
            onQuery()
            return unavailable ?: if (playing) Playback.PLAYING else Playback.IDLE
        }
        override fun pause(): Boolean {
            if (!dispatch) return false
            calls += "pause"
            playing = false
            return true
        }
        override fun play(): Boolean {
            if (!dispatch) return false
            calls += "play"
            playing = true
            return true
        }
        override fun duck(): Boolean {
            val low = Reactions.duckedVolume(volume, 30)
            if (saved != null || low >= volume) return false
            saved = volume to low
            volume = low
            calls += "duck"
            return true
        }
        override fun restore(now: Boolean): Boolean {
            restoredAtOnce = now
            val (original, low) = saved ?: return false
            saved = null
            if (volume != low) return false
            volume = original
            calls += "restore"
            return true
        }
    }

    private var now = 0L
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val media = FakeMedia()
    private val events = mutableListOf<Pair<Event, Int?>>()
    private val reactions = Reactions(media, { now }, { ms, block ->
        val timer = (now + ms) to block
        timers += timer
        val cancel: () -> Unit = { timers -= timer }
        cancel
    }, record = { event, count -> events += event to count })

    private fun advance(ms: Long) {
        now += ms
        timers.filter { it.first <= now }.forEach { timers -= it; it.second() }
    }

    private fun ear(a: PodPlacement, b: PodPlacement, enabled: Boolean = true) =
        reactions.onEar(AapMessage.EarDetection(a, b), enabled)

    @Test fun singleBudTransitionsWorkAndQueuedRoundTripIsReportedWithoutLateMediaKeys() = runTest {
        val states = MutableStateFlow(AapState(connection = AapConnection.Connected("test", "test")))
        fun report(primary: PodPlacement, secondary: PodPlacement) {
            states.value = states.value.reported(AapMessage.EarDetection(primary, secondary))
        }
        backgroundScope.launch { reactions.watchEar(states) }
        report(IN_EAR, IN_CASE)
        yield()
        report(OUT_OF_EAR, IN_CASE)
        yield()
        report(IN_EAR, IN_CASE)
        yield()
        assertEquals(listOf("pause", "play"), media.calls)
        // 模拟读线程连续收到三次变化，期间媒体线程没有运行。重复包不计入变化。
        report(IN_EAR, UNKNOWN)
        report(OUT_OF_EAR, UNKNOWN)
        report(OUT_OF_EAR, UNKNOWN)
        report(IN_EAR, UNKNOWN)
        yield()
        assertEquals(listOf(Event.EAR_PAUSE to 0, Event.EAR_RESUME to 1, Event.EAR_COALESCED to 2), events)
        assertEquals(listOf("pause", "play"), media.calls)
        report(OUT_OF_EAR, UNKNOWN)
        yield()
        assertEquals(listOf("pause", "play", "pause"), media.calls)
        // 同一副耳机重新连接，断开的中间状态也可能被合并。
        states.value = AapState()
        states.value = AapState(connection = AapConnection.Connected("test", "test"))
        report(IN_EAR, UNKNOWN)
        yield()
        assertEquals(listOf("pause", "play", "pause"), media.calls)
    }

    @Test fun newerEarReportDuringAudioQuerySupersedesTheKeyButKeepsTheBaseline() = runTest {
        val inside = AapMessage.EarDetection(IN_EAR, UNKNOWN)
        val outside = AapMessage.EarDetection(OUT_OF_EAR, UNKNOWN)
        val states = MutableStateFlow(AapState(connection = AapConnection.Connected("test", "test")).reported(inside))
        backgroundScope.launch { reactions.watchEar(states) }
        yield()
        media.onQuery = { states.value = states.value.reported(inside) }
        states.value = states.value.reported(outside)
        yield()
        assertTrue(media.calls.isEmpty())
        assertEquals(Event.EAR_SUPERSEDED, events.single().first)
        media.onQuery = { states.value = states.value.reported(AapMessage.EarDetection(IN_CASE, UNKNOWN)) }
        states.value = states.value.reported(outside)
        yield()
        assertEquals(listOf("pause"), media.calls)
    }

    @Test fun skippedAndFailedPausesAreDistinguishableAndCannotStartPlayback() {
        ear(IN_EAR, UNKNOWN)
        ear(OUT_OF_EAR, UNKNOWN, enabled = false)
        for (reason in listOf(Playback.IDLE, Playback.NO_BLUETOOTH, Playback.UNKNOWN)) {
            media.unavailable = reason
            ear(IN_EAR, UNKNOWN)
            ear(OUT_OF_EAR, UNKNOWN)
        }
        media.unavailable = null
        ear(IN_EAR, UNKNOWN)
        media.dispatch = false
        ear(OUT_OF_EAR, UNKNOWN)
        media.dispatch = true
        media.playing = false
        ear(IN_EAR, UNKNOWN)
        assertTrue(media.calls.isEmpty())
        assertEquals(listOf(Event.EAR_DISABLED, Event.EAR_NO_PLAYBACK, Event.EAR_NO_BLUETOOTH,
            Event.EAR_CHECK_FAILED, Event.EAR_PAUSE_FAILED), events.map { it.first })
    }

    @Test fun resumeNeedsBluetoothAndASuccessfulKeyDispatch() {
        ear(IN_EAR, UNKNOWN)
        ear(OUT_OF_EAR, UNKNOWN)
        media.unavailable = Playback.NO_BLUETOOTH
        ear(IN_EAR, UNKNOWN)
        media.unavailable = null
        media.playing = true
        ear(OUT_OF_EAR, UNKNOWN)
        media.dispatch = false
        ear(IN_EAR, UNKNOWN)
        assertEquals(listOf("pause", "pause"), media.calls)
        assertEquals(listOf(Event.EAR_PAUSE, Event.EAR_PAUSE, Event.EAR_RESUME_FAILED), events.map { it.first })
    }

    @Test fun savedOffPreventsPauseUntilARealReportOverridesIt() {
        val id = Aap.Ctl.EAR_DETECTION
        val on = AapMessage.Control(id, 1, 0)
        val disabled = AapState().reported(on).withEarPreference(false)
        assertFalse(disabled.earEnabled)
        assertFalse(id in disabled.controls)
        val saved = Prefs.encodeControls(mapOf(id to (2 to 0)))
        val restored = AapState(earPreference = earPreferenceOf(Prefs.decodeControls(saved)))
        assertFalse(restored.earEnabled)
        assertTrue(AapState().earEnabled)
        ear(IN_EAR, IN_EAR, restored.earEnabled)
        ear(IN_EAR, OUT_OF_EAR, restored.earEnabled)
        assertTrue(media.calls.isEmpty())
        val enabled = restored.reported(on)
        ear(IN_EAR, IN_EAR, enabled.earEnabled)
        ear(IN_EAR, OUT_OF_EAR, enabled.earEnabled)
        assertEquals(listOf("pause"), media.calls)
        assertFalse(enabled.reported(on.copy(value = 2)).earEnabled)
    }

    @Test fun disablingWhilePausedClearsResumeEvenWithoutAnEarEvent() {
        ear(IN_EAR, IN_EAR)
        ear(IN_EAR, OUT_OF_EAR)
        ear(IN_EAR, OUT_OF_EAR, enabled = false)
        ear(IN_EAR, IN_EAR)
        assertEquals(listOf("pause"), media.calls)
    }

    @Test fun removingOnePausesAndPuttingItBackResumes() {
        ear(IN_EAR, IN_EAR)
        assertTrue(media.calls.isEmpty()) // 刚连上的第一次读数不算摘下
        ear(IN_EAR, OUT_OF_EAR)
        ear(IN_EAR, IN_EAR)
        assertEquals(listOf("pause", "play"), media.calls)
    }

    @Test fun onlyResumesWhatItPaused() {
        media.playing = false
        ear(IN_EAR, IN_EAR)
        ear(OUT_OF_EAR, IN_EAR)
        ear(IN_EAR, IN_EAR)
        assertTrue(media.calls.isEmpty())
    }

    @Test fun doesNotResumeAfterALongBreakOrWhenAlreadyPlaying() {
        ear(IN_EAR, IN_EAR)
        ear(IN_EAR, IN_CASE)
        advance(Reactions.RESUME_WINDOW_MS + 1)
        ear(IN_EAR, IN_EAR)
        assertEquals(listOf("pause"), media.calls)

        media.playing = true
        ear(IN_EAR, OUT_OF_EAR)
        media.playing = true // 用户自己又播起来了
        ear(IN_EAR, IN_EAR)
        assertEquals(listOf("pause", "pause"), media.calls)
    }

    @Test fun takingBothOutPausesOnceAndOneBackResumes() {
        ear(IN_EAR, IN_EAR)
        ear(OUT_OF_EAR, IN_EAR)
        ear(OUT_OF_EAR, OUT_OF_EAR)
        ear(OUT_OF_EAR, IN_EAR)
        assertEquals(listOf("pause", "play"), media.calls)
    }

    @Test fun earReactionFollowsTheSwitchAndForgetsOnDisconnect() {
        ear(IN_EAR, IN_EAR, enabled = false)
        ear(IN_EAR, OUT_OF_EAR, enabled = false)
        assertTrue(media.calls.isEmpty())

        ear(IN_EAR, IN_EAR)
        ear(IN_EAR, OUT_OF_EAR)
        reactions.onEar(null, true)
        ear(IN_EAR, IN_EAR) // 重新连上后的第一次读数：不接着播上一次连接里暂停的
        assertEquals(listOf("pause"), media.calls)
    }

    @Test fun conversationDucksAndRestores() {
        reactions.onConversation(1, true)
        reactions.onConversation(2, true)
        assertEquals(4, media.volume)
        reactions.onConversation(3, true)
        reactions.onConversation(5, true) // 停顿后接着说，不是结束
        assertEquals(4, media.volume)
        reactions.onConversation(8, true)
        reactions.onConversation(9, true)
        assertEquals(12, media.volume)
        assertFalse(media.restoredAtOnce)
        assertEquals(listOf("duck", "restore"), media.calls)
    }

    @Test fun conversationEndsByTimerWhenTheTerminalNeverArrives() {
        reactions.onConversation(1, true)
        reactions.onConversation(3, true)
        advance(Reactions.TALK_HOLD_MS - 1)
        reactions.onConversation(5, true) // 取消短闹钟
        advance(Reactions.TALK_HOLD_MS)
        assertEquals(4, media.volume)
        reactions.onConversation(4, true)
        advance(Reactions.TALK_HOLD_MS)
        assertEquals(12, media.volume)
        assertTrue(timers.isEmpty())
    }

    @Test fun conversationRespectsSwitchPlaybackAndManualVolume() {
        reactions.onConversation(1, false)
        assertEquals(12, media.volume)

        media.playing = false
        reactions.onConversation(1, true)
        assertEquals(12, media.volume)
        reactions.onConversation(9, true)

        media.playing = true
        reactions.onConversation(1, true)
        media.volume = 7 // 说话期间用户自己调了音量
        reactions.onConversation(9, true)
        assertEquals(7, media.volume)
    }

    @Test fun disconnectRestoresVolume() {
        ear(IN_EAR, IN_EAR)
        reactions.onConversation(2, true)
        reactions.reset()
        assertEquals(12, media.volume)
        assertTrue(media.restoredAtOnce) // 断开后音量归扬声器管，不能再渐变
        assertTrue(timers.isEmpty())
        // 断开后迟到的结束包不再有任何动作
        reactions.onConversation(9, true)
        assertEquals(listOf("duck", "restore"), media.calls)
    }

    @Test fun duckedVolumeIsAThirdWithinARange() {
        fun ducked(max: Int, vararg current: Int) = current.map { Reactions.duckedVolume(it, max) }
        assertEquals(listOf(15, 15, 20, 25, 30), ducked(150, 36, 45, 60, 74, 90))
        assertEquals(listOf(30, 30), ducked(150, 120, 150)) // 上限
        assertEquals(listOf(15, 15), ducked(150, 20, 16)) // 下限
        assertEquals(listOf(15, 10, 1, 0), ducked(150, 15, 10, 1, 0)) // 本来就够小，不动
        assertEquals(listOf(0, 1, 2, 2, 2, 3, 3, 3), ducked(15, 0, 1, 2, 3, 7, 8, 12, 15))
        assertEquals(listOf(1, 1), ducked(2, 1, 2))
    }

    @Test fun sleepNeedsARepeatedReportWhileWorn() {
        reactions.onSleep(true) // 没戴着
        ear(IN_EAR, IN_EAR)
        reactions.onSleep(true)
        advance(Reactions.SLEEP_CONFIRM_MS - 1)
        reactions.onSleep(true) // 隔得太近
        assertTrue(media.calls.isEmpty())
        advance(1)
        reactions.onSleep(true)
        assertEquals(listOf("pause"), media.calls)

        // 睡着暂停的，戴回耳机不接着播
        ear(IN_EAR, OUT_OF_EAR)
        ear(IN_EAR, IN_EAR)
        assertEquals(listOf("pause"), media.calls)
    }

    @Test fun sleepReportsExpireAndCoolDown() {
        ear(IN_EAR, IN_EAR)
        reactions.onSleep(true)
        advance(Reactions.SLEEP_WINDOW_MS + 1)
        reactions.onSleep(true) // 上一次已经过期，重新算
        assertTrue(media.calls.isEmpty())
        advance(Reactions.SLEEP_CONFIRM_MS)
        reactions.onSleep(true)
        assertEquals(listOf("pause"), media.calls)

        media.playing = true
        reactions.onSleep(true)
        advance(Reactions.SLEEP_CONFIRM_MS)
        reactions.onSleep(true) // 冷却期内
        assertEquals(listOf("pause"), media.calls)
        assertFalse(!media.playing)

        reactions.onSleep(false)
    }
}
