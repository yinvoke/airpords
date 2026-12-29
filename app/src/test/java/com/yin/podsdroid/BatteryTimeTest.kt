package com.yin.podsdroid

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.PodBattery
import com.yin.podsdroid.aap.PodPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTimeTest {
    /** 从 [from] 用到 [to]，每 1% 的用时长短不一；尾数是 5 的那一格里换过一次模式 */
    private fun cells(from: Int, to: Int, scale: Double = 1.0, mode: (Int) -> Int) = (from downTo to + 1).associateWith { l ->
        val t = scale * (150 + l * .6 + 20 * ((l * 37) % 11 - 5))
        DoubleArray(4).also {
            val m = mode(l)
            if (l % 10 == 5) { it[m] = t * .6; it[(m + 1) % 4] = t * .4 } else it[m] = t
        }
    }

    private fun near(expected: Double, actual: Double?) = assertEquals(expected, actual!!, expected * 1e-9)

    /** 依次用两次、再来一次中途变快的，和算法参考实现算出的预期值比 */
    private fun check(model: String, first: List<Double>, second: List<Double>, third: List<Double>, faster: Double) {
        val c = DischargeCurve(model)
        val one = cells(100, 55) { 1 }
        assertNull(c.remaining(96, one.filterKeys { it > 96 }))
        near(first[0], c.remaining(95, one.filterKeys { it > 95 }))
        near(first[1], c.remaining(55, one, 0))
        near(first[2], c.remaining(55, one, 1, doubleArrayOf(.0, 60.0, .0, .0)))
        assertTrue(c.learn(one))
        near(first[3], c.remaining(100, emptyMap(), 0))
        near(first[4], c.remaining(100, emptyMap(), 3))

        val two = cells(98, 8, .8) { intArrayOf(1, 2, 0, 3)[(it / 12) % 4] }
        val mid = two.filterKeys { it > 40 }
        second.forEachIndexed { mode, v -> near(v, c.remaining(40, mid, mode)) }
        c.learn(two)
        val again = DischargeCurve.decode(c.encode(), model)
        third.forEachIndexed { mode, v -> near(v, again.remaining(100, emptyMap(), mode)) }
        near(faster, c.remaining(60, cells(90, 75) { 1 } + cells(75, 60, .4) { 1 }))
    }

    @Test fun matchesReferenceFromOfficialHours() {
        check(
            "A3441", listOf(17450.3078799518, 13680.46844025973, 9711.763171614093, 25695.482576117767, 18353.916125798405),
            listOf(6971.394761264803, 5359.086892868795, 5600.634856775933, 5375.727688723194),
            listOf(20389.707456911627, 15864.662297649376, 16501.810644092646, 16137.868444286465), 4223.173261305423,
        )
    }

    @Test fun matchesReferenceWithoutOfficialHours() {
        check(
            "A0000", listOf(17642.86238532109, 11762.573248407643, 9742.144373673036, 22339.73549504889, 18616.446245874078),
            listOf(6154.646205530807, 5575.104749610312, 5732.506613597255, 5530.759173720208),
            listOf(17489.987407173085, 15884.985428405786, 16133.049499912193, 15905.204871949543), 4260.6097518730385,
        )
    }

    /** 认识的型号都要有官方数据：1% 用 1 分钟，有官方数据时预估会比单看这几格长 */
    @Test fun everyKnownModelHasOfficialHours() {
        val fast = (100 downTo 91).associateWith { doubleArrayOf(.0, 60.0, .0, .0) }
        val alone = DischargeCurve("A0000").remaining(90, fast)!!
        val missing = (1000..3999).map { "A$it" }.filter { AirPodsModels.nameOf(it) != null && DischargeCurve(it).remaining(90, fast)!! < alone * 1.1 }
        assertEquals(emptyList<String>(), missing)
    }

    @Test fun brokenRecordMeansNotLearned() {
        for (s in listOf(null, "", "1;2;3;4", "NaN;0;0;0", ";;;|;;", "x|50;1,2;101,1,1,1,1")) {
            assertNull(BudTimer("A3441", s) { _, _ -> }.left(1))
        }
    }

    @Test fun roundsToTwentyMinutesAtAllDurations() {
        assertEquals(20, shownMinutes(29.99, null))
        assertEquals(40, shownMinutes(30.0, null))
        assertEquals(40, shownMinutes(49.99, null))
        assertEquals(60, shownMinutes(50.0, null))
        assertEquals(60, shownMinutes(69.99, null))
        assertEquals(80, shownMinutes(70.0, null))
        assertEquals(140, shownMinutes(137.0, null))
        assertEquals(1180, shownMinutes(1185.0, null))
    }

    @Test fun holdsNearBoundariesExceptAtTwentyMinuteCutoff() {
        assertEquals(0, shownMinutes(15.0, null))
        assertEquals(0, shownMinutes(19.99, 20))
        assertEquals(20, shownMinutes(20.0, 0))
        assertEquals(40, shownMinutes(25.0, 40))
        assertEquals(20, shownMinutes(24.99, 40))
        assertEquals(60, shownMinutes(75.0, 60))
        assertEquals(80, shownMinutes(75.01, 60))
        assertEquals(140, shownMinutes(137.0, 135))
    }

    private val saved = mutableMapOf<Boolean, String>()
    private fun timer(store: MutableMap<Boolean, String> = saved) =
        BatteryTimer({ _, left -> store[left] }, { _, left, v -> store[left] = v }) { _, _ -> }
    private val inEar = AapMessage.EarDetection(PodPlacement.IN_EAR, PodPlacement.IN_EAR)

    private fun state(left: Int, right: Int, charging: Boolean = false, ear: AapMessage.EarDetection? = inEar, mode: Int = 2) = UiState(
        aap = AapState(
            connection = AapConnection.Connected("AirPods", "00:00:00:00:00:00"), ear = ear, primaryLeft = true,
            battery = AapMessage.Battery(PodBattery(left, charging), PodBattery(right, charging), null),
            controls = mapOf(Aap.Ctl.LISTENING_MODE to mode),
            info = AapMessage.DeviceInfo("AirPods", "A3441", null, null, null, null, null, null, null, null, null),
        ),
    )

    private fun left(t: BatteryTime?) = (t!!.left.time as EarTime.Left).minutes

    /** 两只一起从 [from] 用到 [to]，每 1% 用 [step] 毫秒 */
    private fun BatteryTimer.use(from: Int, to: Int, start: Long, step: Long = 180_000): Long {
        var now = start
        for (l in from downTo to) { update(state(l, l), now); now += step }
        return now
    }

    @Test fun showsAfterSomeUseThenGetsAccurate() {
        val t = timer()
        assertTrue(t.update(state(100, 100), 0)!!.needsUse)
        // 老化的耳机 2 分钟掉 1%，满电只有 3 小时出头。刚戴上的头一格不算，所以掉到 95 时才走完 4 格
        fun drain(from: Int, to: Int, start: Long) = t.use(from, to, start, 120_000)
        var now = drain(100, 95, 0)
        val waiting = t.update(state(95, 95), now - 1)!!
        assertTrue(waiting.needsUse && waiting.left.byMode == null && waiting.left.full == null)
        now = drain(94, 91, now)
        val shown = t.update(state(90, 90), now)!!
        assertTrue("$shown", left(shown) in 180..240 && shown.left.rough && !shown.needsUse)
        now = drain(89, 40, now)
        t.update(state(40, 40, charging = true), now)
        // 学过一次，充好电马上就有
        assertTrue(t.update(state(100, 100), now)!!.left.let { it.time is EarTime.Left && it.rough })
        now = drain(100, 30, now)
        val done = t.update(state(30, 30, charging = true), now)!!.left
        // 两次学习后约 213 分钟，按 20 分钟一档取整到 220。
        assertEquals(220, done.full)
        assertTrue("$done", !done.rough)
    }

    @Test fun followsModeAndWearing() {
        val t = timer()
        assertNull(t.update(UiState(), 0))
        val now = t.use(100, 60, 0)
        val now60 = t.update(state(60, 60), now)!!
        assertTrue("$now60", left(now60) in 150..180)
        assertEquals(30, now60.left.perTen)
        assertNull(now60.left.full)
        // 关闭降噪更省电，换的那一刻就变
        val off = t.update(state(60, 60, mode = 1), now)!!
        assertTrue(left(off) in 210..270)
        // 详细页里事先写的和真换过去看到的一样
        assertEquals(left(off), now60.left.byMode!![0])

        // 摘下、充电时不显示；充过电再戴上，马上就有
        val out = AapMessage.EarDetection(PodPlacement.IN_CASE, PodPlacement.IN_CASE)
        assertEquals(EarTime.NotWorn, t.update(state(60, 60, ear = out), now)!!.left.time)
        val charging = t.update(state(60, 60, charging = true, ear = out), now)!!.left
        assertEquals(EarTime.Charging, charging.time)
        assertNull(charging.byMode)
        assertTrue("$charging", charging.full!! in 270..330)
        assertTrue(left(t.update(state(100, 100), now + 1)) in 270..330)
        // App 重新打开后也还在
        assertTrue(left(timer().update(state(100, 100), 0)) in 270..330)
    }

    @Test fun continuesAfterRestart() {
        val now = timer().use(100, 80, 0)
        val t = timer()
        assertTrue(t.update(state(80, 80), now)!!.left.time is EarTime.Left)
    }

    @Test fun bothEarsAndAllModesUseTwentyMinuteSteps() {
        val t = timer()
        val now = t.use(100, 60, 0)
        t.update(state(60, 60, charging = true), now)
        val estimate = t.update(state(50, 10), now)!!
        assertEquals(EarTime.Left(140), estimate.left.time)
        assertEquals(EarTime.Left(20), estimate.right.time)
        assertEquals(140, estimate.left.byMode!![DischargeCurve.ANC])
        assertEquals(20, estimate.right.byMode!![DischargeCurve.ANC])
        assertTrue((estimate.left.byMode + estimate.right.byMode).all { it % 20 == 0 })
        // 右耳切到关闭降噪能多用一档，提前算出的结果和实际切换一致。
        assertEquals(40, estimate.right.byMode[0])
        assertEquals(EarTime.Left(40), t.update(state(50, 10, mode = 1), now)!!.right.time)

        val full = fullChargeInfo("A3441", saved[true], saved[false])!!
        assertEquals(estimate.left.full, full.leftAncMin)
        assertEquals(estimate.right.full, full.rightAncMin)
        assertTrue((full.leftByMode!! + full.rightByMode!!).all { it % 20 == 0 })
    }

    @Test fun earsAreSeparate() {
        val t = timer()
        val now = t.use(100, 80, 0)
        t.update(state(80, 80, charging = true), now)
        val both = t.update(state(80, 20), now)!!
        assertTrue("$both", left(both) in 210..240 && (both.right.time as EarTime.Left).minutes in 50..60)
        // 右耳放回盒里，左耳不受影响
        val leftOnly = AapMessage.EarDetection(PodPlacement.IN_EAR, PodPlacement.IN_CASE)
        val one = state(80, 20, ear = leftOnly)
        val alone = t.update(one, now)!!
        assertEquals(both.left, alone.left)
        assertEquals(EarTime.NotWorn, alone.right.time)
        // 不知道主耳在哪边，分不清戴着的是哪只
        val unsure = t.update(one.copy(aap = one.aap.copy(primaryLeft = null)), now)!!
        assertNull(unsure.left.time)
        assertNull(unsure.right.time)
    }

    /** 学过一次、又从 90 用到 80 的耳机，开着降噪约 3 分钟掉 1% */
    private fun learned(): Pair<BatteryTimer, Long> {
        val t = timer()
        val now = t.use(100, 60, 0)
        t.update(state(60, 60, charging = true), now)
        return t to t.use(90, 80, now)
    }

    @Test fun frozenForHoursThenOneReport() {
        val (t, now) = learned()
        val later = now + 3 * 3_600_000
        assertTrue(left(t.update(state(79, 79), later)) in 210..270)
        // 这段时间也不能带偏曲线
        t.update(state(79, 79, charging = true), later)
        assertTrue(left(t.update(state(100, 100), later)) in 270..330)
    }

    @Test fun frozenReportsArrivingTogether() {
        val (t, now) = learned()
        var at = now + 62 * 60_000
        var last: BatteryTime? = null
        for (l in 79 downTo 60) { last = t.update(state(l, l), at); at += 5 }
        assertTrue("$last", left(last) in 150..210)
        // 一起到的只有两格时平分，照样记
        val (t2, now2) = learned()
        t2.update(state(79, 79), now2 + 180_000)
        assertTrue(left(t2.update(state(78, 78), now2 + 180_005)) in 210..270)
    }

    @Test fun levelBouncingBackKeepsWhatWasRecorded() {
        val bud = BudTimer("A0000", null) { _, _ -> }
        fun at(level: Int) = bud.update(BudNow(level, charging = false, worn = true))
        at(100)
        for (l in 99 downTo 80) { bud.pass(if (l == 80) 400.0 else 180.0, 1); at(l) }
        for (l in listOf(81, 80, 79)) { bud.pass(60.0, 1); at(l) }
        assertTrue(bud.encode(), ";81,0.0,400.0,0.0,0.0" in bud.encode())
        assertEquals(220.8, bud.left(1)!! / 60, .1)
    }

    @Test fun diagnosticsAllowCheckingTheEstimate() {
        val lines = mutableListOf<String>()
        val t = BatteryTimer({ _, _ -> null }, { _, _, _ -> }) { _, short -> short?.let(lines::add) }
        val now = t.use(100, 81, 0)
        t.update(state(80, 80, mode = 1), now)
        assertTrue("$lines", lines.any { it.matches(Regex("""L 80% mode=1 left=\d+ anc=\d+ min=0/30/0/0""")) })
    }

    @Test fun timeOffEarIsNotCounted() {
        val t = timer()
        var now = t.use(100, 80, 0)
        // 和同样读到 79%、但立即恢复的结果比，排除电量变化和上次显示档位的影响。
        val expected = timer(saved.toMutableMap()).update(state(79, 79), now)!!
        val out = AapMessage.EarDetection(PodPlacement.OUT_OF_EAR, PodPlacement.OUT_OF_EAR)
        t.update(state(80, 80, ear = out), now)
        now += 5 * 3_600_000
        assertEquals(expected, t.update(state(79, 79), now))
    }

    @Test fun disabledSettingPausesAndHidesEstimate() {
        val t = timer()
        var now = t.use(100, 80, 0)
        assertTrue(t.update(state(80, 80), now)!!.left.time is EarTime.Left)
        val expected = timer(saved.toMutableMap()).update(state(79, 79), now)!!
        // 关闭开关后返回 null，且关着期间的时间不计入放电统计
        assertNull(t.update(state(80, 80).copy(settings = Settings(batteryTime = false)), now))
        now += 5 * 3_600_000
        assertNull(t.update(state(79, 79).copy(settings = Settings(batteryTime = false)), now))
        // 重新开启后立刻恢复估算，没有被关闭期间的 5 小时拉偏
        assertEquals(expected, t.update(state(79, 79), now))
    }
}
