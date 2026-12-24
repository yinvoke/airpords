package com.yin.podsdroid.react

import kotlin.math.abs

enum class HeadGesture { NOD, SHAKE }

/**
 * 从头部转动的速度里认出点头和摇头：朝同一个方向来回各两次（低、抬、低、抬，或者左、右、左、右）才算。
 * 低头看一眼手机、转头看一眼旁边，都只有一个来回，不会当成手势。
 *
 * 来电响铃时耳机每秒只报约 5 次，一次摆动只落到一两个采样，所以不做平滑，
 * 只看每次采样的方向和快慢，采样快慢都能用。
 */
class GestureDetector {
    private class Axis {
        var swings = 0
        private var sign = 0
        private var startedAt = 0L
        private var lastAt = 0L

        /** @return 来回够次数了 */
        fun add(atMs: Long, rate: Float, other: Float): Boolean {
            if (swings > 0 && atMs - lastAt !in 0..MAX_GAP_MS) swings = 0
            // 斜着动、或者动得很慢的不算
            if (abs(rate) < MIN_RATE || abs(rate) < abs(other) * DOMINANCE) return false
            val s = if (rate > 0) 1 else -1
            if (swings == 0 || s != sign) {
                swings++
                sign = s
                startedAt = atMs
            } else if (atMs - startedAt > MAX_SWING_MS) {
                // 一直朝一个方向转：是在转头看东西
                swings = 1
            }
            lastAt = atMs
            return swings >= NEED
        }
    }

    private val nod = Axis()
    private val shake = Axis()
    private var foundAt: Long? = null

    /**
     * @param nodRate 点头方向的转动速度，@param turnRate 摇头方向的，单位弧度每秒
     * @return 刚好在这次采样认出来的手势。认出以后歇半秒再从头数，免得同一次动作的尾巴算进下一次
     */
    fun add(atMs: Long, nodRate: Float, turnRate: Float): HeadGesture? {
        foundAt?.let { if (atMs - it in 0..REST_MS) return null }
        val found = when {
            nod.add(atMs, nodRate, turnRate) -> HeadGesture.NOD
            shake.add(atMs, turnRate, nodRate) -> HeadGesture.SHAKE
            else -> return null
        }
        reset()
        foundAt = atMs
        return found
    }

    fun reset() {
        nod.swings = 0
        shake.swings = 0
        foundAt = null
    }

    private companion object {
        const val NEED = 4
        /** 弧度每秒，约 50 度每秒。慢慢转头、走路时的晃动都到不了 */
        const val MIN_RATE = 0.9f
        /** 主要方向至少是另一个方向的这么多倍 */
        const val DOMINANCE = 1.3f
        /** 两次摆动之间最多隔多久 */
        const val MAX_GAP_MS = 600L
        const val MAX_SWING_MS = 700L
        const val REST_MS = 500L
    }
}
