package com.yin.podsdroid

import com.yin.podsdroid.aap.MotionSample
import com.yin.podsdroid.aap.MotionPacer
import com.yin.podsdroid.aap.Sensors
import com.yin.podsdroid.react.PostureDetector
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PostureReminders
import com.yin.podsdroid.react.checkPostureMotion
import com.yin.podsdroid.react.samplePosture
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalCoroutinesApi::class)
class PostureDetectorTest {
    private val detector = PostureDetector()
    private var now = 0L
    private var sign = 1
    private var interval = Sensors.INTERVAL_US
    private val ears = floatArrayOf(0f, 0f, 1f)

    // 模拟耳机斜戴 35°，左右耳点头方向相反。每秒 25 个真实间隔的合成采样。
    private fun sample(down: Int, tilt: Int = 0, rate: Float = 0f, axis: FloatArray = ears): PostureStats? {
        val a = Math.toRadians(35.0 + sign * down)
        val b = Math.toRadians(tilt.toDouble())
        val g = floatArrayOf((sin(a) * cos(b)).toFloat(), (cos(a) * cos(b)).toFloat(), sin(b).toFloat())
        now += interval
        return detector.add(MotionSample(now, floatArrayOf(0f, 0f, rate), g, axis))
    }

    private fun measure(seconds: Int, down: Int, tilt: Int = 0): PostureStats {
        var total = PostureStats()
        repeat(1_000_000 / interval * seconds) { sample(down, tilt)?.let { total += it } }
        return total
    }

    // 原有连续计时断言只关心时长和提醒次数，角度与方向另外验证。
    private fun hold(seconds: Int, down: Int, tilt: Int = 0) = measure(seconds, down, tilt).copy(angles = PostureAngles())

    private fun calibrate(left: Int = 18) {
        repeat(76) { assertNull(sample(0)) }
        assertEquals(PosturePhase.BOW, detector.live.phase)
        repeat(21) { assertNull(sample(18)) }
        assertEquals(PosturePhase.LEFT, detector.live.phase)
        repeat(21) { assertNull(sample(0, left)) }
        assertEquals(PosturePhase.TRACKING, detector.live.phase)
        sample(0)
    }

    private fun reading(time: Long, gravity: Float = 1f, rate: Float = 0f) =
        MotionSample(time, floatArrayOf(0f, 0f, rate), floatArrayOf(gravity, 0f, 0f))

    @Test fun probeRequiresThreeUsableReadingsWithoutAskingTheUserToHoldStill() = runTest {
        val one = reading(0)
        val two = reading(40_000)
        assertFalse(checkPostureMotion(flowOf(one, two)))
        assertFalse(checkPostureMotion(flowOf(one, two, two, reading(80_000))))
        assertFalse(checkPostureMotion(flowOf(one, two, reading(1_000_000))))
        assertFalse(checkPostureMotion(flowOf(one, two, reading(80_000, gravity = 0f))))
        assertFalse(checkPostureMotion(flowOf(one, two, reading(80_000, rate = Float.NaN))))
        assertTrue(checkPostureMotion(flowOf(reading(0, gravity = 0f), one, two, reading(80_000, rate = 2f))))
    }

    @Test fun probeStopsAsSoonAsVerifiedAndTimesOutOnASilentHeadset() = runTest {
        val source = flow {
            delay(3_000)
            repeat(3) { emit(reading(it * 40_000L)) }
            error("Probe kept sampling")
        }
        assertTrue(checkPostureMotion(source))
        assertEquals(3_000L, testScheduler.currentTime)
        assertFalse(checkPostureMotion(flow { delay(60_000) }))
        assertEquals(9_000L, testScheduler.currentTime)
    }

    @Test fun preparingAfterTheProbeUsesNoMotionUntilTheUserStartsCalibration() {
        fun interval(phase: PosturePhase): Int {
            val live = PostureLive(phase)
            return Sensors.requestedInterval(true, false, live.needsFastMotion, live.sampling)
        }
        assertEquals(40_000, interval(PosturePhase.CHECKING))
        assertEquals(0, interval(PosturePhase.READY))
        assertEquals(0, interval(PosturePhase.NO_DATA))
        assertEquals(40_000, interval(PosturePhase.LEVEL))
        assertFalse(PostureLive(PosturePhase.READY).calibrating)
        assertFalse(PostureLive(PosturePhase.NO_DATA).active)
    }

    @Test fun calibrationRequiresSteadyLevelThenForwardBendAndLeftTilt() {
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
        assertEquals(PosturePhase.LEFT, detector.live.phase)
        hold(1, 25, 10)
        hold(1, 0, 4)
        assertEquals(PosturePhase.LEFT, detector.live.phase)
        hold(1, 0, 20)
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
        assertEquals(-21, detector.live.tiltDegrees)
    }

    @Test fun savedCalibrationRestoresAxesWithoutReplayingSamples() {
        sign = -1
        calibrate(left = -20)
        val restored = checkNotNull(PostureDetector.restore(detector.calibration()))
        assertEquals(PosturePhase.TRACKING, restored.live.phase)
        val angle = Math.toRadians(5.0)
        val roll = Math.toRadians(-20.0)
        val g = floatArrayOf((sin(angle) * cos(roll)).toFloat(), (cos(angle) * cos(roll)).toFloat(), sin(roll).toFloat())
        assertNull(restored.add(MotionSample(0, FloatArray(3), g)))
        assertNull(restored.add(MotionSample(500_000, FloatArray(3), g)))
        val second = checkNotNull(restored.add(MotionSample(1_000_000, FloatArray(3), g)))
        assertEquals(PostureAngles(1, 1, 0, 30, 20), second.angles)
        restored.add(MotionSample(1_500_000, FloatArray(3), g, floatArrayOf(0f, 0f, -1f)))
        assertEquals(PosturePhase.RETRY, restored.live.phase)
        assertNull(PostureDetector.restore(null))
        assertNull(PostureDetector.restore("0,0,1"))
        assertNull(PostureDetector.restore(List(4) { "0,0,1" }.joinToString(",")))
        assertNull(PostureDetector.restore("NaN,0,0,0,1,0,0,0,1,0,0,1"))
    }

    @Test fun directionFollowsWearerAndIncludesSmallAnglesBelowAlertThreshold() {
        calibrate(left = -20)
        measure(1, 10, -20)
        assertEquals(PostureAngles(3, 3, 0, 30, 60), measure(3, 10, -20).angles)
        assertEquals(PostureAngles(2, 0, 2, 0, -42), measure(2, 0, 21).angles)
        assertEquals(PostureAngles(5, 0, 0, 20, 30), measure(5, 4, -6).angles)
    }

    @Test fun loweringTheReportRatePreservesTimingAndInterruptionsBreakRuns() {
        calibrate()
        interval = Sensors.POSTURE_US
        measure(1, 34, 24)
        assertEquals(PostureAngles(10, 10, 0, 340, 240), measure(10, 34, 24).angles)
        now += 2_000_000
        sample(34, 24)
        assertEquals(PostureStats(500, 500, 500), hold(500, 34, 24))
        interval = Sensors.INTERVAL_US
        assertEquals(PostureStats(100, 100, 100), hold(100, 34, 24))
    }

    @Test fun fastFirmwareReportsAreThinnedOnlyDuringPassiveMonitoring() {
        val pacer = MotionPacer()
        fun reports(start: Long, count: Int, step: Long, requested: Int) =
            (0 until count).count { pacer.accept(start + it * step, requested) }
        assertEquals(25, reports(0, 25, 40_000, Sensors.INTERVAL_US))
        assertEquals(27, reports(1_000_000, 250, 40_000, Sensors.POSTURE_US))
        assertEquals(25, reports(11_000_000, 25, 40_000, Sensors.INTERVAL_US))
        assertEquals(20, reports(0, 20, 500_000, Sensors.POSTURE_US))
        assertEquals(0, reports(10_000_000, 25, 40_000, 0))
    }

    @Test fun gesturesAndCalibrationTakePriorityOverLowPowerTracking() {
        assertEquals(0, Sensors.requestedInterval(false, true, true, true))
        assertEquals(0, Sensors.requestedInterval(true, false, false, false))
        assertEquals(500_000, Sensors.requestedInterval(true, false, false, true))
        assertEquals(40_000, Sensors.requestedInterval(true, false, true, false))
        assertEquals(40_000, Sensors.requestedInterval(true, true, false, true))
    }

    @Test fun repeatedPostureMustSpanTenMinutesWithoutMissesOrSideChanges() {
        val reminders = PostureReminders()
        val left = PostureStats(5, 4, 5, angles = PostureAngles(5, 5))
        val right = left.copy(angles = PostureAngles(5, 0, 5))
        var minute = 0L
        fun check(s: PostureStats) = reminders.finish(minute++ * 60_000L, s)
        repeat(10) { assertEquals(left, check(left)) }
        assertEquals(right.copy(longDown = 1), check(right))
        repeat(9) { assertEquals(right, check(right)) }
        assertEquals(right.copy(longTilt = 1), check(right))
        repeat(20) { assertEquals(right, check(right)) }
        check(PostureStats(5))
        repeat(10) { assertEquals(left, check(left)) }
        minute += 1
        repeat(10) { assertEquals(left, check(left)) }
        check(PostureStats(3, 3, 3, angles = PostureAngles(3, 3)))
        repeat(10) { assertEquals(left, check(left)) }
        assertEquals(left.copy(longDown = 1, longTilt = 1), check(left))
    }

    @Test fun sixSecondsEachMinuteWithNoSamplesCollectedDuringRest() = runTest {
        calibrate()
        val updates = mutableListOf<Pair<Long, PostureLive>>()
        val history = mutableListOf<PostureStats>()
        var samples = 0
        val source = flow {
            while (true) {
                samples++
                val rad = Math.toRadians(65.0)
                emit(MotionSample(testScheduler.currentTime * 1000, FloatArray(3),
                    floatArrayOf(sin(rad).toFloat(), cos(rad).toFloat(), 0f)))
                delay(500)
            }
        }
        val job = launch {
            samplePosture(detector, source, { testScheduler.currentTime },
                { updates += testScheduler.currentTime to it }, { history += it })
        }
        advanceTimeBy(8_001)
        assertEquals(listOf(2000L, 8000L), updates.map { it.first })
        assertEquals(listOf(true, false), updates.map { it.second.sampling })
        assertEquals(PostureLive(PosturePhase.TRACKING), updates.last().second)
        assertEquals(30, history.single().angles.meanDown)
        assertEquals(12, samples)
        advanceTimeBy(53_999)
        assertEquals(12, samples)
        runCurrent()
        assertEquals(62_000L, updates.last().first)
        advanceTimeBy(6_001)
        assertEquals(24, samples)
        assertEquals(10, history.sumOf { it.trackedSec })
        assertEquals(10, history.sumOf { it.downSec })
        job.cancel()
        advanceTimeBy(120_000)
        assertEquals(24, samples)
    }

    @Test fun missingSamplesOnlyTimeOutDuringAnActiveWindow() = runTest {
        calibrate()
        val source = flow<MotionSample> { delay(120_000) }
        val job = async {
            samplePosture(detector, source, { testScheduler.currentTime }, {}, { error("Unexpected reading") })
        }
        advanceTimeBy(7_999)
        assertFalse(job.isCompleted)
        assertEquals(PosturePhase.NO_DATA, job.await())
        assertEquals(8_000L, testScheduler.currentTime)
    }

    @Test fun thresholdsResistJitterAndOppositeTiltsStartOver() {
        calibrate()
        assertEquals(PostureStats(1), hold(1, 24, 14))
        assertEquals(PostureStats(1, 1, 1), hold(1, 27, 17))
        assertEquals(PostureStats(2, 2, 2), hold(2, 22, 12))
        assertEquals(PostureStats(1), hold(1, 18, 9))
        assertEquals(PostureStats(590, 0, 590), hold(590, 0, -25))
        assertEquals(PostureStats(12, 0, 12), hold(12, 0, 25))
        assertEquals(PostureStats(588, 0, 588), hold(588, 0, 25))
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
        now += interval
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
