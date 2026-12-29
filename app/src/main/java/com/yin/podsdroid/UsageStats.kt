package com.yin.podsdroid

import com.yin.podsdroid.aap.ListeningMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/** 只保留累计时长和达到提醒时长的次数。低头和侧倾可以同时发生。 */
data class PostureStats(
    val trackedSec: Int = 0,
    val downSec: Int = 0,
    val tiltSec: Int = 0,
    val longDown: Int = 0,
    val longTilt: Int = 0,
) {
    operator fun plus(other: PostureStats) = PostureStats(
        trackedSec + other.trackedSec, downSec + other.downSec, tiltSec + other.tiltSec,
        longDown + other.longDown, longTilt + other.longTilt,
    )
}

/** 单日的使用统计，全部只存在本机应用私有目录，仅保留最近 30 天 */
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
        private const val VERSION = "v3"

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
        ).joinToString("|")

        /** 坏行直接忽略，不影响其余日期 */
        fun decode(line: String): DailyUsage? {
            val parts = line.trim().split('|')
            val legacy = parts.size == 12 && parts[0] == "v2"
            if (!legacy && (parts.size != 13 || parts[0] != VERSION)) return null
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
            val posture = if (legacy) PostureStats() else {
                val (tracked, down, tilt, longDown, longTilt) = ints(parts[12], 5) ?: return null
                if (down > tracked || tilt > tracked || longDown > down || longTilt > tilt) return null
                PostureStats(tracked, down, tilt, longDown, longTilt)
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

enum class HealthAdvice { PENDING, GOOD, MODERATE, LONG, LOUD, BOTH }

data class UsageBar(
    /** 所属日期（周/月视图） */
    val date: LocalDate? = null,
    /** 所属小时 0..23（日视图） */
    val hour: Int? = null,
    val wearSec: Int = 0,
    val avgVolume: Int? = null,
    val sessions: Int = 0,
    val isCurrent: Boolean = false,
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
    val highVolSec: Int,
    /** 三档音量百分比（总和为 100；无音量数据时全为 0）：舒适(<60%)、适中(60–79%)、偏高(≥80%) */
    val volTierPercents: List<Int>,
    val bars: List<UsageBar>,
    val advice: HealthAdvice,
    val posture: PostureStats,
) {
    val deltaPercent: Int?
        get() {
            val prev = previousWearSec?.takeIf { it >= 60 } ?: return null
            return (((totalWearSec - prev).toDouble() / prev) * 100.0).roundToInt()
        }
}

/** 音量三档：0 舒适(<60%)，1 适中(60–79%)，2 偏高(≥80%) */
internal fun volumeTier(percent: Int): Int = when {
    percent < 60 -> 0
    percent < 80 -> 1
    else -> 2
}

/** 将快照按日 / 周 / 月聚合供界面渲染 */
internal fun summarizeUsage(snapshot: UsageSnapshot, period: UsagePeriod, currentHour: Int = -1): PeriodSummary {
    val today = snapshot.today
    val windowDays = when (period) {
        UsagePeriod.DAY -> 1
        UsagePeriod.WEEK -> 7
        UsagePeriod.MONTH -> 30
    }
    val start = today.minusDays((windowDays - 1).toLong())
    val dates = List(windowDays) { i -> start.plusDays(i.toLong()) }
    val curDays = dates.mapNotNull { snapshot.days[it] }

    // 仅保留最近 30 天数据：日、周可与上一周期对照，月度不做环比
    val prevWear = if (period == UsagePeriod.MONTH) 0 else {
        val prevStart = start.minusDays(windowDays.toLong())
        (0 until windowDays).sumOf { i -> snapshot.days[prevStart.plusDays(i.toLong())]?.wearSec ?: 0 }
    }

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
        val d = snapshot.days[today]
        List(24) { h ->
            UsageBar(
                date = today,
                hour = h,
                wearSec = d?.hourlySec?.get(h) ?: 0,
                avgVolume = d?.hourlyAvgVolume(h),
                isCurrent = h == currentHour,
            )
        }
    } else {
        dates.map { date ->
            val d = snapshot.days[date]
            UsageBar(
                date = date,
                wearSec = d?.wearSec ?: 0,
                avgVolume = d?.avgVolume,
                sessions = d?.sessions ?: 0,
                isCurrent = date == today,
            )
        }
    }

    val dailyHighSec = if (activeDays > 0) volHighSec / activeDays else volHighSec
    val isLoud = (avgVolume != null && avgVolume >= UsageTracker.HIGH_VOLUME_THRESHOLD) || dailyHighSec >= 15 * 60
    val isLong = dailyAvgSec >= 4 * 3600
    val advice = when {
        isLoud && isLong -> HealthAdvice.BOTH
        isLoud -> HealthAdvice.LOUD
        isLong -> HealthAdvice.LONG
        avgVolume != null && volSamples >= 5 * 60 -> if (avgVolume < 60) HealthAdvice.GOOD else HealthAdvice.MODERATE
        else -> HealthAdvice.PENDING
    }

    return PeriodSummary(
        period = period,
        startDate = start,
        endDate = today,
        totalWearSec = totalWearSec,
        previousWearSec = prevWear.takeIf { it > 0 },
        dailyAvgSec = dailyAvgSec,
        activeDays = activeDays,
        windowDays = windowDays,
        sessions = sessions,
        avgVolume = avgVolume,
        peakVolume = peakVolume,
        highVolSec = volHighSec,
        volTierPercents = volTierPercents,
        bars = bars,
        advice = advice,
        posture = curDays.fold(PostureStats()) { sum, day -> sum + day.posture },
    )
}

/** 本地文件持久化：原子写入，仅保留最近 30 天 */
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
        const val RETENTION_DAYS = 30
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
        /** 音量 ≥ 80% 记为高音量 */
        const val HIGH_VOLUME_THRESHOLD = 80
    }
}
