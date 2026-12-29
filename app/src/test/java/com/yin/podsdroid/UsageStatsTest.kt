package com.yin.podsdroid

import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.PodPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.LocalTime

class UsageStatsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun encodeDecodeRoundTripAndCorruptLinesIgnored() {
        val d1 = DailyUsage(
            date = LocalDate.of(2026, 12, 27),
            wearSec = 5400,
            sessions = 3,
            hourlySec = IntArray(24) { if (it == 14) 3600 else if (it == 15) 1800 else 0 },
            hourlyVolSum = IntArray(24) { if (it == 14) 55 * 3600 else 0 },
            hourlyVolSec = IntArray(24) { if (it == 14) 3600 else 0 },
            volSum = 55L * 3600,
            volSamples = 3600,
            volMax = 74,
            volHighSec = 0,
            volTiers = intArrayOf(3000, 600, 0),
        )
        assertEquals(d1, DailyUsage.decode(DailyUsage.encode(d1)))
        assertNull(DailyUsage.decode(""))
        assertNull(DailyUsage.decode("v1|bad|line"))
        assertNull(DailyUsage.decode("v2|not-a-date|1|1|0|0|0|0|0,0,0|0|0|0"))
    }

    @Test fun postureKeepsExistingHistoryAndFollowsUsagePeriods() {
        val today = LocalDate.of(2026, 12, 29)
        val old = DailyUsage(today, wearSec = 800, sessions = 1, volSum = 600, volSamples = 10)
        val v2 = DailyUsage.encode(old).split('|').take(12).joinToString("|").replaceFirst("v4|", "v2|")
        assertEquals(old, DailyUsage.decode(v2))
        val tracker = UsageTracker(mapOf(today to DailyUsage.decode(v2)!!))
        val down = PostureStats(604, 602, 0, 1, 0)
        val tilt = PostureStats(650, 0, 644, 0, 1)
        tracker.recordPosture(today.minusDays(29), down)
        tracker.recordPosture(today.minusDays(6), tilt)
        tracker.recordPosture(today, down)
        tracker.recordPosture(today, tilt)
        val store = UsageStore(temp.newFile("posture.txt"))
        store.save(tracker.snapshot(today).days, today)
        val snapshot = UsageSnapshot(store.load(today), today = today)
        assertEquals(old.copy(posture = down + tilt), snapshot.days[today])
        assertEquals(down + tilt, summarizeUsage(snapshot, UsagePeriod.DAY).posture)
        assertEquals(down + tilt + tilt, summarizeUsage(snapshot, UsagePeriod.WEEK).posture)
        assertEquals(down + tilt + tilt + down, summarizeUsage(snapshot, UsagePeriod.MONTH).posture)
        assertEquals(3, store.load(today.plusDays(1)).size)
        tracker.clear()
        assertEquals(PostureStats(), summarizeUsage(tracker.snapshot(today), UsagePeriod.MONTH).posture)
    }

    @Test fun legacyPostureDoesNotDiluteDirectionalAveragesOrInventZeros() {
        val today = LocalDate.of(2026, 12, 29)
        val old = DailyUsage(today, posture = PostureStats(600, 300, 190))
        val v3 = DailyUsage.encode(old).substringBeforeLast('|').replaceFirst("v4|", "v3|")
        assertEquals(old, DailyUsage.decode(v3))
        assertNull(old.posture.angles.leftShare)
        val newer = PostureStats(200, 0, 100, angles = PostureAngles(200, 30, 70, 3200, -1400))
        val day = old.copy(posture = old.posture + newer)
        val encoded = DailyUsage.encode(day)
        assertEquals(day, DailyUsage.decode(encoded))
        assertNull(DailyUsage.decode(encoded.replace("-1400", "-18001")))
        assertEquals(0.375f, day.posture.downShare)
        assertEquals(0.15f, day.posture.angles.leftShare)
        assertEquals(0.35f, day.posture.angles.rightShare)
        assertEquals(16, day.posture.angles.meanDown)
        assertEquals(-7, day.posture.angles.meanTilt)
    }

    @Test fun habitsCountEligibleDaysOnceAndSeparateLeftFromRight() {
        val today = LocalDate.of(2026, 12, 29)
        val days = listOf(
            PostureStats(600, 300, angles = PostureAngles(600, tiltSum = 1800)),
            PostureStats(600, 299, angles = PostureAngles(600, tiltSum = -1800)),
            PostureStats(6000, 6000, angles = PostureAngles(6000, tiltSum = 17999)),
            PostureStats(59, 59, angles = PostureAngles(59, tiltSum = -450)),
            PostureStats(1100, 0),
        ).mapIndexed { i, stats -> DailyUsage(today.minusDays(i.toLong()), posture = stats) }
        val snap = UsageSnapshot(days.associateBy { it.date }, today = today)
        val week = summarizeUsage(snap, UsagePeriod.WEEK)
        assertNull(week.bars.first().posture)
        assertEquals(0f, week.bars.last().posture?.angles?.leftShare)
        val trend = PostureTrend(week.bars)
        assertEquals(4, trend.downDays)
        assertEquals(2, trend.mostlyDown)
        assertEquals(3, trend.tiltedDays)
        assertEquals(1, trend.left)
        assertEquals(1, trend.right)
        assertTrue(summarizeUsage(snap, UsagePeriod.DAY).bars.all { it.posture == null })
    }

    @Test fun threeThirtyDayPeriodsAreAdjacentAndHaveAlignedComparisons() {
        val today = LocalDate.of(2027, 2, 1)
        val days = (0..90).associate { i ->
            val date = today.minusDays(i.toLong())
            val scale = if (i < 30) 2 else 1
            date to DailyUsage(date, wearSec = scale * 600, volSamples = 60, volSum = 60L * i,
                posture = PostureStats(600, i))
        }
        val snap = UsageTracker(days).snapshot(today)
        assertEquals(90, snap.days.size)
        val recent = summarizeUsage(snap, UsagePeriod.MONTH)
        val middle = summarizeUsage(snap, UsagePeriod.MONTH, monthsBack = 1)
        val oldest = summarizeUsage(snap, UsagePeriod.MONTH, monthsBack = 2)
        assertEquals(100, recent.deltaPercent)
        assertEquals(45, recent.previousVolume)
        assertEquals(59, recent.bars.first().previousVolume)
        assertEquals(600, recent.bars.last().previousWearSec)
        assertEquals(recent.startDate.minusDays(1), middle.endDate)
        assertEquals(middle.startDate.minusDays(1), oldest.endDate)
        assertEquals(today.minusDays(89), oldest.startDate)
        assertEquals(middle.posture, recent.previousPosture)
        assertEquals(oldest.posture, middle.previousPosture)
        assertEquals(0, middle.deltaPercent)
        assertFalse(middle.bars.any { it.isCurrent })
        assertNull(oldest.deltaPercent)
        assertNull(oldest.previousVolume)
        assertNull(oldest.bars.first().previousWearSec)
    }

    @Test fun manySamplingWindowsUseOneDailyAggregateWithoutAppendingReadings() {
        val file = temp.newFile("posture-summary.txt")
        val store = UsageStore(file)
        val today = LocalDate.of(2026, 12, 30)
        val tracker = UsageTracker()
        val sample = PostureStats(5, 3, 2, angles = PostureAngles(5, 2, 0, 90, 45))
        repeat(24 * 60) {
            tracker.recordPosture(today, sample)
            if (it % 60 == 0) store.save(tracker.snapshot(today).days, today)
        }
        store.save(tracker.snapshot(today).days, today)
        assertEquals(1, file.readLines().size)
        assertTrue(file.length() < 512)
        assertEquals(PostureStats(7200, 4320, 2880, angles = PostureAngles(7200, 2880, 0, 129600, 64800)),
            store.load(today).getValue(today).posture)
    }

    @Test fun storePrunesOlderThan90Days() {
        val file = temp.newFile("usage_stats.txt")
        val store = UsageStore(file)
        val today = LocalDate.of(2026, 12, 28)
        val days = mapOf(
            today.minusDays(90) to DailyUsage(today.minusDays(90), wearSec = 600),
            today.minusDays(89) to DailyUsage(today.minusDays(89), wearSec = 1200),
            today to DailyUsage(today, wearSec = 1800),
        )
        store.save(days, today)
        val loaded = store.load(today)
        assertEquals(2, loaded.size)
        assertNull(loaded[today.minusDays(90)])
        assertEquals(1200, loaded[today.minusDays(89)]?.wearSec)
        assertEquals(1800, loaded[today]?.wearSec)

        assertEquals(1, store.load(today.plusDays(1)).size)
        assertEquals(1, file.readLines().size)
        assertTrue(store.clear())
        assertTrue(store.load(today).isEmpty())
    }

    @Test fun trackerRecordsDurationSessionsAndVolumeTiers() {
        val tracker = UsageTracker()
        val day = LocalDate.of(2026, 12, 28)
        // 开始佩戴：计入 1 次会话
        assertFalse(tracker.record(nowMs = 1_000, date = day, time = LocalTime.of(14, 10), active = true, playingAudio = true, volumePercent = 50))
        // 30 秒播放 50% 音量（舒适）
        assertFalse(tracker.record(nowMs = 31_000, date = day, time = LocalTime.of(14, 10), active = true, playingAudio = true, volumePercent = 85))
        // 再 30 秒播放 85% 音量（偏高）-> 满 60 秒触发落盘
        assertTrue(tracker.record(nowMs = 61_000, date = day, time = LocalTime.of(14, 10), active = true))
        // 摘下 1 分钟再戴上（< 2 分钟）：不算新会话
        tracker.record(nowMs = 70_000, date = day, time = LocalTime.of(14, 10), active = false)
        tracker.record(nowMs = 130_000, date = day, time = LocalTime.of(14, 10), active = true)
        // 摘下 3 分钟再戴上（>= 2 分钟）：算第 2 次会话
        tracker.record(nowMs = 140_000, date = day, time = LocalTime.of(14, 10), active = false)
        tracker.record(nowMs = 320_000, date = day, time = LocalTime.of(15, 10), active = true)
        tracker.record(nowMs = 350_000, date = day, time = LocalTime.of(15, 10), active = true, playingAudio = false)

        val snap = tracker.snapshot(day)
        val d = snap.days[day]!!
        assertEquals(109, d.wearSec)
        assertEquals(2, d.sessions)
        assertEquals(79, d.hourlySec[14])
        assertEquals(30, d.hourlySec[15])
        assertEquals(68, d.avgVolume)
        assertEquals(68, d.hourlyAvgVolume(14))
        assertNull(d.hourlyAvgVolume(15))
        assertEquals(85, d.volMax)
        assertEquals(30, d.volHighSec)
        assertEquals(listOf(30, 0, 30), d.volTiers.toList())
    }

    @Test fun summarizeLeavesMissingMonthlyBaselineEmpty() {
        val today = LocalDate.of(2026, 12, 28)
        val days = buildMap {
            // 昨天 1 小时，今天 2 小时 -> 日环比 +100%
            put(today.minusDays(1), DailyUsage(today.minusDays(1), wearSec = 3600, sessions = 2))
            put(today, DailyUsage(today, wearSec = 7200, sessions = 3, volSum = 50L * 1800, volSamples = 1800, volMax = 65, volTiers = intArrayOf(1800, 0, 0)))
            // 上周也有数据 -> 周环比非空
            put(today.minusDays(8), DailyUsage(today.minusDays(8), wearSec = 5400, sessions = 2))
        }
        val snap = UsageSnapshot(days = days, today = today)

        val daySum = summarizeUsage(snap, UsagePeriod.DAY, currentHour = 16)
        assertEquals(7200, daySum.totalWearSec)
        assertEquals(100, daySum.deltaPercent)
        assertEquals(24, daySum.bars.size)
        assertEquals(HealthAdvice.STEADY, daySum.advice)

        val weekSum = summarizeUsage(snap, UsagePeriod.WEEK)
        assertEquals(7, weekSum.bars.size)
        assertNotNull(weekSum.deltaPercent)

        // 没有前 30 天数据时不显示环比
        val monthSum = summarizeUsage(snap, UsagePeriod.MONTH)
        assertEquals(30, monthSum.bars.size)
        assertNull(monthSum.previousWearSec)
        assertNull(monthSum.deltaPercent)
    }

    @Test fun usageSummaryFollowsDurationAndPersonalVolumeBaseline() {
        val today = LocalDate.of(2026, 12, 28)
        // 佩戴不足 5 分钟时保持记录中
        val pending = summarizeUsage(
            UsageSnapshot(mapOf(today to DailyUsage(today, wearSec = 45, sessions = 1)), today = today),
            UsagePeriod.DAY,
        )
        assertEquals(HealthAdvice.PENDING, pending.advice)

        // 单日高百分比（84%）但没有个人基线时，不按绝对百分比判偏高，保持平稳
        val singleHighNoBaseline = summarizeUsage(
            UsageSnapshot(mapOf(today to DailyUsage(today, wearSec = 3600, volSum = 84L * 1800, volSamples = 1800, volMax = 92)), today = today),
            UsagePeriod.DAY,
        )
        assertNull(singleHighNoBaseline.baselineVolume)
        assertEquals(HealthAdvice.STEADY, singleHighNoBaseline.advice)

        // 建立 4 天历史基线（平时 50%），今日升至 68%（高于加权基线 >= 8）-> HIGHER_VOLUME
        val baselineDays = mapOf(
            today.minusDays(4) to DailyUsage(today.minusDays(4), wearSec = 3600, volSum = 50L * 3600, volSamples = 3600, volMax = 55),
            today.minusDays(3) to DailyUsage(today.minusDays(3), wearSec = 3600, volSum = 50L * 3600, volSamples = 3600, volMax = 55),
            today.minusDays(2) to DailyUsage(today.minusDays(2), wearSec = 3600, volSum = 50L * 3600, volSamples = 3600, volMax = 55),
            today.minusDays(1) to DailyUsage(today.minusDays(1), wearSec = 3600, volSum = 50L * 3600, volSamples = 3600, volMax = 55),
            today to DailyUsage(today, wearSec = 3600, volSum = 68L * 1800, volSamples = 1800, volMax = 76),
        )
        val higher = summarizeUsage(UsageSnapshot(baselineDays, today = today), UsagePeriod.DAY)
        assertEquals(52, higher.baselineVolume)
        assertEquals(16, higher.volumeVsBaseline)
        assertEquals(HealthAdvice.HIGHER_VOLUME, higher.advice)

        // 仅佩戴偏久（5 小时）
        val longUse = summarizeUsage(
            UsageSnapshot(mapOf(today to DailyUsage(today, wearSec = 5 * 3600, volSum = 48L * 3600, volSamples = 3600, volMax = 55)), today = today),
            UsagePeriod.DAY,
        )
        assertEquals(HealthAdvice.LONG, longUse.advice)

        // 佩戴偏久且音量高于个人基线
        val bothDays = baselineDays + (today to DailyUsage(today, wearSec = 5 * 3600, volSum = 68L * 1800, volSamples = 1800, volMax = 76))
        val both = summarizeUsage(UsageSnapshot(bothDays, today = today), UsagePeriod.DAY)
        assertEquals(HealthAdvice.BOTH, both.advice)
    }

    @Test fun eitherEarCountsWithoutKnowingLeftOrRight() {
        assertTrue(worn(AapMessage.EarDetection(PodPlacement.IN_EAR, PodPlacement.IN_CASE)))
        assertTrue(worn(AapMessage.EarDetection(PodPlacement.IN_CASE, PodPlacement.IN_EAR)))
        assertFalse(worn(AapMessage.EarDetection(PodPlacement.IN_CASE, PodPlacement.IN_CASE)))
        assertFalse(worn(null))
    }

    @Test fun removalBeforeFirstPollCountsTailAndKeepsFractionalTicks() {
        val tracker = UsageTracker()
        val day = LocalDate.of(2026, 12, 28)
        tracker.record(0, day, LocalTime.NOON, true, true, 75)
        for (i in 1..19) tracker.record(i * 500L, day, LocalTime.NOON.plusNanos(i * 500_000_000L), true, true, 75)
        assertTrue(tracker.record(10_000, day, LocalTime.NOON.plusSeconds(10), false))
        val d = tracker.snapshot(day).days.getValue(day)
        assertEquals(10, d.wearSec)
        assertEquals(10, d.volSamples)
        assertEquals(75, d.avgVolume)
        tracker.clear()
        assertTrue(tracker.snapshot(day).days.isEmpty())
    }

    @Test fun midnightSplitsDurationAndVolume() {
        val tracker = UsageTracker()
        val day = LocalDate.of(2026, 12, 28)
        val next = day.plusDays(1)
        tracker.record(0, day, LocalTime.of(23, 59, 55), true, true, 85)
        tracker.record(15_000, next, LocalTime.of(0, 0, 10), true)
        val days = tracker.snapshot(next).days
        assertEquals(5, days.getValue(day).hourlySec[23])
        assertEquals(10, days.getValue(next).hourlySec[0])
        assertEquals(10, days.getValue(next).volHighSec)
        assertEquals(1, days.getValue(next).sessions)
    }

    @Test fun baselineRequiresThreeValidPlaybackDays() {
        val day = LocalDate.of(2026, 12, 28)
        val twoDays = mapOf(
            day.minusDays(1) to DailyUsage(day.minusDays(1), wearSec = 600, volSum = 50L * 600, volSamples = 600),
            day to DailyUsage(day, wearSec = 600, volSum = 80L * 600, volSamples = 600),
        )
        val s2 = summarizeUsage(UsageSnapshot(twoDays, today = day), UsagePeriod.DAY)
        assertNull(s2.baselineVolume)
        assertEquals(HealthAdvice.STEADY, s2.advice)

        val threeDays = twoDays + (day.minusDays(2) to DailyUsage(day.minusDays(2), wearSec = 600, volSum = 50L * 600, volSamples = 600))
        val s3 = summarizeUsage(UsageSnapshot(threeDays, today = day), UsagePeriod.DAY)
        assertEquals(60, s3.baselineVolume)
        assertEquals(20, s3.volumeVsBaseline)
        assertEquals(HealthAdvice.HIGHER_VOLUME, s3.advice)
    }

    @Test fun fullChargeInfoReadsLearnedCurve() {
        // 先跑一次真实学习生成编码后的放电曲线
        val saved = mutableMapOf<Boolean, String>()
        val timer = BatteryTimer({ _, l -> saved[l] }, { _, l, v -> saved[l] = v }) { _, _ -> }
        val inEar = com.yin.podsdroid.aap.AapMessage.EarDetection(
            com.yin.podsdroid.aap.PodPlacement.IN_EAR,
            com.yin.podsdroid.aap.PodPlacement.IN_EAR,
        )
        fun s(level: Int, charging: Boolean = false) = UiState(
            aap = com.yin.podsdroid.aap.AapState(
                connection = com.yin.podsdroid.aap.AapConnection.Connected("AirPods", "AA:BB"),
                ear = inEar,
                primaryLeft = true,
                battery = com.yin.podsdroid.aap.AapMessage.Battery(
                    com.yin.podsdroid.aap.PodBattery(level, charging),
                    com.yin.podsdroid.aap.PodBattery(level, charging),
                    null,
                ),
                controls = mapOf(com.yin.podsdroid.aap.Aap.Ctl.LISTENING_MODE to 2),
                info = com.yin.podsdroid.aap.AapMessage.DeviceInfo("AirPods", "A3441", null, null, null, null, null, null, null, null, null),
            ),
        )
        var now = 0L
        for (l in 100 downTo 60) { timer.update(s(l), now); now += 180_000 }
        timer.update(s(60, charging = true), now)

        val info = fullChargeInfo("A3441", saved[true], saved[false])
        assertNotNull(info)
        assertTrue(info!!.hasLearned)
        assertEquals(300, info.officialAncMin)
        assertTrue(info.leftAncMin!! in 270..330)
        assertTrue(info.leftByMode!![0] > info.leftByMode[1])
    }
}
