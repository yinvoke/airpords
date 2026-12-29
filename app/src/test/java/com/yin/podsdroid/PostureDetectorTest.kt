package com.yin.podsdroid

import com.yin.podsdroid.aap.MotionSample
import com.yin.podsdroid.react.PostureDetector
import com.yin.podsdroid.react.PosturePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PostureDetectorTest {
    private val detector = PostureDetector()
    private var now = 0L
    private var sign = 1
    private val ears = floatArrayOf(0f, 0f, 1f)

    // 模拟耳机斜戴 35°，左右耳点头方向相反。每秒 25 个真实间隔的合成采样。
    private fun sample(down: Int, tilt: Int = 0, rate: Float = 0f, axis: FloatArray = ears): PostureStats? {
        val a = Math.toRadians(35.0 + sign * down)
        val b = Math.toRadians(tilt.toDouble())
        val g = floatArrayOf((sin(a) * cos(b)).toFloat(), (cos(a) * cos(b)).toFloat(), sin(b).toFloat())
        now += 40_000
        return detector.add(MotionSample(now, floatArrayOf(0f, 0f, rate), g, axis))
    }

    private fun hold(seconds: Int, down: Int, tilt: Int = 0): PostureStats {
        var total = PostureStats()
        repeat(25 * seconds) { sample(down, tilt)?.let { total += it } }
        return total
    }

    private fun calibrate() {
        repeat(76) { assertNull(sample(0)) }
        assertEquals(PosturePhase.BOW, detector.live.phase)
        repeat(21) { assertNull(sample(18)) }
        assertEquals(PosturePhase.TRACKING, detector.live.phase)
        sample(0)
    }

    @Test fun calibrationRequiresSteadyLevelThenForwardBend() {
        hold(2, 0)
        assertEquals(65, detector.live.progress)
        sample(0, rate = 1f)
        assertEquals(0, detector.live.progress)
        hold(2, 0)
        assertEquals(PosturePhase.LEVEL, detector.live.phase)
        hold(2, 0)
        hold(1, 3, 23)
        assertEquals(PosturePhase.BOW, detector.live.phase)
        assertEquals(0, detector.live.progress)
        repeat(11) { sample(30) }
        assertEquals(50, detector.live.progress)
        assertEquals(30, detector.live.downDegrees)
        hold(1, 30)
        assertEquals(PosturePhase.TRACKING, detector.live.phase)
        assertEquals(0, detector.live.progress)
    }

    @Test fun mirroredEarAndUpwardGaze() {
        sign = -1
        calibrate()
        assertEquals(PostureStats(trackedSec = 4), hold(4, -38))
        assertEquals(PostureStats(4, 4, 0), hold(4, 31))
        assertEquals(31, detector.live.downDegrees)
        assertEquals(PostureStats(4, 0, 4), hold(4, 0, -21))
        assertEquals(21, detector.live.tiltDegrees)
    }

    @Test fun holdsBothAxesAndNotifiesJustOnceUntilUpright() {
        calibrate()
        assertEquals(PostureStats(599, 599, 599), hold(599, 32, 20))
        assertEquals(PostureStats(1, 1, 1, 1, 1), hold(1, 32, 20))
        assertEquals(PostureStats(600, 600, 600), hold(600, 32, 20))
        assertEquals(PostureStats(3), hold(3, 0))
        assertEquals(PostureStats(600, 600, 0, 1, 0), hold(600, 33))
    }

    @Test fun thresholdsResistJitterAndOppositeTiltsStartOver() {
        calibrate()
        assertEquals(PostureStats(1), hold(1, 24, 14))
        assertEquals(PostureStats(1, 1, 1), hold(1, 27, 17))
        assertEquals(PostureStats(2, 2, 2), hold(2, 22, 12))
        assertEquals(PostureStats(1), hold(1, 18, 9))
        assertEquals(PostureStats(590, 0, 590), hold(590, 0, -25))
        assertEquals(PostureStats(12, 0, 12), hold(12, 0, 25))
        assertEquals(PostureStats(588, 0, 588, 0, 1), hold(588, 0, 25))
    }

    @Test fun movementMissingReportsAndInvalidGravityBreakContinuity() {
        calibrate()
        hold(599, 32)
        now += 30_000_000
        sample(32)
        assertEquals(PostureStats(599, 599), hold(599, 32))
        sample(32, rate = 2f)
        sample(32)
        assertEquals(PostureStats(599, 599), hold(599, 32))
        now += 40_000
        assertNull(detector.add(MotionSample(now, FloatArray(3), FloatArray(3))))
        sample(32)
        assertEquals(PostureStats(1, 1), hold(1, 32))
    }

    @Test fun changedSensorFrameInvalidatesCalibration() {
        calibrate()
        assertNull(sample(10, axis = floatArrayOf(0f, 0f, -1f)))
        assertFalse(detector.live.active)
        assertEquals(PosturePhase.RETRY, detector.live.phase)
    }
}
