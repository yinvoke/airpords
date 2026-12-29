package com.yin.podsdroid.react

import com.yin.podsdroid.PostureStats
import com.yin.podsdroid.aap.MotionSample
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

internal const val POSTURE_WINDOW_SEC = 6
private const val PERIOD_MS = 60_000L
private const val WINDOW_MS = POSTURE_WINDOW_SEC * 1_000L

/** 留出依次尝试三种启动指令的时间。只接受连续、时间戳递增的有效读数，试读不参与校准和统计。 */
internal suspend fun checkPostureMotion(motion: Flow<MotionSample>): Boolean = withTimeoutOrNull(6_000L) {
    var previous = 0L
    var count = 0
    motion.firstOrNull { sample ->
        count = when {
            !PostureDetector.usable(sample) -> 0
            sample.atUs - previous !in 1..PostureDetector.MAX_GAP_US -> 1
            else -> count + 1
        }
        previous = sample.atUs
        count >= 3
    } != null
} ?: false

/**
 * 校准完成后让用户先回正。仅在采样窗口订阅动作流，休息时也不收其他功能的动作。
 * 每轮发布一次均值。手机休眠错过的窗口不补采，不用定时唤醒或持有唤醒锁。
 */
internal suspend fun samplePosture(
    detector: PostureDetector,
    motion: Flow<MotionSample>,
    clock: () -> Long,
    publish: (PostureLive) -> Unit,
    record: (PostureStats) -> Unit,
): PosturePhase {
    val reminders = PostureReminders()
    delay(2_000)
    while (true) {
        detector.beginWindow()
        var received = false
        var stats = PostureStats()
        val start = clock()
        publish(PostureLive(PosturePhase.TRACKING, sampling = true))
        withTimeoutOrNull(WINDOW_MS) {
            motion.first { sample ->
                if (clock() - start >= WINDOW_MS) return@first true
                received = true
                detector.add(sample)?.let { stats += it }
                !detector.live.active
            }
        }
        if (!detector.live.active) return detector.live.phase
        if (!received) return PosturePhase.NO_DATA
        publish(PostureLive(
            phase = PosturePhase.TRACKING,
            downDegrees = stats.angles.meanDown ?: 0,
            tiltDegrees = stats.angles.meanTilt ?: 0,
            hasReading = stats.trackedSec > 0,
        ))
        val result = reminders.finish(start, stats)
        if (result.trackedSec > 0) record(result)
        delay(PERIOD_MS - WINDOW_MS)
    }
}

/** 至少 4 秒有效，且四分之三的有效时间呈同一姿态，才算一次命中。漏测、中断或换方向都重新计。 */
internal class PostureReminders {
    private val down = Streak()
    private val tilt = Streak()

    fun finish(startMs: Long, stats: PostureStats): PostureStats {
        fun sustained(seconds: Int) = stats.trackedSec >= 4 && seconds * 4 >= stats.trackedSec * 3
        val side = when {
            sustained(stats.angles.leftSec) -> 1
            sustained(stats.angles.rightSec) -> -1
            else -> 0
        }
        return stats.copy(
            longDown = down.observe(startMs, if (sustained(stats.downSec)) 1 else 0),
            longTilt = tilt.observe(startMs, side),
        )
    }

    private class Streak {
        private var lastMs = 0L
        private var direction = 0
        private var hits = 0

        fun observe(now: Long, current: Int): Int {
            if (current != direction || now - lastMs !in PERIOD_MS..PERIOD_MS * 3 / 2) hits = 0
            lastMs = now
            direction = current
            // 第一次和第十一次采样之间满十分钟，同一轮只提醒一次。
            if (current != 0 && ++hits == PostureDetector.MINUTES + 1) return 1
            return 0
        }
    }
}
