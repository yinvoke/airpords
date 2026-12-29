package com.yin.podsdroid

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.MotionSample
import com.yin.podsdroid.aap.PodPlacement
import com.yin.podsdroid.aap.Sensors
import com.yin.podsdroid.aap.hex
import com.yin.podsdroid.react.GestureDetector
import com.yin.podsdroid.react.HeadAngle
import com.yin.podsdroid.react.HeadGesture
import com.yin.podsdroid.react.mayBeWorn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

class HeadGestureTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // ───────── 和耳机的收发 ─────────

    @Test fun startAndStopPackets() {
        // AirPods 5 上有人验证过的打开命令：编号 79，40 毫秒一次
        assertEquals("04 00 04 00 17 00 00 00 10 00 0D 00 42 0B 08 4F 10 02 1A 05 01 40 9C 00 00", Sensors.setInterval(79, 40_000).hex())
        assertEquals("04 00 04 00 17 00 00 00 10 00 0D 00 42 0B 08 0F 10 02 1A 05 01 00 00 00 00", Sensors.setInterval(15, 0).hex())
    }

    /** AirPods 5 (A3441) 连接时发来的原包；序列号换成了 X，朝向校正清成了 0 */
    @Test fun sensorsDeclaredByRealHeadset() {
        val motion = Aap.parse(hex(MOTION_SENSOR)) as AapMessage.SensorList
        assertEquals(mapOf(15 to "devmotion6"), motion.names)
        // 校正值不是合法的旋转：不用它
        assertNull(motion.ears)
        assertEquals(mapOf(12 to "activity", 17 to "HostLibHID"), (Aap.parse(hex(OTHER_SENSORS)) as AapMessage.SensorList).names)
        // 同一个 opcode 的应答不是声明也不是数据
        assertEquals(AapMessage.Other(0x17), Aap.parse(hex("04 00 04 00 17 00 00 00 10 00 08 00 08 03 10 01 62 02 08 0F")))
        // 被截断的不猜
        assertEquals(AapMessage.Other(0x17), Aap.parse(hex(MOTION_SENSOR.take(300))))
    }

    @Test fun earsAxisIsMirroredBetweenLeftAndRight() {
        fun ears(quaternion: String): List<Float> {
            val name = "48324854" + "72616E73666F726D6174696F6E"
            val at = MOTION_SENSOR.indexOf(name) + name.length + 14
            val packet = MOTION_SENSOR.replaceRange(at, at + 16, quaternion)
            return (Aap.parse(hex(packet)) as AapMessage.SensorList).ears!!
        }
        // 数值接近真机，两组只差镜像
        val one = ears("004800EB00A3282D")
        val other = ears("00480015005D282D")
        // 两耳连线基本沿耳机的 z 轴，两只正好相反
        assertTrue("$one", one[2] < -0.9f)
        assertTrue("$other", other[2] > 0.9f)
        // 同样的低头动作，两只耳机的陀螺仪读数相反，换算后是同一个方向
        val down = floatArrayOf(0.7f, 0.7f, 0f)
        val a = MotionSample(0, floatArrayOf(0f, 0f, -2f), down, one.toFloatArray())
        val b = MotionSample(0, floatArrayOf(0f, 0f, 2f), down, other.toFloatArray())
        assertTrue("${a.nod} ${b.nod}", a.nod > 1.5f && b.nod > 1.5f)
    }

    private fun report(version: Int, flags: Int = 0, rate: List<Int> = listOf(0, 0, 0), gravity: List<Int> = listOf(0, 1024, 0)): ByteArray {
        val r = ByteArray(if (version == 3) 49 else 47)
        r[0] = version.toByte()
        r[1] = flags.toByte()
        val time = 0x1_2345_6789L
        for (i in 0 until 8) r[3 + i] = (time shr (8 * i)).toByte()
        fun put(at: Int, v: List<Int>) = v.forEachIndexed { i, x -> r[at + i * 2] = x.toByte(); r[at + i * 2 + 1] = (x shr 8).toByte() }
        put(17, rate)
        put(35, gravity)
        return r
    }

    private fun motionPacket(service: Int, report: ByteArray): ByteArray {
        val payload = ByteArray(9) + report
        val command = byteArrayOf(0x08, service.toByte(), 0x1A, payload.size.toByte()) + payload
        val body = byteArrayOf(0x08, 0x05, 0x3A, command.size.toByte()) + command
        return hex("04 00 04 00 17 00 00 00 10 00") + byteArrayOf(body.size.toByte(), 0) + body
    }

    @Test fun motionReports() {
        for (version in listOf(3, 4, 6)) {
            val s = (Aap.parse(motionPacket(15, report(version, rate = listOf(512, -1024, 256)))) as AapMessage.Motion).samples.single()
            assertEquals(0x1_2345_6789L, s.atUs)
            // 重力沿 y：绕 y 转是摇头，绕 z 转是点头
            assertEquals(-2f, s.turn, 1e-4f)
            assertEquals(0.5f, s.nod, 1e-4f)
        }
        // 耳机标了作废、长度对不上：不算采样，但仍是动作数据，不会每个包都写进日志
        assertTrue((Aap.parse(motionPacket(15, report(4, flags = 0x80))) as AapMessage.Motion).samples.isEmpty())
        assertTrue((Aap.parse(motionPacket(15, report(4).copyOf(40))) as AapMessage.Motion).samples.isEmpty())
        // 别的传感器（例如心率）的数据不碰
        assertEquals(AapMessage.Other(0x17), Aap.parse(motionPacket(19, report(4))))
    }

    @Test fun axesFollowGravityHoweverTheEarbudSits() {
        // 耳机歪着戴：重力不正好沿某个轴。绕重力转全算摇头，不会漏一部分到点头里
        val down = floatArrayOf(0.6f, 0.75f, 0.28f)
        val s = MotionSample(0, FloatArray(3) { down[it] * 2 }, down)
        assertEquals(2f, s.turn, 0.02f)
        assertEquals(0f, s.nod, 0.02f)
        // 重力读数离谱时退回固定的轴，不会算出无穷大
        assertEquals(1f, MotionSample(0, floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, 0f)).nod, 1e-4f)
    }

    @Test fun postureRequiresAnIdentifiedModelAndMotionSupport() {
        val yes = AapMessage.Capabilities(mapOf(Aap.Cap.HEAD_GESTURES to 1))
        val no = AapMessage.Capabilities(mapOf(Aap.Cap.HEAD_GESTURES to 0))
        fun state(model: String?) = AapState(info = AapMessage.DeviceInfo(
            "AirPods", model, "Apple", null, null, null, null, null, null, null, null))
        val supported = listOf("A3050", "A3053", "A3054", "A3056", "A3055", "A3057",
            "A3531", "A3532", "A3533", "A3439", "A3440", "A3441", "A2931", "A2698", "A2699",
            "A3047", "A3048", "A3049", "A3063", "A3064", "A3065", "A3454")
        for (model in supported) {
            val device = state(model)
            assertEquals(model, PostureSupport.PENDING, device.postureSupport)
            assertTrue(model, device.copy(capabilities = yes).supportsPosture)
            assertTrue(model, device.copy(motionSensor = true).supportsPosture)
            assertFalse(model, device.copy(capabilities = no, motionSensor = true).supportsPosture)
        }
        for (model in listOf("A1523", "A1722", "A2032", "A2031", "A2564", "A2565", "A2084", "A2083",
            "A2096", "A3184", "A3058", "A3059", "A3529", "A3530", "A9999")) {
            assertEquals(model, PostureSupport.UNSUPPORTED, state(model).copy(capabilities = yes).postureSupport)
        }
        assertEquals(PostureSupport.PENDING, state(null).copy(capabilities = yes).postureSupport)
    }

    @Test fun calibrationIsScopedToTheWornHeadsetAndPrimaryEar() {
        val headset = AapState(
            connection = AapConnection.Connected("AirPods", "first"),
            info = AapMessage.DeviceInfo("AirPods", "A3441", "Apple", null, null, null, null, null, null, null, null),
            motionSensor = true,
            primaryLeft = true,
            ear = AapMessage.EarDetection(PodPlacement.IN_EAR, PodPlacement.IN_EAR),
        )
        val key = checkNotNull(headset.postureKey())
        assertNull(headset.copy(ear = AapMessage.EarDetection(PodPlacement.OUT_OF_EAR, PodPlacement.OUT_OF_EAR)).postureKey())
        assertNull(headset.copy(connection = AapConnection.Idle).postureKey())
        assertNull(headset.copy(motionSensor = false).postureKey())
        assertEquals(key, headset.copy(connection = AapConnection.Connected("Renamed", "first")).postureKey())
        assertFalse(key == headset.copy(connection = AapConnection.Connected("AirPods", "second")).postureKey())
        assertFalse(key == headset.copy(primaryLeft = false).postureKey())
        assertFalse(key == headset.copy(primaryLeft = null).postureKey())
    }

    @Test fun whichHeadsets() {
        assertTrue(AirPodsModels.newMotion("A3441"))
        assertFalse(AirPodsModels.newMotion("A3048"))
        assertFalse(AirPodsModels.canReadHead("A2565"))
        assertTrue(AirPodsModels.canReadHead(null))
        assertEquals(79, Sensors.startOrder(newStyle = true).first())
        assertEquals(16, Sensors.startOrder(newStyle = false).first())
        assertTrue(mayBeWorn(null))
        assertTrue(mayBeWorn(AapMessage.EarDetection(PodPlacement.IN_CASE, PodPlacement.IN_EAR)))
        assertFalse(mayBeWorn(AapMessage.EarDetection(PodPlacement.OUT_OF_EAR, PodPlacement.IN_CASE)))
    }

    // ───────── 认出点头和摇头 ─────────

    /**
     * 模拟一段动作：来回 [cycles] 次，每次 [periodMs]，幅度左右（上下）各 [degrees] 度。
     * @param everyMs 采样间隔，@param phaseMs 第一次采样落在动作的哪一刻
     * @param leak 头不会只绕一个轴转，另一个方向总会带上一点
     */
    private fun play(
        nod: Boolean, degrees: Double, periodMs: Int, cycles: Double, everyMs: Int, phaseMs: Int = 0, leak: Double = 0.2,
    ): HeadGesture? {
        val d = GestureDetector()
        var t = phaseMs
        while (t < periodMs * cycles) {
            val v = Math.toRadians(degrees) * 2 * PI * 1000 / periodMs * cos(2 * PI * t / periodMs)
            d.add(t.toLong(), (if (nod) v else v * leak).toFloat(), (if (nod) v * leak else v).toFloat())?.let { return it }
            t += everyMs
        }
        return null
    }

    @Test fun nodAndShakeAtNormalRate() {
        for (period in listOf(400, 550, 700, 850)) {
            assertEquals("点头 $period", HeadGesture.NOD, play(nod = true, 12.0, period, 2.5, 40))
            assertEquals("摇头 $period", HeadGesture.SHAKE, play(nod = false, 15.0, period, 2.5, 40))
        }
    }

    @Test fun whileRingingOnlyFiveSamplesASecond() {
        // 采样落在动作的什么时刻全凭运气：从每个起点都试一遍，绝大多数要能认出来，而且一次都不能认反
        var hit = 0
        var total = 0
        for (nod in listOf(true, false)) for (period in listOf(500, 600, 700, 800)) for (phase in 0 until 200 step 20) {
            val got = play(nod, 14.0, period, 4.0, 200, phase)
            total++
            if (got != null) {
                hit++
                assertEquals(if (nod) HeadGesture.NOD else HeadGesture.SHAKE, got)
            }
        }
        assertTrue("$hit / $total", hit >= total * 9 / 10)
    }

    @Test fun ordinaryMovementsAreNotGestures() {
        // 低头看一眼手机再抬起来、转头看一眼再转回来
        assertNull(play(nod = true, 30.0, 900, 1.0, 40))
        assertNull(play(nod = false, 45.0, 1000, 1.0, 40))
        // 走路时头跟着晃：很快但幅度很小
        assertNull(play(nod = true, 2.0, 520, 20.0, 40))
        // 斜着晃，分不清是点头还是摇头
        assertNull(play(nod = true, 12.0, 600, 4.0, 40, leak = 0.95))
        // 隔很久才动一下的不连着算
        val d = GestureDetector()
        repeat(6) { i -> assertNull(d.add(i * 1500L, if (i % 2 == 0) 2f else -2f, 0f)) }
        // 朝一个方向慢慢转过去
        repeat(100) { i -> assertNull(d.add(20_000L + i * 40, 0f, 1.5f)) }
    }

    @Test fun startsOverAfterEachGesture() {
        val d = GestureDetector()
        val found = (0 until 200).mapNotNull { i -> d.add(i * 40L, (3 * cos(2 * PI * i * 40 / 600)).toFloat(), 0f) }
        // 8 秒里连续点了 13 下，每两下认一次
        assertTrue("${found.size}", found.size in 5..7)
        assertTrue(found.all { it == HeadGesture.NOD })
    }

    @Test fun figureFollowsTheHeadAndComesBack() {
        val a = HeadAngle()
        val g = floatArrayOf(0f, 1f, 0f)
        // 0.2 秒里低头约 11 度
        for (i in 0..5) a.add(MotionSample(1_000_000L + i * 40_000, floatArrayOf(0f, 0f, 1f), g))
        assertTrue("${a.nod}", a.nod in 8f..12f)
        assertEquals(0f, a.turn, 0.01f)
        assertTrue(a.moving)
        for (i in 6..120) a.add(MotionSample(1_000_000L + i * 40_000, floatArrayOf(0f, 0f, 0f), g))
        assertTrue(abs(a.nod) < 0.5f)
        assertFalse(a.moving)
        // 中间断过数据：从头来，不会一下跳过去
        a.add(MotionSample(90_000_000L, floatArrayOf(0f, 0f, 3f), g))
        assertEquals(0f, a.nod, 0f)
    }

    private companion object {
        const val MOTION_SENSOR =
            "04000400170000001000FC01080510032AF503080F12F003D30000000D0000810800000956656E646F72494440000004AC05000000000000" +
            "02000009425202004000000401000000000000000A0000094C6F636174696F6E494402004000000402000000000000001000000941636365" +
            "73736F7279536572766963650A0000096465766D6F74696F6E3602000D0000094D61785265706F727453697A6501000040000004BF000000" +
            "000000000A00000950726F7455706461746502004000000401000000000000000C00000953657269616C4E756D6265721200000958585858" +
            "5858585858585858585858585858020004000009434647231400000958585858585858585858585858585858585858580F00000950726F74" +
            "6563746564416363657373030100000B130000095072696D61727956656E646F7255736167657303400000040D000CFF000000000E000009" +
            "5265706F7274506F6F6C53697A650200400000040200000000000000110000094832485472616E73666F726D6174696F6E0100000800000A" +
            "0000000000000000100000095265706F727444657363726970746F726000008A060CFF0911A1010600FF0923A10085010615FF0904950175" +
            "408102060CFF090D76B00581028502090E8102C0850105200A0E037520B10285020A1B03B1020615FF0A01008503B102850405200A1A03B1" +
            "0285FF0615FF0A2000750895E0B102C0"
        const val OTHER_SENSORS =
            "040004001700000010005403080610032AED02080C12E802D30000000A0000810800000956656E646F72494440000004AC05000000000000" +
            "02000009425202004000000401000000000000000A0000094C6F636174696F6E494402004000000402000000000000001000000941636365" +
            "73736F7279536572766963650800000961637469766974790D0000094D61785265706F727453697A6501000040000004B700000000000000" +
            "0A00000950726F7455706461746502004000000401000000000000000C00000953657269616C4E756D626572120000095858585858585858" +
            "58585858585858585858020004000009434647231400000958585858585858585858585858585858585858580F00000950726F7465637465" +
            "64416363657373030100000B100000095265706F727444657363726970746F724100008A060CFF0918A1010600FF0923A10085010615FF09" +
            "0D950176B0058102C005200A0E037520B10285020A1B03B1020615FF0A01008503B102850405200A1A03B102C00100002ADD03081112D803" +
            "D3000000050000810D0000094D61785265706F727453697A65010000400000044600000000000000100000094163636573736F7279536572" +
            "766963650A000009486F73744C69624849440200180000094D756C7469706C65496E74657266616365456E61626C65640100000B08000009" +
            "56656E646F72494440000004AC05000000000000100000095265706F727444657363726970746F723901008A0635FF0901A101C00600FF09" +
            "1AA101C00635FF0902A101850105200A0E031427FFFFFF7F75209501B1020600FF0923A10015002485010635FF0902954575088102850209" +
            "03950175088102C0C00635FF0904A101850205200A0E03150027FFFFFF7F75209501B1020600FF0923A10015002485030635FF0904950275" +
            "08810285040903950175088102C0C00635FF0906A101850305200A0E03150027FFFFFF7F75209501B1020600FF0923A10015002485050635" +
            "FF090695027508810285060907950175088102C0C00635FF0908A101850405200A0E03150027FFFFFF7F750895EFB1020600FF0923A10015" +
            "002485070635FF090895EF750881028508090995EF75088102C0C00635FF0908A10185050635FF09081500250175089501B1020600FF0923" +
            "A1001500250185090635FF0908950275088102C0C0010000"
    }
}
