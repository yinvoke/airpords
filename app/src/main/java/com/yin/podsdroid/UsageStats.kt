package com.yin.podsdroid

import com.yin.podsdroid.aap.ListeningMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/** v3 只有歪头总时长。方向与角度都用新版实际采到的秒数作分母，不把旧数据当成平视。 */
data class PostureAngles(
    val seconds: Int = 0,
    val leftSec: Int = 0,
    val rightSec: Int = 0,
    val downSum: Int = 0,
    /** 每秒的有符号侧倾角之和，佩戴者向左为正。 */
    val tiltSum: Int = 0,
) {
    val meanDown get() = if (seconds > 0) (downSum.toDouble() / seconds).roundToInt() else null
    val meanTilt get() = if (seconds > 0) (tiltSum.toDouble() / seconds).roundToInt() else null
    val leftShare get() = share(leftSec, seconds)
    val rightShare get() = share(rightSec, seconds)

    operator fun plus(other: PostureAngles) = PostureAngles(
        seconds + other.seconds, leftSec + other.leftSec, rightSec + other.rightSec,
        downSum + other.downSum, tiltSum + other.tiltSum,
    )
}

private fun share(seconds: Int, total: Int) = if (total > 0) seconds.toFloat() / total else null

/** 只保留按天累计的统计量。低头和侧倾可以同时发生。 */
data class PostureStats(
    val trackedSec: Int = 0,
    val downSec: Int = 0,
    val tiltSec: Int = 0,
    val longDown: Int = 0,
    val longTilt: Int = 0,
    val angles: PostureAngles = PostureAngles(),
) {
    val downShare get() = share(downSec, trackedSec)
    operator fun plus(other: PostureStats) = PostureStats(
        trackedSec + other.trackedSec, downSec + other.downSec, tiltSec + other.tiltSec,
        longDown + other.longDown, longTilt + other.longTilt, angles + other.angles,
    )
}

/** 汇总时一天一票，避免一次很长的佩戴掩盖平时的习惯。方向按全天净偏角，包含轻微的持续偏斜。 */
internal class PostureTrend(bars: List<UsageBar>) {
    private val days = bars.mapNotNull { it.posture }.filter { it.trackedSec >= MINUTES * 60 }
    private val angles = days.map { it.angles }.filter { it.seconds >= MINUTES * 60 }
    val downDays = days.size
    val tiltedDays = angles.size
    val mostlyDown = days.count { it.downSec * 2 >= it.trackedSec }
    val left = angles.count { it.tiltSum >= it.seconds * LEAN }
    val right = angles.count { it.tiltSum <= -it.seconds * LEAN }

    companion object {
        // 间歇采样约十轮才累计一分钟有效数据。
        const val MINUTES = 1
        const val MIN_DAYS = 3
        const val LEAN = 3
    }
}

/** 单日的使用统计，全部只存在本机应用私有目录，保留三个 30 天周期。 */
data class DailyUsage(
    val date: LocalDate,
    /** 戴着耳机（或兼容模式下正在播放音频）的累计秒数 */
    val wearSec: Int = 0,
    /** 佩戴次数 */
    val sessions: Int = 0,
    /** 0..23 点每小时累计使用秒数 */
    val hourlySec: IntArray = IntArray(24),
    /** 0..23 点每小时按秒加权的音量之和 */
    val hourlyVolSum: IntArray = IntArray(24),
    /** 0..23 点每小时计入音量统计的秒数 */
    val hourlyVolSec: IntArray = IntArray(24),
    /** 按秒加权的音量百分比之和 */
    val volSum: Long = 0L,
    /** 计入音量统计的累计秒数 */
    val volSamples: Int = 0,
    /** 当天听歌达到的最高音量百分比 */
    val volMax: Int = 0,
    /** 音量 ≥ 80% 的累计秒数 */
    val volHighSec: Int = 0,
    /** 音量三档累计秒数：舒适(<60%)、适中(60–79%)、偏高(≥80%) */
    val volTiers: IntArray = IntArray(3),
    val posture: PostureStats = PostureStats(),
) {
    val avgVolume: Int? get() = if (volSamples > 0) (volSum.toDouble() / volSamples).roundToInt().coerceIn(0, 100) else null

    fun hourlyAvgVolume(hour: Int): Int? {
        if (hour !in 0..23) return null
        val s = hourlyVolSec[hour]
        return if (s > 0) (hourlyVolSum[hour].toDouble() / s).roundToInt().coerceIn(0, 100) else null
    }

    fun copyArrays(): DailyUsage = copy(
        hourlySec = hourlySec.copyOf(),
        hourlyVolSum = hourlyVolSum.copyOf(),
        hourlyVolSec = hourlyVolSec.copyOf(),
        volTiers = volTiers.copyOf(),
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DailyUsage) return false
        return date == other.date && wearSec == other.wearSec && sessions == other.sessions &&
            hourlySec.contentEquals(other.hourlySec) && hourlyVolSum.contentEquals(other.hourlyVolSum) &&
            hourlyVolSec.contentEquals(other.hourlyVolSec) && volSum == other.volSum &&
            volSamples == other.volSamples && volMax == other.volMax &&
            volHighSec == other.volHighSec && volTiers.contentEquals(other.volTiers) && posture == other.posture
    }

    override fun hashCode(): Int {
        var r = date.hashCode()
        r = 31 * r + wearSec
        r = 31 * r + sessions
        r = 31 * r + hourlySec.contentHashCode()
        r = 31 * r + hourlyVolSum.contentHashCode()
        r = 31 * r + hourlyVolSec.contentHashCode()
        r = 31 * r + volSum.hashCode()
        r = 31 * r + volSamples
        r = 31 * r + volMax
        r = 31 * r + volHighSec
        r = 31 * r + volTiers.contentHashCode()
        r = 31 * r + posture.hashCode()
        return r
    }

    companion object {
        private const val VERSION = "v4"

        fun encode(d: DailyUsage): String = listOf(
            VERSION,
            d.date.toString(),
            d.wearSec.toString(),
            d.sessions.toString(),
            d.volSum.toString(),
            d.volSamples.toString(),
            d.volMax.toString(),
            d.volHighSec.toString(),
            d.volTiers.joinToString(","),
            d.hourlySec.joinToString(","),
            d.hourlyVolSum.joinToString(","),
            d.hourlyVolSec.joinToString(","),
            with(d.posture) { listOf(trackedSec, downSec, tiltSec, longDown, longTilt).joinToString(",") },
            with(d.posture.angles) { listOf(seconds, leftSec, rightSec, downSum, tiltSum).joinToString(",") },
        ).joinToString("|")

        /** 坏行直接忽略，不影响其余日期 */
        fun decode(line: String): DailyUsage? {
            val parts = line.trim().split('|')
            val size = when (parts[0]) {
                "v2" -> 12
                "v3" -> 13
                VERSION -> 14
                else -> return null
            }
            if (parts.size != size) return null
            val date = runCatching { LocalDate.parse(parts[1]) }.getOrNull() ?: return null
            val wearSec = parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val sessions = parts[3].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val volSum = parts[4].toLongOrNull()?.takeIf { it >= 0L } ?: return null
            val volSamples = parts[5].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val volMax = parts[6].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
            val volHighSec = parts[7].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            fun ints(s: String, expected: Int): IntArray? {
                val arr = s.split(',').map { it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: return null }
                return arr.toIntArray().takeIf { it.size == expected }
            }
            val tiers = ints(parts[8], 3) ?: return null
            val hourly = ints(parts[9], 24) ?: return null
            val hVolSum = ints(parts[10], 24) ?: return null
            val hVolSec = ints(parts[11], 24) ?: return null
            val posture = if (size == 12) PostureStats() else {
                val (tracked, down, tilt, longDown, longTilt) = ints(parts[12], 5) ?: return null
                if (down > tracked || tilt > tracked || longDown > down || longTilt > tilt) return null
                val angles = if (size < 14) PostureAngles() else {
                    val values = parts[13].split(',').map { it.toIntOrNull() ?: return null }
                    if (values.size != 5) return null
                    val (seconds, left, right, pitch, roll) = values
                    if (seconds !in 0..tracked || left < 0 || right < 0 || left.toLong() + right > minOf(tilt, seconds) ||
                        pitch !in 0L..90L * seconds || roll !in -90L * seconds..90L * seconds) return null
                    PostureAngles(seconds, left, right, pitch, roll)
                }
                PostureStats(tracked, down, tilt, longDown, longTilt, angles)
            }
            return DailyUsage(date, wearSec, sessions, hourly, hVolSum, hVolSec, volSum, volSamples, volMax, volHighSec, tiers, posture)
        }
    }
}

/** 根据已学放电曲线算出的满电预计续航 */
data class FullChargeInfo(
    /** 左耳各模式满电续航（分钟），顺序同 [ListeningMode]；未学成时为 null */
    val leftByMode: List<Int>? = null,
    /** 右耳各模式满电续航（分钟），顺序同 [ListeningMode]；未学成时为 null */
    val rightByMode: List<Int>? = null,
    /** 官方标称的降噪（或标准）满电续航（分钟） */
    val officialAncMin: Int? = null,
    val supportsAnc: Boolean = true,
    /** 样本尚少，结果还会继续收敛 */
    val rough: Boolean = false,
    val modelName: String? = null,
) {
    val leftAncMin: Int? get() = leftByMode?.getOrNull(ListeningMode.ANC.ordinal)
    val rightAncMin: Int? get() = rightByMode?.getOrNull(ListeningMode.ANC.ordinal)
    val hasLearned: Boolean get() = leftByMode != null || rightByMode != null
}

/** 界面读取的完整快照，通过独立 StateFlow 提供，避免驱动主页频繁重组 */
data class UsageSnapshot(
    val days: Map<LocalDate, DailyUsage> = emptyMap(),
    val fullCharge: FullChargeInfo? = null,
    val today: LocalDate = LocalDate.now(),
) {
    val recordedDays: Int get() = days.size
}

enum class UsagePeriod { DAY, WEEK, MONTH }

internal const val MONTH_DAYS = 30
internal const val MONTH_WINDOWS = 3

enum class HealthAdvice { PENDING, STEADY, LONG, HIGHER_VOLUME, BOTH }

data class UsageBar(
    /** 所属日期（周/月视图） */
    val date: LocalDate? = null,
    /** 所属小时 0..23（日视图） */
    val hour: Int? = null,
    val wearSec: Int = 0,
    val avgVolume: Int? = null,
    val sessions: Int = 0,
    val isCurrent: Boolean = false,
    /** 仅按天保存姿态统计。日视图的小时柱没有这项数据。 */
    val posture: PostureStats? = null,
    val previousWearSec: Int? = null,
    val previousVolume: Int? = null,
)

data class PeriodSummary(
    val period: UsagePeriod,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val totalWearSec: Int,
    /** 上一周期累计秒数；上一周期没记录时为 null */
    val previousWearSec: Int?,
    /** 活跃日的日均使用秒数（日视图为当天总量） */
    val dailyAvgSec: Int,
    val activeDays: Int,
    val windowDays: Int,
    val sessions: Int,
    val avgVolume: Int?,
    val peakVolume: Int?,
    /** 个人近 90 天历史平均音量基线（至少积累 3 个有效播放日才给出，避免样本过少抖动） */
    val baselineVolume: Int?,
    /** 近 90 天内已有有效播放记录的天数 */
    val validVolumeDays: Int = 0,
    /** 当前周期内累计佩戴最集中的 2 小时时段起点（0, 2, …, 22），不足 10 分钟为 null */
    val peakHourStart: Int? = null,
    val highVolSec: Int,
    /** 保留历史三档分布字段兼容旧结构 */
    val volTierPercents: List<Int>,
    val bars: List<UsageBar>,
    val advice: HealthAdvice,
    val posture: PostureStats,
    val previousPosture: PostureStats,
    val previousVolume: Int?,
) {
    val deltaPercent: Int?
        get() {
            val prev = previousWearSec?.takeIf { it >= 60 } ?: return null
            return (((totalWearSec - prev).toDouble() / prev) * 100.0).roundToInt()
        }

    /** 当前周期平均音量相对个人历史基线的差值 */
    val volumeVsBaseline: Int?
        get() = if (avgVolume != null && baselineVolume != null) avgVolume - baselineVolume else null

    /** 当前周期平均音量相对上一等长周期的差值 */
    val volumeDeltaFromPrevious: Int?
        get() = if (avgVolume != null && previousVolume != null) avgVolume - previousVolume else null
}

/** 音量三档：0 舒适(<60%)，1 适中(60–79%)，2 偏高(≥80%) */
internal fun volumeTier(percent: Int): Int = when {
    percent < 60 -> 0
    percent < 80 -> 1
    else -> 2
}

/** 将快照按日 / 周 / 月聚合供界面渲染 */
internal fun summarizeUsage(
    snapshot: UsageSnapshot, period: UsagePeriod, currentHour: Int = -1, monthsBack: Int = 0,
): PeriodSummary {
    val offset = if (period == UsagePeriod.MONTH) monthsBack.coerceIn(0, MONTH_WINDOWS - 1) else 0
    val end = snapshot.today.minusDays(offset.toLong() * MONTH_DAYS)
    val windowDays = when (period) {
        UsagePeriod.DAY -> 1
        UsagePeriod.WEEK -> 7
        UsagePeriod.MONTH -> MONTH_DAYS
    }
    val start = end.minusDays((windowDays - 1).toLong())
    val dates = List(windowDays) { i -> start.plusDays(i.toLong()) }
    val curDays = dates.mapNotNull { snapshot.days[it] }

    // 紧邻且等长的上一个周期。最早一个月已到保留边界，没有可比较的基线。
    val previousByDay = dates.map {
        if (offset == MONTH_WINDOWS - 1) null else snapshot.days[it.minusDays(windowDays.toLong())]
    }
    val previous = previousByDay.filterNotNull()
    val prevWear = previous.sumOf { it.wearSec }
    val prevSamples = previous.sumOf { it.volSamples }

    val totalWearSec = curDays.sumOf { it.wearSec }
    val activeDays = curDays.count { it.wearSec > 0 }
    val dailyAvgSec = if (activeDays > 0) totalWearSec / activeDays else 0
    val sessions = curDays.sumOf { it.sessions }

    val tierTotals = IntArray(3)
    var volSum = 0L
    var volSamples = 0
    var volMax = 0
    var volHighSec = 0
    for (d in curDays) {
        for (i in 0 until 3) tierTotals[i] += d.volTiers[i]
        volSum += d.volSum
        volSamples += d.volSamples
        if (d.volMax > volMax) volMax = d.volMax
        volHighSec += d.volHighSec
    }
    val avgVolume = if (volSamples > 0) (volSum.toDouble() / volSamples).roundToInt().coerceIn(0, 100) else null
    val peakVolume = volMax.takeIf { volSamples > 0 }

    val tierSum = tierTotals.sum()
    val volTierPercents = if (tierSum <= 0) {
        listOf(0, 0, 0)
    } else {
        // 最大余数法保证各档之和恰好 100%。
        val shares = tierTotals.map { (it * 100L / tierSum).toInt() }.toMutableList()
        val order = tierTotals.indices.sortedByDescending { tierTotals[it] * 100L % tierSum }
        for (i in order.take(100 - shares.sum())) shares[i]++
        shares
    }

    val bars = if (period == UsagePeriod.DAY) {
        val d = snapshot.days[end]
        List(24) { h ->
            UsageBar(
                date = end,
                hour = h,
                wearSec = d?.hourlySec?.get(h) ?: 0,
                avgVolume = d?.hourlyAvgVolume(h),
                isCurrent = h == currentHour,
            )
        }
    } else {
        dates.mapIndexed { index, date ->
            val d = snapshot.days[date]
            UsageBar(
                date = date,
                wearSec = d?.wearSec ?: 0,
                avgVolume = d?.avgVolume,
                sessions = d?.sessions ?: 0,
                isCurrent = date == snapshot.today,
                posture = d?.posture?.takeIf { it.trackedSec > 0 },
                previousWearSec = previousByDay[index]?.wearSec,
                previousVolume = previousByDay[index]?.avgVolume,
            )
        }
    }

    // 计算个人历史平均音量基线：跨全部保留期（最多 90 天）中至少播放满 5 分钟的有效天，满 3 天后启用
    val validVolDays = snapshot.days.values.filter { it.volSamples >= UsageTracker.MIN_VALID_VOL_SEC }
    val baselineVolume = if (validVolDays.size >= UsageTracker.BASELINE_MIN_DAYS) {
        val totalSum = validVolDays.sumOf { it.volSum }
        val totalSec = validVolDays.sumOf { it.volSamples }
        if (totalSec > 0) (totalSum.toDouble() / totalSec).roundToInt().coerceIn(0, 100) else null
    } else null

    val hasEnoughData = totalWearSec >= UsageTracker.MIN_VALID_VOL_SEC || (avgVolume != null && volSamples >= UsageTracker.MIN_VALID_VOL_SEC)
    val isLong = dailyAvgSec >= 4 * 3600
    val isHigherVolume = baselineVolume != null &&
        avgVolume != null &&
        volSamples >= UsageTracker.MIN_VALID_VOL_SEC &&
        (avgVolume - baselineVolume) >= UsageTracker.VOLUME_RISE_THRESHOLD
    val advice = when {
        !hasEnoughData -> HealthAdvice.PENDING
        isHigherVolume && isLong -> HealthAdvice.BOTH
        isHigherVolume -> HealthAdvice.HIGHER_VOLUME
        isLong -> HealthAdvice.LONG
        else -> HealthAdvice.STEADY
    }

    // 计算当前周期内最常佩戴的 2 小时连续时段（0..22 偶数起点，累计满 10 分钟才展示）
    val bucketSec = IntArray(12)
    for (d in curDays) {
        for (h in 0 until 24) bucketSec[h / 2] += d.hourlySec[h]
    }
    val bestBucket = bucketSec.indices.maxByOrNull { bucketSec[it] }
    val peakHourStart = bestBucket?.takeIf { bucketSec[it] >= 10 * 60 }?.times(2)

    return PeriodSummary(
        period = period,
        startDate = start,
        endDate = end,
        totalWearSec = totalWearSec,
        previousWearSec = prevWear.takeIf { it > 0 },
        dailyAvgSec = dailyAvgSec,
        activeDays = activeDays,
        windowDays = windowDays,
        sessions = sessions,
        avgVolume = avgVolume,
        peakVolume = peakVolume,
        baselineVolume = baselineVolume,
        validVolumeDays = validVolDays.size,
        peakHourStart = peakHourStart,
        highVolSec = volHighSec,
        volTierPercents = volTierPercents,
        bars = bars,
        advice = advice,
        posture = curDays.fold(PostureStats()) { sum, day -> sum + day.posture },
        previousPosture = previous.fold(PostureStats()) { sum, day -> sum + day.posture },
        previousVolume = if (prevSamples == 0) null else (previous.sumOf { it.volSum }.toDouble() / prevSamples).roundToInt(),
    )
}

/** 本地文件持久化：原子写入，读写与内存使用同一保留窗口。 */
internal class UsageStore(private val file: File) {
    fun load(today: LocalDate = LocalDate.now()): Map<LocalDate, DailyUsage> {
        if (!file.exists()) return emptyMap()
        return runCatching {
            val days = file.readLines().mapNotNull(DailyUsage::decode).associateBy { it.date }
            val cutoff = today.minusDays(RETENTION_DAYS - 1L)
            val kept = days.filterKeys { !it.isBefore(cutoff) }
            if (kept.size != days.size) save(kept, today)
            kept
        }.getOrDefault(emptyMap())
    }

    fun save(days: Map<LocalDate, DailyUsage>, today: LocalDate) {
        val cutoff = today.minusDays(RETENTION_DAYS - 1L)
        val kept = days.values.filter { !it.date.isBefore(cutoff) }.sortedBy { it.date }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(kept.joinToString("\n", transform = DailyUsage::encode))
            if (!tmp.renameTo(file)) {
                file.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    fun clear(): Boolean = runCatching {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        (tmp.delete() || !tmp.exists()) && (file.delete() || !file.exists())
    }.getOrDefault(false)

    companion object {
        const val RETENTION_DAYS = MONTH_DAYS * MONTH_WINDOWS
    }
}

/**
 * 实时记录耳机佩戴时长与听歌音量。
 * 纯逻辑类，不直接依赖 Android 系统服务，便于单元测试。
 */
internal class UsageTracker(initial: Map<LocalDate, DailyUsage> = emptyMap()) {
    private val days = initial.mapValuesTo(sortedMapOf()) { it.value.copyArrays() }
    private var wearing = false
    private var lastTickMs = 0L
    private var previousVolume: Int? = null
    private var lastStoppedMs = 0L
    private var dirtySec = 0
    private var dirty = false
    private var fullCharge: FullChargeInfo? = null

    /**
     * 定期或状态变更时调用。
     * @return 是否需要落盘保存
     */
    @Synchronized
    fun record(
        nowMs: Long,
        date: LocalDate,
        time: LocalTime,
        active: Boolean,
        playingAudio: Boolean = false,
        volumePercent: Int? = null,
    ): Boolean {

        // 将上次采样后经过的时间归给上一状态，摘下时也要结算尾段。
        if (wearing) {
            val elapsed = (nowMs - lastTickMs).coerceIn(0L, MAX_TICK_SEC * 1000)
            val seconds = (elapsed / 1000).toInt()
            lastTickMs = nowMs - elapsed % 1000
            val end = date.atTime(time).minusNanos(elapsed % 1000 * 1_000_000)
            var cursor = end.minusSeconds(seconds.toLong())
            var remaining = seconds
            while (remaining > 0) {
                val part = minOf(remaining, 3600 - cursor.toLocalTime().toSecondOfDay() % 3600)
                accumulate(cursor.toLocalDate(), cursor.hour, part, previousVolume)
                cursor = cursor.plusSeconds(part.toLong())
                remaining -= part
            }
        }
        pruneOld(date)
        if (active && !wearing) {
            lastTickMs = nowMs
            val entry = days.getOrPut(date) { DailyUsage(date) }
            if (lastStoppedMs == 0L || nowMs - lastStoppedMs >= SESSION_GAP_MS || entry.sessions == 0) {
                days[date] = entry.copy(sessions = entry.sessions + 1)
                dirty = true
            }
        }
        if (!active && wearing) lastStoppedMs = nowMs
        wearing = active
        previousVolume = volumePercent.takeIf { active && playingAudio }
        if (dirty && (!active || dirtySec >= FLUSH_INTERVAL_SEC)) {
            dirtySec = 0
            dirty = false
            return true
        }
        return false
    }

    private fun accumulate(date: LocalDate, safeHour: Int, dtSec: Int, volumePercent: Int?) {
        val updated = days[date] ?: DailyUsage(date, sessions = 1)
        val hourly = updated.hourlySec.copyOf().also { it[safeHour] += dtSec }
        val hVolSum = updated.hourlyVolSum.copyOf()
        val hVolSec = updated.hourlyVolSec.copyOf()
        var volSum = updated.volSum
        var volSamples = updated.volSamples
        var volMax = updated.volMax
        var volHighSec = updated.volHighSec
        val tiers = updated.volTiers.copyOf()
        if (volumePercent != null) {
            val pct = volumePercent.coerceIn(0, 100)
            volSum += pct.toLong() * dtSec
            volSamples += dtSec
            hVolSum[safeHour] += pct * dtSec
            hVolSec[safeHour] += dtSec
            if (pct > volMax) volMax = pct
            if (pct >= HIGH_VOLUME_THRESHOLD) volHighSec += dtSec
            tiers[volumeTier(pct)] += dtSec
        }

        days[date] = updated.copy(
            wearSec = updated.wearSec + dtSec,
            hourlySec = hourly,
            hourlyVolSum = hVolSum,
            hourlyVolSec = hVolSec,
            volSum = volSum,
            volSamples = volSamples,
            volMax = volMax,
            volHighSec = volHighSec,
            volTiers = tiers,
        )
        dirty = true
        dirtySec += dtSec
    }

    /** 由耳机的采样时钟计时，不借用音量轮询间隔，缺失的采样不补算。 */
    @Synchronized
    fun recordPosture(date: LocalDate, delta: PostureStats) {
        val day = days[date] ?: DailyUsage(date)
        days[date] = day.copy(posture = day.posture + delta)
        dirty = true
    }

    @Synchronized
    fun updateFullCharge(info: FullChargeInfo?) {
        fullCharge = info
    }

    @Synchronized
    fun clear() {
        days.clear()
        previousVolume = null
        wearing = false
        lastTickMs = 0L
        lastStoppedMs = 0L
        dirtySec = 0
        dirty = false
    }

    @Synchronized
    fun snapshot(today: LocalDate): UsageSnapshot {
        pruneOld(today)
        return UsageSnapshot(
            days = days.mapValues { it.value.copyArrays() },
            fullCharge = fullCharge,
            today = today,
        )
    }

    private fun pruneOld(today: LocalDate) {
        val cutoff = today.minusDays(UsageStore.RETENTION_DAYS - 1L)
        days.entries.removeIf { it.key.isBefore(cutoff) }
    }

    companion object {
        /** 两次佩戴间隔超过 2 分钟才算新的一次，避免重新调整佩戴重复计数 */
        const val SESSION_GAP_MS = 120_000L
        /** 单次采样最多记 90 秒，防止进程冻结后把整段休眠算进去 */
        const val MAX_TICK_SEC = 90L
        /** 活跃使用每累计满 60 秒落盘一次 */
        const val FLUSH_INTERVAL_SEC = 60
        /** 历史字段兼容：单日记录中 ≥ 80% 音量的累计秒数 */
        const val HIGH_VOLUME_THRESHOLD = 80
        /** 计入有效音量统计的最少秒数（5 分钟） */
        const val MIN_VALID_VOL_SEC = 5 * 60
        /** 建立个人历史音量基线所需的最少有效天数 */
        const val BASELINE_MIN_DAYS = 3
        /** 当前周期平均音量高于个人平时基线达到此幅度（百分点）时提示 */
        const val VOLUME_RISE_THRESHOLD = 8
    }
}
