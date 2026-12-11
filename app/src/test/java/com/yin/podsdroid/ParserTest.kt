package com.yin.podsdroid

import com.yin.podsdroid.update.AppUpdate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertArrayEquals
import com.yin.podsdroid.firmware.Firmware
import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.aap.PodPlacement
import com.yin.podsdroid.ble.BleScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun battery() {
        // 文档样例：右 100% 放电、左 99% 充电、盒 17% 放电
        val m = Aap.parse(hex("04 00 04 00 04 00 03 02 01 64 02 01 04 01 63 01 01 08 01 11 02 01")) as AapMessage.Battery
        assertEquals(100, m.right!!.level); assertEquals(false, m.right!!.charging)
        assertEquals(99, m.left!!.level); assertEquals(true, m.left!!.charging)
        assertEquals(17, m.case!!.level)
    }

    @Test fun batteryDisconnectedCase() {
        val m = Aap.parse(hex("04 00 04 00 04 00 03 02 01 50 02 01 04 01 4B 02 01 08 01 00 04 01")) as AapMessage.Battery
        assertEquals(80, m.right!!.level); assertEquals(75, m.left!!.level)
        assertEquals(null, m.case)
    }

    @Test fun listeningMode() {
        val m = Aap.parse(hex("04 00 04 00 09 00 0D 04 00 00 00")) as AapMessage.Control
        assertEquals(Aap.Ctl.LISTENING_MODE, m.id)
        assertEquals(ListeningMode.ADAPTIVE, ListeningMode.of(m.value))
        assertEquals("04 00 04 00 09 00 0D 02 00 00 00",
            Aap.control(Aap.Ctl.LISTENING_MODE, ListeningMode.ANC.code).joinToString(" ") { "%02X".format(it) })
    }

    @Test fun ear() {
        val m = Aap.parse(hex("04 00 04 00 06 00 00 02")) as AapMessage.EarDetection
        assertEquals(PodPlacement.IN_EAR, m.primary); assertEquals(PodPlacement.IN_CASE, m.secondary)
    }

    @Test fun deviceInfo() {
        val p = hex("040004001d0002d5000400416972506f64732050726f004133303438004170706c6520496e632e0051584e524848595850360036312e313836383034303030323030303030302e323731330036312e313836383034303030323030303030302e3237313300312e302e3000636f6d2e6170706c652e6163636573736f72792e757064617465722e6170702e3731004859394c5432454632364a59004833504c5748444a32364b3000363335373533360089312a6567a5400f84a3ca234947efd40b90d78436ae5946748d70273e66066a2589300035333935303630363400")
        val m = Aap.parse(p) as AapMessage.DeviceInfo
        assertEquals("AirPods Pro", m.name)
        assertEquals("A3048", m.modelNumber)
        assertEquals("Apple Inc.", m.manufacturer)
        assertEquals("QXNRHHYXP6", m.serial)
        assertEquals("6B34", m.firmware)
        assertTrue(m.firmwareInternal!!.startsWith("61.1868"))
        assertEquals("6B34", m.caseFirmware)
        assertEquals("1.0.0", m.subVersion)
        assertEquals("HY9LT2EF26JY", m.leftSerial)
        assertEquals("H3PLWHDJ26K0", m.rightSerial)
    }

    /** 用户 AirPods 5 实测：Mac 上显示 9B47 */
    @Test fun firmwareBuild() {
        assertEquals("9B47", Aap.decodeBuild(9503472))
        assertEquals("6B34", Aap.decodeBuild(6357536))
        assertEquals(null, Aap.decodeBuild(0))
    }

    @Test fun ble() {
        // 07 19 01 [2420] status=0x2B(主耳为左, 两耳入耳) pods=0x87(右80 左70) flags/case=0x45(盒充电, 盒50%) lid=0x00 color=0x00
        val d = hex("07 19 01 24 20 2B 87 45 00 00 05") + ByteArray(16)
        val s = BleScanner.parse(d, -50)
        assertNotNull(s)
        s!!
        assertEquals("AirPods Pro 2 (USB-C)", s.modelName)
        assertEquals(70, s.left); assertEquals(80, s.right); assertEquals(50, s.case)
        assertTrue(s.primaryIsLeft)
        assertTrue(s.leftInEar && s.rightInEar)
        assertTrue(s.lidOpen)
        assertTrue(s.caseCharging)
    }

    @Test
    fun firmwareCompare() {
        assertTrue(Firmware.isNewer("9B47", "9A350"))
        assertFalse(Firmware.isNewer("9A350", "9B47"))
        assertFalse(Firmware.isNewer("9B47", "9B47"))
        assertTrue(Firmware.isNewer("9B48", "9B47"))
        assertTrue(Firmware.isNewer("10A1", "9B47"))
        assertTrue(Firmware.isNewer("9B47a", "9B47"))
        // 版本号不认识或者缺失时，不提示更新
        assertFalse(Firmware.isNewer("91.34", "9B47"))
        assertFalse(Firmware.isNewer(null, "9B47"))
        assertFalse(Firmware.isNewer("9B47", null))
    }

    @Test
    fun firmwareManifest() {
        val xml = "<dict><key>Build</key>\n\t<string>9A350</string><key>X</key><string>y</string>" +
            "<key>Build</key><string>9B47</string></dict>"
        assertEquals(listOf("9A350", "9B47"), Firmware.parseBuilds(xml))
        assertEquals("9B47", Firmware.newest(Firmware.parseBuilds(xml)))
        assertEquals(null, Firmware.newest(emptyList()))
        assertTrue("A3440" in Firmware.candidates("A3441"))
        assertEquals(listOf("A9999"), Firmware.candidates("A9999"))
    }

    @Test
    fun equalizer() {
        val p = byteArrayOf(4, 0, 4, 0, 0x63, 0, 5, 0, 1, 1, 0x32, 0x28, 0x46)
        val eq = Aap.parse(p) as AapMessage.Eq
        assertEquals(listOf(50, 40, 70), listOf(eq.low, eq.mid, eq.high))
        assertArrayEquals(p, Aap.eq(eq))
        // 改成自定义数值时要把开关拨到 2，还原时拨回 1
        assertArrayEquals(byteArrayOf(4, 0, 4, 0, 0x63, 0, 5, 0, 1, 2, 0, 0x32, 0x32), Aap.eq(eq.with(0, 50, 50)))
        assertArrayEquals(byteArrayOf(4, 0, 4, 0, 0x63, 0, 5, 0, 1, 1, 0x32, 0x32, 0x32), Aap.eq(eq.with(0, 50, 50).with(50, 50, 50)))
    }

    @Test
    fun appUpdateCompare() {
        assertTrue(AppUpdate.isNewer("0.10.0", "0.9.1"))
        assertTrue(AppUpdate.isNewer("v0.4.1", "0.4.0"))
        assertTrue(AppUpdate.isNewer("1.0", "0.9.9"))
        assertFalse(AppUpdate.isNewer("0.4.0", "0.4.0"))
        assertFalse(AppUpdate.isNewer("0.3.9", "0.4.0"))
    }

    @Test
    fun appUpdateFromRedirect() {
        val page = "https://github.com/yinvoke/airpords/releases/tag/v0.5.2"
        val r = AppUpdate.fromRedirect(page, "0.5.1") as AppUpdate.Result.Available
        assertEquals("0.5.2", r.version)
        assertEquals(page, r.downloadUrl)
        assertEquals("https://github.com/yinvoke/airpords/releases/download/v0.5.2/AirPords-0.5.2.apk", AppUpdate.apkUrl(r.version, page))
        assertEquals(AppUpdate.Result.UpToDate("0.5.2"), AppUpdate.fromRedirect(page, "0.5.2"))
        // 测试包的版本号带 -alpha，和同号的正式版算一样新
        assertEquals(AppUpdate.Result.UpToDate("0.5.2"), AppUpdate.fromRedirect(page, "0.5.2-alpha"))
        assertEquals(AppUpdate.Result.NoRelease, AppUpdate.fromRedirect("https://github.com/yinvoke/airpords/releases", "0.5.1"))
        assertEquals(null, AppUpdate.fromRedirect("https://example.com/login", "0.5.1"))
    }
}
