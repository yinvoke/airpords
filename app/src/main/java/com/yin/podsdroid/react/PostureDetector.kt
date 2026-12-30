package com.yin.podsdroid.react

import com.yin.podsdroid.PostureAngles
import com.yin.podsdroid.PostureStats
import com.yin.podsdroid.aap.MotionSample
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class PosturePhase {
    OFF, CHECKING, READY, LEVEL, BOW, LEFT, TRACKING, NO_DATA, RETRY;
    val calibrating get() = this == LEVEL || this == BOW || this == LEFT
}

data class PostureLive(
    val phase: PosturePhase = PosturePhase.OFF,
    val downDegrees: Int = 0,
    /** 校准中只表示幅度，校准后向左为正、向右为负。 */
    val tiltDegrees: Int = 0,
    /** 当前校准步骤的进度，取自有效采样，耳机没报数据时不倒计时。 */
    val progress: Int = 0,
    /** 仅用于调度后台传感器，不在页面上显示采样状态。 */
    val sampling: Boolean = false,
) {
    val calibrating get() = phase.calibrating
    val needsFastMotion get() = phase == PosturePhase.CHECKING || calibrating
    val preparing get() = needsFastMotion || phase == PosturePhase.READY
    val active get() = preparing || phase == PosturePhase.TRACKING
}

/**
 * 以平视时的重力为零点。用低头和向左歪头确定两个方向的正负，
 * 这样换左右主耳或没有 H2H 校正的机型都不用猜正负。静止时角度不会自动回零。
 */
internal class PostureDetector {
    var live = PostureLive(PosturePhase.LEVEL)
        private set
    private var lastUs = -1L
    private var windowStart = -1L
    private var sum = Vec.ZERO
    private var axis: Vec? = null
    private lateinit var level: Vec
    private lateinit var side: Vec
    private lateinit var forward: Vec
    private var down = false
    private var tiltSide = 0

    /** 只保存校准坐标系和耳机声明的方向，不保存试读、姿态样本或监测进度。 */
    fun calibration(): String {
        check(live.phase == PosturePhase.TRACKING)
        return listOf(level, forward, side, checkNotNull(axis)).joinToString(",") { "${it.x},${it.y},${it.z}" }
    }

    /** 耳机重新开始上报时，时间戳可能延续也可能归零。保留校准，丢弃上次的半秒样本。 */
    fun beginWindow() {
        lastUs = -1L
        resetWindow()
    }

    /** 每秒结算一次，校准、信号中断和剧烈运动都不计时。 */
    fun add(sample: MotionSample): PostureStats? {
        val now = sample.atUs
        if (now == lastUs) return null
        if (now - lastUs !in 1..MAX_GAP_US) resetWindow()
        lastUs = now
        val g = Vec(sample.gravity)
        val ears = Vec(sample.ears)
        if (axis?.let { it.dot(ears) < 0.9f } == true) {
            live = PostureLive(PosturePhase.RETRY)
            return null
        }
        axis = ears
        val rate = Vec(sample.rate).length
        if (g.length !in GRAVITY_RANGE || rate !in 0f..1.4f) {
            resetWindow()
            return null
        }
        val unit = g.normal()
        if (live.phase == PosturePhase.BOW || live.phase == PosturePhase.LEFT) {
            // 还没确定哪一面是低头，跟随用户做出的幅度。侧倾时提示摆正。
            val pitch = abs(atan2(unit.dot(forward), unit.dot(level))) * DEGREES
            val roll = abs(asin(unit.dot(side).coerceIn(-1f, 1f))) * DEGREES
            live = live.copy(downDegrees = pitch.roundToInt(), tiltDegrees = roll.roundToInt())
        }
        if (live.calibrating && rate > 0.25f) {
            resetWindow()
            return null
        }
        if (windowStart < 0 || (live.phase != PosturePhase.TRACKING && unit.dot(sum.normal()) < 0.998f)) {
            windowStart = now
            sum = Vec.ZERO
        }
        sum += unit
        val elapsed = now - windowStart
        when (live.phase) {
            PosturePhase.LEVEL -> {
                if (elapsed < LEVEL_US) {
                    live = live.copy(progress = (elapsed * 100 / LEVEL_US).toInt())
                    return null
                }
                level = sum.normal()
                val lateral = ears - level * ears.dot(level)
                if (lateral.length < 0.65f) {
                    resetWindow()
                    return null
                }
                side = lateral.normal()
                forward = side.cross(level)
                live = PostureLive(PosturePhase.BOW)
                resetWindow()
            }
            PosturePhase.BOW, PosturePhase.LEFT -> {
                val pose = sum.normal()
                val bow = live.phase == PosturePhase.BOW
                val projection = pose.dot(if (bow) forward else side)
                val other = pose.dot(if (bow) side else forward)
                // 低头约 12°、侧倾约 10° 即可。只接受主方向清晰的动作。
                val minimum = if (bow) 0.21f else 0.17f
                if (abs(projection) < minimum || abs(other) >= abs(projection) || pose.dot(level) <= 0.4f) {
                    resetWindow()
                    return null
                }
                if (elapsed < HOLD_US) {
                    live = live.copy(progress = (elapsed * 100 / HOLD_US).toInt())
                    return null
                }
                if (bow) {
                    if (projection < 0) forward *= -1f
                    live = PostureLive(PosturePhase.LEFT)
                } else {
                    if (projection < 0) side *= -1f
                    live = PostureLive(PosturePhase.TRACKING)
                }
                resetWindow()
            }
            PosturePhase.TRACKING -> if (elapsed >= 1_000_000) {
                val mean = sum.normal()
                windowStart += 1_000_000
                sum = Vec.ZERO
                return measure(mean)
            }
            else -> Unit
        }
        return null
    }

    private fun resetWindow() {
        if (live.progress > 0) live = live.copy(progress = 0)
        windowStart = -1L
        down = false
        tiltSide = 0
    }

    private fun measure(g: Vec): PostureStats {
        val pitch = atan2(g.dot(forward), g.dot(level)) * DEGREES
        val roll = asin(g.dot(side).coerceIn(-1f, 1f)) * DEGREES
        live = PostureLive(PosturePhase.TRACKING, pitch.coerceIn(0f, 90f).roundToInt(), roll.roundToInt())
        // 同一窗口内保留 5° 回差。卧倒时俯仰不可靠，换侧后重新判断是否达到门槛。
        down = pitch <= 80f && pitch >= (if (down) DOWN - 5 else DOWN)
        val side = if (roll > 0) 1 else -1
        tiltSide = if (abs(roll) >= (if (side == tiltSide) TILT - 5 else TILT)) side else 0
        return PostureStats(
            trackedSec = 1,
            downSec = if (down) 1 else 0,
            tiltSec = if (tiltSide != 0) 1 else 0,
            angles = PostureAngles(
                seconds = 1,
                leftSec = if (tiltSide > 0) 1 else 0,
                rightSec = if (tiltSide < 0) 1 else 0,
                downSum = live.downDegrees,
                tiltSum = live.tiltDegrees,
            ),
        )
    }

    private data class Vec(val x: Float, val y: Float, val z: Float) {
        constructor(v: FloatArray) : this(v[0], v[1], v[2])
        val length get() = sqrt(dot(this))
        fun normal() = this * (1f / length.coerceAtLeast(0.0001f))
        fun dot(b: Vec) = x * b.x + y * b.y + z * b.z
        fun cross(b: Vec) = Vec(y * b.z - z * b.y, z * b.x - x * b.z, x * b.y - y * b.x)
        operator fun plus(b: Vec) = Vec(x + b.x, y + b.y, z + b.z)
        operator fun minus(b: Vec) = Vec(x - b.x, y - b.y, z - b.z)
        operator fun times(k: Float) = Vec(x * k, y * k, z * k)
        companion object { val ZERO = Vec(0f, 0f, 0f) }
    }

    companion object {
        /** 恢复时仍会用首个样本校验两耳连线，耳机坐标系改变后不能沿用旧方向。 */
        fun restore(saved: String?): PostureDetector? {
            val values = saved?.split(',')?.takeIf { it.size == 12 }
                ?.map { it.toFloatOrNull() ?: return null } ?: return null
            val axes = values.chunked(3).map { Vec(it[0], it[1], it[2]) }
            if (axes.any { it.length !in 0.99f..1.01f }) return null
            val (level, forward, side, axis) = axes
            if (abs(level.cross(forward).dot(side)) < 0.99f || abs(axis.dot(side)) < 0.64f) return null
            return PostureDetector().also {
                it.level = level
                it.forward = forward
                it.side = side
                it.axis = axis
                it.live = PostureLive(PosturePhase.TRACKING)
            }
        }

        const val MAX_GAP_US = 750_000L
        private val GRAVITY_RANGE = 0.8f..1.2f

        /** 试读时检查重力和角速度，不要求用户提前平视或静止。 */
        fun usable(sample: MotionSample) =
            Vec(sample.gravity).length in GRAVITY_RANGE && sample.rate.all { it.isFinite() }

        const val DOWN = 25
        const val TILT = 15
        const val MINUTES = 10
        const val LEVEL_SEC = 3
        private const val LEVEL_US = LEVEL_SEC * 1_000_000L
        private const val HOLD_US = 800_000L
        private const val DEGREES = 57.29578f
    }
}
