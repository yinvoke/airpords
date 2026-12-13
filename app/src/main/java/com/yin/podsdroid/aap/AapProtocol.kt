package com.yin.podsdroid.aap

/**
 * Apple Accessory Protocol (AAP / AACP) — 跑在经典蓝牙 L2CAP PSM 0x1001 上的私有协议。
 * 包格式：`04 00 04 00 [opcode LE 2B] [data...]`
 * 字节定义参考社区逆向文档（LibrePods docs/），这里是独立实现。
 */
object Aap {
    const val PSM = 0x1001
    const val SERVICE_UUID = "74ec2172-0bad-4d01-8f77-997b2be0722a"

    /** 握手包：不发它 AirPods 不会理任何请求 */
    val HANDSHAKE = bytes(0x00, 0x00, 0x04, 0x00, 0x01, 0x00, 0x02, 0x00, 0, 0, 0, 0, 0, 0, 0, 0)

    /** 声明主机能力：解锁自适应通透、播放时的对话感知等 */
    val FEATURE_FLAGS = bytes(0x04, 0x00, 0x04, 0x00, 0x4D, 0x00, 0xD7, 0, 0, 0, 0, 0, 0, 0)

    /** 订阅通知：电量 / 入耳 / 模式变化 / 设备信息 */
    val REQUEST_NOTIFICATIONS = bytes(0x04, 0x00, 0x04, 0x00, 0x0F, 0x00, 0xFF, 0xFF, 0xFF, 0xFF)

    object Opcode {
        const val BATTERY = 0x04
        const val EAR_DETECTION = 0x06
        const val CONTROL = 0x09
        const val DEVICE_INFO = 0x1D
        const val CONVERSATION_AWARENESS = 0x4B
        const val EQ = 0x63
    }

    /** 控制命令（opcode 0x09）的 identifier */
    object Ctl {
        const val EAR_DETECTION = 0x0A          // 1 开 / 2 关
        const val LISTENING_MODE = 0x0D         // 见 ListeningMode
        const val LISTENING_MODE_CONFIGS = 0x1A // 长按循环的模式位掩码
        const val CONVERSATION_DETECT = 0x28    // 对话感知 1 开 / 2 关
        const val AUTO_ANC_STRENGTH = 0x2E      // 自适应强度 0..100
        const val ALLOW_OFF_OPTION = 0x34       // 允许"关闭"模式 1 开 / 2 关
        const val MIC_MODE = 0x01               // 0 自动 / 1 始终右耳 / 2 始终左耳
        const val DOUBLE_CLICK_INTERVAL = 0x17  // 连按速度 0 默认 / 1 较慢 / 2 最慢
        const val CLICK_HOLD_INTERVAL = 0x18    // 按住时长 0 默认 / 1 较短 / 2 最短
        const val CHIME_VOLUME = 0x1F           // 提示音音量 0..100
        const val CALL_MANAGEMENT = 0x24        // 通话控制，第二个字节：3 = 按一下静音、按两下挂断；2 = 反过来
        const val IN_CASE_TONE = 0x31           // 充电盒声音 1 开 / 2 关
        const val ONE_BUD_ANC = 0x1B            // 单只耳机佩戴时也允许降噪 1 开 / 2 关
        const val ADAPTIVE_VOLUME = 0x26        // 个性化音量 1 开 / 2 关
        const val SLEEP_DETECTION = 0x35        // 入睡时暂停媒体 1 开 / 2 关
    }

    fun control(id: Int, d1: Int, d2: Int = 0): ByteArray =
        bytes(0x04, 0x00, 0x04, 0x00, 0x09, 0x00, id, d1, d2, 0x00, 0x00)

    /**
     * 自定义均衡器（opcode 0x63）：`63 00 [长度 LE 2B] [h0] [h1] [低] [中] [高]`，三个频段 0..100，50 为不调整。
     * 第二个字节是开关：1 = 推荐（数值不起作用），2 = 自定义。对照 Mac 写入后耳机上报的 `01 02 00 32 32` 得出。
     * 第一个字节含义还不确定（一直是 1），发送时原样带回。
     */
    fun eq(e: AapMessage.Eq): ByteArray =
        bytes(0x04, 0x00, 0x04, 0x00, Opcode.EQ, 0x00, 0x05, 0x00, e.h0, e.h1, e.low, e.mid, e.high)

    /** 给耳机改名 */
    fun rename(name: String): ByteArray {
        val n = name.toByteArray(Charsets.UTF_8)
        return bytes(0x04, 0x00, 0x04, 0x00, 0x1A, 0x00, 0x01, n.size, 0x00) + n
    }

    /** 长按耳柄循环切换的模式，对应 LISTENING_MODE_CONFIGS 的位 */
    fun cycleBit(mode: ListeningMode) = when (mode) {
        ListeningMode.OFF -> 0x01
        ListeningMode.ANC -> 0x02
        ListeningMode.TRANSPARENCY -> 0x04
        ListeningMode.ADAPTIVE -> 0x08
    }

    fun parse(p: ByteArray): AapMessage? {
        if (p.size < 6) return null
        if (p.u(0) != 0x04 || p.u(1) != 0x00 || p.u(2) != 0x04 || p.u(3) != 0x00) return null
        val opcode = p.u(4) or (p.u(5) shl 8)
        return when (opcode) {
            Opcode.BATTERY -> parseBattery(p)
            Opcode.EAR_DETECTION ->
                if (p.size >= 8) AapMessage.EarDetection(PodPlacement.of(p.u(6)), PodPlacement.of(p.u(7))) else null
            Opcode.CONTROL ->
                if (p.size >= 8) AapMessage.Control(p.u(6), p.u(7), if (p.size > 8) p.u(8) else 0) else null
            Opcode.DEVICE_INFO -> parseDeviceInfo(p)
            Opcode.EQ ->
                if (p.size >= 13 && p.u(6) == 5 && p.u(7) == 0) AapMessage.Eq(p.u(8), p.u(9), p.u(10), p.u(11), p.u(12))
                else AapMessage.Other(opcode)
            else -> AapMessage.Other(opcode)
        }
    }

    private fun parseBattery(p: ByteArray): AapMessage.Battery? {
        if (p.size < 7) return null
        val count = p.u(6)
        var left: PodBattery? = null
        var right: PodBattery? = null
        var case: PodBattery? = null
        for (i in 0 until count) {
            val o = 7 + i * 5
            if (o + 3 >= p.size) break
            val component = p.u(o)
            val level = p.u(o + 2)
            val status = p.u(o + 3)
            if (status == 0x04) continue // 该部件未连接（例如耳机放回盒里盒子盖着）
            val b = PodBattery(level.coerceIn(0, 100), charging = status == 0x01 || status == 0x05)
            when (component) {
                0x04 -> left = b
                0x02 -> right = b
                0x08 -> case = b
            }
        }
        return AapMessage.Battery(left, right, case)
    }

    /**
     * 设备信息：一串以 0x00 分隔的字符串。头部有几个非文本字节，按"是否为可读文本"过滤掉。
     * 顺序：名称、型号编号、厂商、序列号、固件版本、固件版本2、硬件版本、更新器标识、左耳序列号、右耳序列号、构建号…
     */
    private fun parseDeviceInfo(p: ByteArray): AapMessage.DeviceInfo {
        val tokens = mutableListOf<String>()
        var start = 6
        for (i in 6..p.size) {
            if (i == p.size || p[i].toInt() == 0) {
                if (i > start) {
                    val s = p.copyOfRange(start, i).toString(Charsets.UTF_8)
                    val readable = s.none { it.code < 0x20 || it == '�' }
                    if (readable) tokens += s
                }
                start = i + 1
            }
        }
        fun t(i: Int) = tokens.getOrNull(i)
        val build = t(10)?.toLongOrNull()?.let(::decodeBuild)
        return AapMessage.DeviceInfo(
            name = t(0),
            modelNumber = t(1),
            manufacturer = t(2),
            serial = t(3),
            firmware = build,
            firmwareInternal = t(4),
            // 包里有两个内部版本号（耳机、充电盒）但只有一个可读的构建号；
            // 两个内部版本号相同时，充电盒就是同一个版本
            caseFirmware = if (t(5) != null && t(5) == t(4)) build ?: t(5) else t(5),
            caseFirmwareInternal = t(5),
            subVersion = t(6),
            leftSerial = t(8),
            rightSerial = t(9),
            tokens = tokens,
        )
    }

    /**
     * 第 11 个字段是打包的苹果构建号：例如 9503472 = 0x9102F0
     *   9（主版本）| 1 → 'B'（字母，A=0）| 0x02F → 47（构建号）| 0（后缀，0 表示正式版）
     * 结果就是 iPhone / Mac 上显示的 "9B47"。
     */
    fun decodeBuild(n: Long): String? {
        if (n <= 0) return null
        val major = n shr 20
        val letter = ((n shr 16) and 0xF).toInt()
        val build = (n shr 4) and 0xFFF
        val suffix = (n and 0xF).toInt()
        if (major !in 1..99 || letter > 25) return null
        val tail = if (suffix in 1..26) ('a' + suffix - 1).toString() else ""
        return "$major${'A' + letter}$build$tail"
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF
}

enum class ListeningMode(val code: Int) {
    OFF(1),
    ANC(2),
    TRANSPARENCY(3),
    ADAPTIVE(4);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

enum class PodPlacement {
    IN_EAR, OUT_OF_EAR, IN_CASE, UNKNOWN;

    companion object {
        fun of(v: Int) = when (v) {
            0 -> IN_EAR
            1 -> OUT_OF_EAR
            2 -> IN_CASE
            else -> UNKNOWN
        }
    }
}

data class PodBattery(val level: Int, val charging: Boolean)

sealed interface AapMessage {
    data class Battery(val left: PodBattery?, val right: PodBattery?, val case: PodBattery?) : AapMessage
    data class EarDetection(val primary: PodPlacement, val secondary: PodPlacement) : AapMessage
    data class Control(val id: Int, val value: Int, val value2: Int) : AapMessage
    data class DeviceInfo(
        val name: String?,
        val modelNumber: String?,
        val manufacturer: String?,
        val serial: String?,
        /** 和 iPhone / Mac 一致的固件版本，如 9B47 */
        val firmware: String?,
        /** 内部版本号，如 91.3431046004000000.29 */
        val firmwareInternal: String?,
        val caseFirmware: String?,
        val caseFirmwareInternal: String?,
        /** 第 7 个字段（例如 1.0.0），含义未确认 */
        val subVersion: String?,
        val leftSerial: String?,
        val rightSerial: String?,
        val tokens: List<String> = emptyList(),
    ) : AapMessage
    /** 均衡器：低 / 中 / 高频 0..100，50 为不调整 */
    data class Eq(val h0: Int, val h1: Int, val low: Int, val mid: Int, val high: Int) : AapMessage {
        val flat get() = low == 50 && mid == 50 && high == 50

        /** 换一组数值，同时把开关拨到对应的一边：不这样做耳机只会存下数值，声音不变 */
        fun with(low: Int, mid: Int, high: Int): Eq {
            val next = copy(low = low.coerceIn(0, 100), mid = mid.coerceIn(0, 100), high = high.coerceIn(0, 100))
            return next.copy(h1 = if (next.flat) MODE_RECOMMENDED else MODE_CUSTOM)
        }

        companion object {
            const val MODE_RECOMMENDED = 1
            const val MODE_CUSTOM = 2
        }
    }
    data class Other(val opcode: Int) : AapMessage
}

object AirPodsModels {
    // 名字一律存英文；括号里要翻译的词在界面上按当前语言替换（见 ui/Strings.kt 的 modelLabel）
    private val byModelNumber = mapOf(
        "A1523" to "AirPods (1st generation)", "A1722" to "AirPods (1st generation)",
        "A2032" to "AirPods (2nd generation)", "A2031" to "AirPods (2nd generation)",
        "A2565" to "AirPods (3rd generation)", "A2564" to "AirPods (3rd generation)",
        "A3053" to "AirPods 4", "A3050" to "AirPods 4", "A3054" to "AirPods 4",
        "A3056" to "AirPods 4 (Active Noise Cancellation)", "A3055" to "AirPods 4 (Active Noise Cancellation)", "A3057" to "AirPods 4 (Active Noise Cancellation)",
        "A3531" to "AirPods 5", "A3532" to "AirPods 5", "A3533" to "AirPods 5",
        "A3439" to "AirPods 5 (Wireless Charging Case)", "A3440" to "AirPods 5 (Wireless Charging Case)", "A3441" to "AirPods 5 (Wireless Charging Case)",
        "A2084" to "AirPods Pro", "A2083" to "AirPods Pro",
        "A2931" to "AirPods Pro 2 (Lightning)", "A2699" to "AirPods Pro 2 (Lightning)", "A2698" to "AirPods Pro 2 (Lightning)",
        "A3047" to "AirPods Pro 2 (USB-C)", "A3048" to "AirPods Pro 2 (USB-C)", "A3049" to "AirPods Pro 2 (USB-C)",
        "A3063" to "AirPods Pro 3", "A3064" to "AirPods Pro 3", "A3065" to "AirPods Pro 3",
        "A2096" to "AirPods Max", "A3184" to "AirPods Max (USB-C)",
    )

    /** 没有主动降噪的型号：不显示降噪/通透控制 */
    private val noAnc = setOf("A1523", "A1722", "A2032", "A2031", "A2565", "A2564", "A3053", "A3050", "A3054")

    fun isPro(modelNumber: String?): Boolean = nameOf(modelNumber)?.contains("Pro") == true
    fun nameOf(modelNumber: String?): String? = modelNumber?.let { byModelNumber[it] }
    fun supportsAnc(modelNumber: String?): Boolean = modelNumber == null || modelNumber !in noAnc
}

/**
 * 系统蓝牙里记的名字 → 给人看的名字。
 * 耳机加入「查找」网络后，对不是主人的设备（安卓手机）报的蓝牙名会带上 " - Find My" 后缀，这里去掉。
 */
fun displayName(systemName: String?): String? =
    systemName?.removeSuffix(" - Find My")?.trim()?.takeIf { it.isNotEmpty() }
