package com.yin.podsdroid

import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.ble.CaseIdentity
import com.yin.podsdroid.ble.CaseProtocol
import com.yin.podsdroid.ble.CaseProtocol.Reply
import com.yin.podsdroid.ble.CaseSighting
import com.yin.podsdroid.ble.Nearness
import com.yin.podsdroid.ble.Trend
import com.yin.podsdroid.ble.TrendFinder
import com.yin.podsdroid.ble.caseFromBroadcast
import com.yin.podsdroid.ble.isOwnCase
import com.yin.podsdroid.ble.nearness
import com.yin.podsdroid.ble.pickCase
import com.yin.podsdroid.ble.smoothSignal
import com.yin.podsdroid.ble.steady
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot

class FindTest {
    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    // 下面的字节都是 2026-12-22 从 AirPods 5 充电盒上收到的
    @Test fun parsesRepliesCapturedFromTheCase() {
        assertEquals(Reply.Product(0x004C, 0x2035), CaseProtocol.parse(hex("03 08 4C 00 00 00 35 20 00 00")))
        assertEquals(Reply.Firmware(91), CaseProtocol.parse(hex("0A 08 00 02 5B 00")))
        assertEquals(Reply.Result(CaseProtocol.SOUND_START, 0), CaseProtocol.parse(hex("02 03 00 03 00 00")))
        assertEquals(Reply.Result(CaseProtocol.SOUND_STOP, 0), CaseProtocol.parse(hex("02 03 01 03 00 00")))
        assertEquals(Reply.SoundDone, CaseProtocol.parse(hex("03 03")))
    }

    @Test fun brokenRepliesAreIgnored() {
        assertNull(CaseProtocol.parse(ByteArray(0)))
        assertNull(CaseProtocol.parse(hex("03")))
        assertNull(CaseProtocol.parse(hex("03 08 4C 00")))
        assertNull(CaseProtocol.parse(hex("02 03 00 03")))
        assertNull(CaseProtocol.parse(hex("0C 08 02")))
    }

    @Test fun commandsAreLittleEndian() {
        assertArrayEquals(hex("00 03"), CaseProtocol.command(CaseProtocol.SOUND_START))
        assertArrayEquals(hex("01 03"), CaseProtocol.command(CaseProtocol.SOUND_STOP))
    }

    @Test fun advertTellsWhetherTheOwnerIsNear() {
        assertEquals(false, CaseProtocol.nearOwner(hex("01 00 AA 61 C5 49")))
        assertEquals(true, CaseProtocol.nearOwner(hex("01 01 6E 00")))
        assertNull(CaseProtocol.nearOwner(hex("02 00 AA")))
        assertNull(CaseProtocol.nearOwner(hex("01")))
        assertNull(CaseProtocol.nearOwner(null))
    }

    private val mine = CaseIdentity("A3441", 91)

    @Test fun onlyTheMatchingCaseIsOwn() {
        assertTrue(isOwnCase(0x2035, 91, mine))
        assertTrue(isOwnCase(0x2035, null, mine))
        assertFalse(isOwnCase(0x2035, 88, mine))
        // 别的产品编号不可能是 AirPods 5 的充电盒；反过来，AirPods 5 的充电盒也不会是 Pro 3 用户的
        assertFalse(isOwnCase(0x2027, 91, mine))
        assertFalse(isOwnCase(0x2035, 91, CaseIdentity("A3063", 91)))
        // 两边都没核对过的型号放行，固件不作数
        assertTrue(isOwnCase(0x2027, 88, CaseIdentity("A3063", 91)))
    }

    // 兼容模式：没有设备信息，只有广播里的型号编号
    @Test fun broadcastTellsWhichCaseIsOwn() {
        val airPods5 = caseFromBroadcast(0x3020, null)!!
        assertTrue(isOwnCase(0x2035, 91, airPods5))
        assertFalse(isOwnCase(0x2027, 91, airPods5))
        // 别的型号，包括不认识的，都不会去响 AirPods 5 的充电盒
        for (id in listOf(0x2720, 0x2420, 0x1420, 0x1B20, 0x7F20)) assertFalse(isOwnCase(0x2035, 91, caseFromBroadcast(id, null)!!))
        // 充电盒没有扬声器的型号，页面上不放这一行；不认识的当作能响
        for (id in listOf(0x0220, 0x0F20, 0x1320, 0x1920, 0x0E20, 0x0A20, 0x1F20)) {
            assertFalse(AirPodsModels.caseHasSpeaker(caseFromBroadcast(id, null)!!.model))
        }
        for (id in listOf(0x3020, 0x2720, 0x2420, 0x1420, 0x1B20, 0x7F20)) {
            assertTrue(AirPodsModels.caseHasSpeaker(caseFromBroadcast(id, null)!!.model))
        }
    }

    @Test fun passersByAreNotTakenForTheOwnHeadset() = runBlocking {
        val seen = flow {
            for (model in listOf(1, 2, null, 2, 1)) { emit(model); delay(40) }
            // 一直是同一个，重复报也不重新算
            repeat(12) { emit(3); delay(40) }
        }
        assertEquals(listOf(3), seen.steady(300).toList())
    }

    @Test fun broadcastNeverReplacesDeviceInfo() {
        assertNull(caseFromBroadcast(0x2720, mine))
        val guessed = caseFromBroadcast(0x2720, null)!!
        assertEquals(guessed, CaseIdentity.decode(guessed.encode()))
        assertNull(caseFromBroadcast(0x2720, guessed))
        // 上次认错了，可以改过来
        assertEquals(caseFromBroadcast(0x3020, null), caseFromBroadcast(0x3020, guessed))
    }

    @Test fun caseIdentitySurvivesStorage() {
        assertEquals(mine, CaseIdentity.of("A3441", "91.3431046004000000.29"))
        for (c in listOf(mine, CaseIdentity("A3063", null))) assertEquals(c, CaseIdentity.decode(c.encode()))
        assertNull(CaseIdentity.decode(null))
        assertNull(CaseIdentity.decode(""))
        assertNull(CaseIdentity.of(null, "91.1"))
    }

    private fun seen(address: String, rssi: Int, nearOwner: Boolean = false, at: Long = 10_000) = CaseSighting(address, rssi, nearOwner, at)
    private fun pick(vararg s: CaseSighting, rejected: Set<String> = emptySet(), scanningFor: Long = 8_000) =
        pickCase(s.toList(), rejected, now = 11_000, scanningFor = scanningFor)?.address

    @Test fun strongestCaseWinsAndWeakOnesStaySilent() {
        assertEquals("a", pick(seen("a", -60), seen("b", -70)))
        assertEquals("b", pick(seen("a", -60), seen("b", -70), rejected = setOf("a")))
        assertNull(pick(seen("a", -76), seen("b", -89)))
        assertNull(pick(seen("a", -40, at = -5_000)))
        // 主人在旁边的不会响，排在后面
        assertEquals("b", pick(seen("a", -40, nearOwner = true), seen("b", -70)))
        assertEquals("a", pick(seen("a", -40, nearOwner = true)))
    }

    @Test fun waitsForQuietAdvertisersUnlessTheCaseIsRightHere() {
        assertNull(pick(seen("a", -60), scanningFor = 1_000))
        assertEquals("a", pick(seen("a", -35), scanningFor = 1_000))
        assertNull(pick(seen("a", -35, nearOwner = true), scanningFor = 1_000))
    }

    // 2026-12-22 真机上遇到过：旁边一个 -49 的配件怎么也连不上，自己的充电盒是 -52
    @Test fun unreachableNeighbourDoesNotBlockTheCase() {
        val s = listOf(seen("stranger", -49), seen("mine", -52))
        fun next(failures: Map<String, Int> = emptyMap(), own: String? = null, scanningFor: Long = 8_000) =
            pickCase(s, emptySet(), 11_000, scanningFor, failures, own)?.address
        assertEquals("stranger", next())
        assertEquals("mine", next(failures = mapOf("stranger" to 1)))
        assertEquals("stranger", next(failures = mapOf("stranger" to 1, "mine" to 2)))
    }

    @Test fun rememberedCaseIsTheOnlyOneTried() {
        val stranger = seen("stranger", -40)
        fun next(vararg s: CaseSighting, scanningFor: Long = 8_000, rejected: Set<String> = emptySet()) =
            pickCase(s.toList(), rejected, 11_000, scanningFor, mapOf("mine" to 5), own = "mine")?.address
        // 看到就连，不用等，连不上过、信号弱也不换别的
        assertEquals("mine", next(stranger, seen("mine", -90), scanningFor = 100))
        // 看到过但这会儿没声了，或者它不肯响：都不去碰别人的
        assertNull(next(stranger, seen("mine", -60, at = -5_000)))
        assertNull(next(stranger, seen("mine", -60), rejected = setOf("mine")))
        // 还没看到：先等它，等过了才认别的（可能换了地址）
        assertNull(next(stranger, scanningFor = 6_000))
        assertEquals("stranger", next(stranger, scanningFor = 7_000))
    }

    @Test fun afterRingingOnlyTheSameCaseIsLookedFor() {
        val twin = seen("twin", -45)
        fun next(vararg s: CaseSighting) = pickCase(s.toList(), emptySet(), 11_000, 30_000, own = "mine", only = true)?.address
        // 走出范围了，等多久都不去响别人的；回到范围里就接着找它
        assertNull(next(twin))
        assertEquals("mine", next(twin, seen("mine", -92)))
    }

    private class FakeVolume(override var volume: Int, var output: String?) : LoudVolume.Io {
        override var saved: LoudVolume.Saved? = null
        override val max = 150
        override fun playsOn(address: String) = output == address
    }

    @Test fun volumeGoesToMaxAndComesBack() {
        val io = FakeVolume(60, "buds")
        val v = LoudVolume(io)
        v.raise("buds"); assertEquals(150, io.volume)
        v.raise("buds"); assertTrue(v.restore()); assertEquals(60, io.volume); assertNull(io.saved)
        // 中途自己调低了，不再往上拉
        v.raise("buds"); io.volume = 30; v.restore(); assertEquals(30, io.volume)
    }

    @Test fun volumeWaitsForTheBudsAndNeverTouchesTheSpeaker() {
        val io = FakeVolume(60, "buds")
        LoudVolume(io).raise("buds")
        // 响到一半断开，声音回到手机喇叭；期间 App 还被杀掉过
        io.output = null; io.volume = 20
        val later = LoudVolume(io)
        assertFalse(later.restore()); assertEquals(20, io.volume)
        io.output = "buds"; io.volume = 150
        later.raise("buds"); assertTrue(later.restore()); assertEquals(60, io.volume)
        // 声音没走这副耳机时不动
        io.output = "car"; later.raise("buds"); assertEquals(60, io.volume); assertNull(io.saved)
        assertEquals(LoudVolume.Saved("A:B", 7), LoudVolume.Saved.decode(LoudVolume.Saved("A:B", 7).encode()))
        assertNull(LoudVolume.Saved.decode(null))
    }

    @Test fun findSoundGrowsEvenlyToTheEar() {
        assertEquals(0.1f, findVolume(0), 0.001f)
        assertEquals(1f, findVolume(FIND_RAMP_MS), 0.001f)
        assertEquals(1f, findVolume(60_000), 0.001f)
        // 每秒变大的倍数都一样
        val steps = (0..3).map { findVolume((it + 1) * 1_000L) / findVolume(it * 1_000L) }
        for (x in steps) assertEquals(steps[0], x, 0.01f)
        assertTrue(steps[0] > 1.7f)
        // 同一档里不变，到点才明显响一截
        assertEquals(findVolume(1_000), findVolume(1_900), 0f)
        // 写进声音数据的峰值跟着一档档变大，最后一秒最响
        val rate = 22_050
        val peaks = findPcm(rate).toList().chunked(rate).map { s -> s.maxOf { abs(it.toInt()) } }
        assertEquals(5, peaks.size)
        assertTrue((1..4).all { peaks[it] > peaks[it - 1] * 1.5 })
        assertTrue(peaks.last() > 28_000)
    }

    @Test fun nearnessDoesNotFlickerAtTheEdge() {
        assertEquals(Nearness.VERY_NEAR, nearness(-50, null))
        assertEquals(Nearness.NEAR, nearness(-58, null))
        assertEquals(Nearness.AROUND, nearness(-70, null))
        assertEquals(Nearness.FAR, nearness(-85, null))
        assertEquals(Nearness.AROUND, nearness(-61, Nearness.AROUND))
        assertEquals(Nearness.NEAR, nearness(-58, Nearness.AROUND))
        assertEquals(Nearness.NEAR, nearness(-64, Nearness.NEAR))
        assertEquals(Nearness.AROUND, nearness(-66, Nearness.NEAR))
        assertEquals(Nearness.FAR, nearness(-90, Nearness.NEAR))
        assertEquals(Nearness.VERY_NEAR, nearness(-40, Nearness.FAR))
        assertEquals(Nearness.NEAR, nearness(-52, Nearness.NEAR))
        assertEquals(Nearness.VERY_NEAR, nearness(-51, Nearness.NEAR))
        assertEquals(Nearness.VERY_NEAR, nearness(-57, Nearness.VERY_NEAR))
        assertEquals(Nearness.NEAR, nearness(-58, Nearness.VERY_NEAR))
        assertEquals(Nearness.FAR, nearness(-75, Nearness.FAR))
    }

    @Test fun everyCloserLevelIsDrawnBigger() {
        val sizes = Nearness.entries.map { it.closeness }
        assertTrue(sizes.zipWithNext().all { (nearer, farther) -> nearer > farther })
        assertEquals(1f, sizes.first(), 0f)
        assertEquals(0f, sizes.last(), 0f)
    }

    /** 每 0.2 秒读一次，[rssi] 给出第几秒的强度；返回每次读完的提示 */
    private fun walk(finder: TrendFinder, seconds: Int, from: Int = 0, rssi: (Float) -> Int) =
        (0 until seconds * 5).map { finder.hear(rssi(it / 5f), from * 1_000L + it * 200L) }

    @Test fun trendSaysWhetherTheWalkIsGoingTheRightWay() {
        val f = TrendFinder()
        // 上下各跳 2 dBm
        fun noise(t: Float) = if ((t * 5).toInt() % 2 == 0) 2 else -2
        assertTrue(walk(f, 10) { -70 + noise(it) }.all { it == null })
        val closer = walk(f, 10, from = 10) { (-70 + it * 1.5f).toInt() + noise(it) }
        assertEquals(Trend.CLOSER, closer.last())
        assertFalse(Trend.AWAY in closer)
        // 掉头往回走，几秒内改口
        val away = walk(f, 10, from = 20) { (-55 - it * 1.5f).toInt() + noise(it) }
        assertEquals(Trend.AWAY, away[34])
        assertEquals(Trend.AWAY, away.last())
        // 停下来，提示收起
        assertNull(walk(f, 8, from = 30) { -70 + noise(it) }.last())
    }

    @Test fun trendSurvivesAReconnectAndOneBadReading() {
        val f = TrendFinder()
        assertTrue(walk(f, 8) { if (it == 6f) -90 else -65 }.all { it == null })
        assertEquals(Trend.CLOSER, walk(f, 8, from = 8) { (-65 + it * 2).toInt() }.last())
        // 断开 4 秒再连上，头几次读数不够比，先不变
        assertEquals(Trend.CLOSER, f.hear(-49, 20_000))
        f.clear()
        assertNull(f.trend)
    }

    @Test fun oneBadReadingBarelyMovesTheSignal() {
        assertEquals(-60f, smoothSignal(null, -60), 0f)
        assertTrue(smoothSignal(-60f, -72) in -65f..-60f)
        // 真的走远了，几次之内就跟上
        var s = -55f
        repeat(15) { s = smoothSignal(s, -80) }
        assertEquals(-80f, s, 1f)
    }

    @Test fun onlyCasesWithASpeakerCanRing() {
        for (m in listOf("A3441", "A3056", "A2931", "A3048", "A3063", "A9999", null)) assertTrue("$m", AirPodsModels.caseHasSpeaker(m))
        for (m in listOf("A1523", "A2032", "A2565", "A3053", "A3531", "A2084", "A2096", "A3454")) assertFalse(m, AirPodsModels.caseHasSpeaker(m))
    }

    @Test fun placeIsSavedOnBothConnectAndDisconnect() {
        // 同一次连上（或断开）报了两遍，只记一次
        assertTrue(samePlaceEvent(lastConnected = true, lastAt = 1_000, connected = true, now = 1_200))
        assertTrue(samePlaceEvent(lastConnected = false, lastAt = 1_000, connected = false, now = 1_200))
        // 刚连上就断开，断开那次也要记
        assertFalse(samePlaceEvent(lastConnected = true, lastAt = 1_000, connected = false, now = 1_200))
        // 隔得久了是新的一次
        assertFalse(samePlaceEvent(lastConnected = true, lastAt = 1_000, connected = true, now = 17_000))
    }

    @Test fun placeSurvivesStorageAndRejectsGarbage() {
        val p = Place(12.34567, 98.7654, 1_798_000_000_000, "示例路")
        assertEquals(p, Place.decode(p.encode(), p.name))
        assertEquals("12.34567, 98.76540", p.coordinates())
        for (bad in listOf(null, "", "1,2", "91,0,1", "0,181,1", "a,b,c", "0,0,x")) assertNull(bad, Place.decode(bad, null))
    }

    @Test fun addressDropsCountryAndPostcode() {
        assertEquals("示例市示例区示例路", shortAddress("中国示例市示例区示例路 邮政编码: 123456", "中国", "123456"))
        assertEquals("1 Example Road, Sample City, CA", shortAddress("1 Example Road, Sample City, CA 12345, USA", "USA", "12345"))
        assertNull(shortAddress("中国", "中国", null))
        assertEquals("示例市示例区东边镇示例科技园4期", shortAddress("中国示例市示例区东边镇示例科技园示例科技园4期", "中国", null))
        assertEquals("示例市示例区示例路 8888 号", shortAddress("示例市示例区示例路 8888 号", "中国", null))
    }

    @Test fun onlyMainlandPointsAreShifted() {
        for ((lat, lon) in listOf(35.0 to 105.0, 45.0 to 125.0, 30.0 to 115.0, 40.0 to 80.0, 25.0 to 110.0)) {
            assertTrue(inMainlandChina(lat, lon))
            val (a, b) = streetMapPoint(lat, lon)
            val meters = hypot((a - lat) * 111_000, (b - lon) * 111_000 * cos(Math.toRadians(lat)))
            assertTrue("$lat,$lon: $meters", meters in 50.0..1_000.0)
        }
        for ((lat, lon) in listOf(0.0 to 0.0, 40.0 to -100.0, 50.0 to 10.0, 35.0 to 138.0, 36.0 to 128.0, 23.5 to 121.0, 28.0 to 77.0, 48.0 to 107.0, 21.0 to 105.0)) {
            assertEquals(lat to lon, streetMapPoint(lat, lon))
        }
    }

    @Test fun everyMapGetsAPointItUnderstands() {
        val p = Place(35.0, 105.0, 0)
        assertTrue("lat=35.0&lon=105.0&dev=1" in MapApp.AMAP.link(p, "x"))
        assertTrue("location=35.0,105.0" in MapApp.BAIDU.link(p, "x") && "coord_type=wgs84" in MapApp.BAIDU.link(p, "x"))
        assertTrue(Regex("""geo:0,0\?q=3[45]\.\d{6},105\.\d{6}\(x\)""").matches(MapApp.GOOGLE.link(p, "x")))
        // 腾讯和 Google 拿到的是同一个换算过的点
        val shifted = MapApp.GOOGLE.link(p, "x").substringAfter("q=").substringBefore("(")
        val tencent = MapApp.TENCENT.link(p, "x")
        assertEquals("qqmap://map/marker?marker=coord:$shifted;title:x;addr:x", tencent.substringBefore("&referer="))
        // 有没有配 key 都能打包，但不能空着
        assertTrue(tencent.substringAfter("&referer=").isNotEmpty())
        assertEquals("geo:0,0?q=40.000000,-100.000000(x)", MapApp.GOOGLE.link(Place(40.0, -100.0, 0), "x"))
    }
}
