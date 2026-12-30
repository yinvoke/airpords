package com.yin.podsdroid.react

import kotlin.math.abs
import kotlin.math.roundToInt

/** 压低前的音量，和我们最后一次设的音量 */
data class Ducked(val original: Int, val last: Int)

/** 系统的媒体音量。真实实现见 [MediaControl]，测试里换成假的 */
interface VolumePort {
    var volume: Int
    val max: Int
    /** 声音走的是蓝牙耳机。每种输出的音量是分开的，断开后读到和改到的都是扬声器的 */
    val onHeadset: Boolean
    /** 压低期间一直记着，还原完才清掉。要存在本机：进程中途被杀的话，下次启动还能还原 */
    var ducked: Ducked?
}

/**
 * 渐变地压低和还原媒体音量。时长固定，每部手机的音量档数不同（15 档到 150 档）也一样快。
 * 每一步之前都核对音量还是不是我们上次设的：不是就说明用户自己调过，立刻停下，以他的为准。
 * @param onMoved 发现音量被别人改过，参数是差了几档
 */
class VolumeDucker(
    private val port: VolumePort,
    private val schedule: Scheduler,
    private val onMoved: (Int) -> Unit = {},
) {
    private var cancelStep: (() -> Unit)? = null
    /** 记录里的音量是这次启动后我们自己设的；上次启动留下的可能少记了最后一步 */
    private var fresh = false

    /** 返回是否真的开始压低；还原到一半时又开口，就从当前音量接着压 */
    fun duck(): Boolean {
        stop()
        if (!port.onHeadset) return false
        val held = held()
        val original = held?.original ?: port.volume
        val from = held?.last ?: original
        val low = Reactions.duckedVolume(original, port.max)
        if (low >= from) return false
        if (held == null) {
            port.ducked = Ducked(original, original)
            fresh = true
        }
        fade(from, low, DUCK_MS)
        return true
    }

    /** @param now 不渐变，一步还原。返回是否真的开始还原 */
    fun restore(now: Boolean): Boolean {
        stop()
        val held = held() ?: return false
        fade(held.last, held.original, if (now) 0 else RESTORE_MS)
        return true
    }

    private fun stop() {
        cancelStep?.invoke()
        cancelStep = null
    }

    /** 音量还是我们设的那个才返回记录，否则作废。耳机不在时先留着记录，等它回来再还原 */
    private fun held(): Ducked? {
        val held = port.ducked ?: return null
        if (!port.onHeadset) return null
        val volume = port.volume
        if (!fresh) {
            fresh = true
            // 渐变途中被杀时，最后一步可能改了音量却没来得及写进文件：只要还在压低的范围里，就算是我们设的
            if (volume in Reactions.duckedVolume(held.original, port.max)..held.original)
                return held.copy(last = volume).also { port.ducked = it }
        }
        val moved = volume - held.last
        if (abs(moved) <= tolerance(port.max)) return held
        port.ducked = null
        onMoved(moved)
        return null
    }

    private fun fade(from: Int, to: Int, durationMs: Long) {
        val steps = maxOf(1, (durationMs / STEP_MS).toInt())
        fun step(i: Int) {
            cancelStep = null
            val held = held() ?: return
            val next = from + ((to - from) * i / steps.toFloat()).roundToInt()
            if (next != held.last) {
                // 先记再改：改完还没来得及记就被杀的话，音量就还不回去了
                port.ducked = held.copy(last = next)
                port.volume = next
            }
            if (i < steps) cancelStep = schedule(STEP_MS) { step(i + 1) }
            else if (to == held.original) port.ducked = null
        }
        step(1)
    }

    companion object {
        const val STEP_MS = 50L
        const val DUCK_MS = 400L
        const val RESTORE_MS = 800L
        /** 蓝牙绝对音量只有 0–127 */
        private const val BLUETOOTH_MAX = 127

        /** 手机音量比蓝牙的 128 级还细时，耳机把音量报回来会差一档，不能当成用户调过 */
        fun tolerance(max: Int): Int = if (max <= BLUETOOTH_MAX) 0 else max / (2 * BLUETOOTH_MAX) + 1
    }
}
