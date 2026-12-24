package com.yin.podsdroid.react

import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.PodPlacement
import com.yin.podsdroid.feedback.Diagnostics.Event

/** 手机上的媒体播放。真实实现见 [MediaControl]，测试里换成假的 */
interface MediaPort {
    /** 此刻有声音正在往蓝牙耳机里播 */
    fun isPlaying(): Boolean
    fun pause()
    fun play()
    /** 渐渐压低媒体音量；已经压低过、或者音量本来就很小时什么也不做。返回是否真的压低了 */
    fun duck(): Boolean
    /**
     * 把 [duck] 压低的音量渐渐还原；期间用户自己调过音量就不动。返回是否真的还原了。
     * @param now 不渐变，一步还原：耳机断开后音量就归扬声器管了，等不得
     */
    fun restore(now: Boolean = false): Boolean
}

/** 过一段时间后执行一次；返回的函数用来取消 */
typealias Scheduler = (delayMs: Long, block: () -> Unit) -> () -> Unit

/**
 * 耳机只负责「发现」：摘下来了、佩戴者开口说话了、睡着了。暂停、续播、压低音量要手机来做，
 * iPhone 上是系统做的，这里由 App 代劳。三项各自跟着耳机里对应的开关走。
 * 所有方法都要在同一个线程调用。
 */
class Reactions(
    private val media: MediaPort,
    private val now: () -> Long,
    private val schedule: Scheduler,
    private val record: (Event, Int?) -> Unit = { _, _ -> },
    private val log: (String) -> Unit = {},
) {
    // ───────── 摘下暂停、戴回续播 ─────────

    /** 上一次有几只在耳朵里；刚连上还没有读数时为 null */
    private var worn: Int? = null
    /** 是我们暂停的、还没续播：暂停的时间 */
    private var pausedAt: Long? = null

    /** @param ear 耳机报的入耳状态；断开时传 null */
    fun onEar(ear: AapMessage.EarDetection?, enabled: Boolean) {
        val count = ear?.let { listOf(it.primary, it.secondary).count { p -> p == PodPlacement.IN_EAR } }
        val before = worn
        worn = count
        if (count == null) {
            pausedAt = null
            return
        }
        if (before == null || count == before) return
        if (!enabled) {
            pausedAt = null
            return
        }
        if (count < before) {
            if (!media.isPlaying()) return
            media.pause()
            pausedAt = now()
            record(Event.EAR_PAUSE, count)
            log("摘下耳机：暂停播放")
        } else {
            val at = pausedAt ?: return
            pausedAt = null
            // 只接着播我们自己暂停的；期间用户已经自己播起来了，或者隔得太久，就不管
            if (now() - at > RESUME_WINDOW_MS || media.isPlaying()) return
            media.play()
            record(Event.EAR_RESUME, count)
            log("戴回耳机：继续播放")
        }
    }

    // ───────── 对话感知：说话时压低音量 ─────────

    private var talking = false
    private var cancelFuse: (() -> Unit)? = null

    /**
     * 状态字节：1、2 是开口说话；6、8、9 是对话结束；5 是停顿后又接着说。
     * 其余的（3、4、7、0x0B…）是「可能要结束了」：只戴一只耳机时结束的那两个包不会来，
     * 所以这时先定一个短的闹钟，到点没有新的动静就当作结束。
     */
    fun onConversation(status: Int, enabled: Boolean) {
        when (status) {
            1, 2 -> {
                if (!enabled) return
                if (!talking) {
                    talking = true
                    record(Event.TALK_START, status)
                    if (media.isPlaying() && media.duck()) {
                        record(Event.TALK_DUCK, null)
                        log("对话感知：压低媒体音量")
                    }
                }
                arm(TALK_STALE_MS)
            }
            5 -> if (talking) arm(TALK_STALE_MS)
            6, 8, 9 -> if (talking) endTalk(Event.TALK_END, status)
            else -> if (talking) arm(TALK_HOLD_MS)
        }
    }

    private fun arm(delayMs: Long) {
        cancelFuse?.invoke()
        cancelFuse = schedule(delayMs) {
            cancelFuse = null
            if (talking) endTalk(Event.TALK_TIMEOUT, null)
        }
    }

    private fun endTalk(event: Event, value: Int?, now: Boolean = false) {
        talking = false
        cancelFuse?.invoke()
        cancelFuse = null
        record(event, value)
        if (media.restore(now)) {
            record(Event.TALK_RESTORE, null)
            log("对话结束：还原媒体音量")
        }
    }

    // ───────── 入睡时暂停 ─────────

    private val sleepReports = ArrayDeque<Long>()
    private var sleepPausedAt: Long? = null

    /**
     * 耳机坐着不动时也会报一次「睡着了」，所以要等它在 10 分钟内再报一次、并且两次至少隔 2 分钟才暂停。
     * 暂停过以后 5 分钟内不再处理。
     */
    fun onSleep(enabled: Boolean) {
        if (!enabled || (worn ?: 0) == 0) {
            sleepReports.clear()
            return
        }
        val t = now()
        sleepPausedAt?.let { if (t - it < SLEEP_COOLDOWN_MS) return }
        sleepReports.addLast(t)
        while (t - sleepReports.first() > SLEEP_WINDOW_MS) sleepReports.removeFirst()
        record(Event.SLEEP_REPORT, sleepReports.size)
        if (sleepReports.size < 2 || t - sleepReports.first() < SLEEP_CONFIRM_MS) return
        sleepReports.clear()
        if (!media.isPlaying()) return
        media.pause()
        sleepPausedAt = t
        // 睡着了暂停的，醒来戴回耳机不该自己接着播
        pausedAt = null
        record(Event.SLEEP_PAUSE, null)
        log("检测到入睡：暂停播放")
    }

    /** 耳机断开：压低的音量还回去，没做完的事都作废 */
    fun reset() {
        onEar(null, false)
        sleepReports.clear()
        if (talking) endTalk(Event.TALK_END, null, now = true) else media.restore(now = true)
    }

    companion object {
        const val RESUME_WINDOW_MS = 10 * 60_000L
        const val TALK_HOLD_MS = 8_000L
        const val TALK_STALE_MS = 3 * 60_000L
        const val SLEEP_CONFIRM_MS = 2 * 60_000L
        const val SLEEP_WINDOW_MS = 10 * 60_000L
        const val SLEEP_COOLDOWN_MS = 5 * 60_000L

        /**
         * 说话时的媒体音量：原来的三分之一，但限制在最大音量的 1/10 到 1/5 之间（150 档是 15 到 30，15 档是 2 到 3）。
         * 只按比例的话，原来开得很大时压完还是很响，听不清对方说话；原来就小时又会几乎没声。
         * 下限试过 1/15，实际听着太小。本来就不高于下限的不动。至少留 1 格：静音了有的播放器会停。
         */
        fun duckedVolume(current: Int, max: Int): Int {
            val low = maxOf(1, (max + 5) / 10)
            val high = maxOf(low, (max + 2) / 5)
            return minOf(current, ((current + 1) / 3).coerceIn(low, high))
        }
    }
}
