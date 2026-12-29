package com.yin.podsdroid.aap

import kotlin.math.sqrt

/**
 * 头部动作的一次采样。坐标轴是耳机自己的，不同型号、左右耳的朝向都不一样，所以不直接看 x、y、z，
 * 而是换算成人的动作：绕重力方向转是摇头；绕两耳连线转是点头。
 * @param atUs 耳机自己的时钟，微秒
 * @param rate 转动速度，弧度每秒
 * @param gravity 重力方向，静止时长度约为 1
 * @param ears 两耳连线的方向，见 [Sensors.earsAxis]。没有报的型号按 z 轴算
 */
class MotionSample(val atUs: Long, val rate: FloatArray, val gravity: FloatArray, internal val ears: FloatArray = Z) {
    /** 点头的速度。一低一抬，正负交替 */
    val nod: Float
    /** 摇头的速度。一左一右，正负交替 */
    val turn: Float

    init {
        val g = sqrt(gravity.dot(gravity))
        if (g in 0.5f..1.5f) {
            val down = FloatArray(3) { gravity[it] / g }
            // 耳机总会戴得有点歪：去掉两耳连线在重力方向上的分量，剩下的才是点头的转轴
            val tilt = ears.dot(down)
            val side = FloatArray(3) { ears[it] - tilt * down[it] }
            val length = sqrt(side.dot(side))
            turn = rate.dot(down)
            nod = if (length > 0.3f) rate.dot(side) / length else rate.dot(ears)
        } else {
            // 头正被猛地甩动，重力读数不可靠
            turn = rate[0] * 0.78f + rate[1] * 0.62f
            nod = rate.dot(ears)
        }
    }

    fun along(ears: FloatArray) = MotionSample(atUs, rate, gravity, ears)

    private fun FloatArray.dot(o: FloatArray) = this[0] * o[0] + this[1] * o[1] + this[2] * o[2]

    private companion object {
        val Z = floatArrayOf(0f, 0f, 1f)
    }
}

/** 固件可能忽略降频请求。仅在单独监测时，读线程先过滤掉多余的高频样本，减少主线程唤醒。 */
internal class MotionPacer {
    private var lastUs = -1L

    fun accept(atUs: Long, intervalUs: Int): Boolean {
        // 至少留出一次采样间隔的余量，避免在低频固件上造成超过 750 ms 的断档。
        if (intervalUs == Sensors.POSTURE_US && lastUs >= 0 && atUs - lastUs in 0L until 350_000L) return false
        lastUs = atUs
        return intervalUs > 0
    }
}

/**
 * 耳机里的传感器（opcode 0x17）。包头后面是 `00 00 10 00 [长度 LE 2B]`，再后面是一段 protobuf：
 * 字段 5 声明有哪些传感器（连接时发来），字段 7 是传感器数据，字段 8 用来设置多久报一次。
 * 字段定义参考 LibrePods 的 rtbuddy.proto，动作报告的布局参考它的 HeadTracker，这里是独立实现。
 */
object Sensors {
    const val OPCODE = 0x17
    private val PREFIX = byteArrayOf(0x04, 0x00, 0x04, 0x00, OPCODE.toByte(), 0x00, 0x00, 0x00, 0x10, 0x00)

    /** 动作传感器的编号。新款（AirPods 5）上是 15，之前是 16，更早的固件是 14 */
    const val MOTION_NEW = 15
    const val MOTION = 16
    const val MOTION_OLD = 14
    /** 新款要往「编号 + 64」写才生效，往编号本身写没有反应 */
    const val COMMAND = 0x40

    /** 耳机声明里动作传感器的名字 */
    const val MOTION_NAME = "devmotion6"

    /** 25 次每秒 */
    const val INTERVAL_US = 40_000
    /** 姿态趋势每秒结算一次，校准完成后只请求两次采样。 */
    const val POSTURE_US = 500_000

    internal fun requestedInterval(worn: Boolean, gestures: Boolean, calibrating: Boolean, tracking: Boolean): Int = when {
        !worn -> 0
        gestures || calibrating -> INTERVAL_US
        tracking -> POSTURE_US
        else -> 0
    }

    /** 设置某个传感器多久报一次，单位微秒；0 是停止 */
    fun setInterval(service: Int, intervalUs: Int): ByteArray {
        val config = byteArrayOf(1) + ByteArray(4) { (intervalUs shr (8 * it)).toByte() }
        val setting = byteArrayOf(0x08, service.toByte(), 0x10, 0x02, 0x1A, config.size.toByte()) + config
        val body = byteArrayOf(0x42, setting.size.toByte()) + setting
        return PREFIX + byteArrayOf(body.size.toByte(), 0) + body
    }

    /** 按顺序试着打开动作传感器，直到有数据为止 */
    fun startOrder(newStyle: Boolean): List<Int> =
        if (newStyle) listOf(MOTION_NEW + COMMAND, MOTION) else listOf(MOTION, MOTION_OLD, MOTION_NEW + COMMAND)

    /** 按顺序试着停掉它，直到不再有数据为止。[started] 是打开时用的那个编号 */
    fun stopOrder(started: Int): List<Int> =
        if (started == MOTION_NEW + COMMAND) listOf(started, MOTION_NEW, MOTION) else listOf(started)

    internal fun parse(p: ByteArray): AapMessage? {
        if (p.size < PREFIX.size + 2 || !PREFIX.indices.all { p[it] == PREFIX[it] }) return null
        val start = PREFIX.size + 2
        val end = start + (p.u8(start - 2) or (p.u8(start - 1) shl 8))
        if (end > p.size) return null
        val declared = LinkedHashMap<Int, String>()
        var ears: List<Float>? = null
        val samples = mutableListOf<MotionSample>()
        var data = false
        fields(p, start, end) { field, from, to ->
            when (field) {
                5 -> service(p, from, to) { id, a, b ->
                    val text = String(p, a, b - a, Charsets.ISO_8859_1)
                    declared[id] = nameOf(text)
                    earsAxis(text)?.let { ears = it }
                }
                7 -> service(p, from, to) { id, a, b ->
                    if (id == MOTION_OLD || id == MOTION_NEW || id == MOTION) {
                        data = true
                        motion(p, a, b)?.let(samples::add)
                    }
                }
            }
        }
        return when {
            data -> AapMessage.Motion(samples)
            declared.isNotEmpty() -> AapMessage.SensorList(declared, ears)
            else -> null
        }
    }

    /** 9 个字节的头，后面是 49 字节（第 3 版）或 47 字节（第 4 版起）的报告。@return 布局不认识、或者耳机标了作废时为 null */
    private fun motion(p: ByteArray, from: Int, to: Int): MotionSample? {
        val at = from + 9
        val size = to - at
        if (size < 47) return null
        val version = p.u8(at)
        if (!(version == 3 && size == 49 || version >= 4 && size == 47)) return null
        if (p.u8(at + 1) and 0x80 != 0) return null
        var time = 0L
        for (i in 7 downTo 0) time = (time shl 8) or p.u8(at + 3 + i).toLong()
        fun vector(offset: Int, scale: Float) = FloatArray(3) {
            val i = at + offset + it * 2
            ((p[i + 1].toInt() shl 8) or p.u8(i)) / scale
        }
        return MotionSample(time, rate = vector(17, 512f), gravity = vector(35, 1024f))
    }

    /** 声明里最长的那几个字段都是键值对；传感器的名字跟在 AccessoryService 后面 */
    private fun nameOf(text: String): String {
        val at = text.indexOf("AccessoryService")
        if (at < 0) return "?"
        return Regex("[A-Za-z][A-Za-z0-9]{3,}").find(text, at + "AccessoryService".length)?.value ?: "?"
    }

    /**
     * 动作传感器的声明里带着一个朝向校正（H2HTransformation）：四元数 x、y、z、w，各 2 个字节。
     * 它把耳机的坐标转到头上，转过去以后 x 轴就是两耳连线。左右耳的校正值互为镜像，
     * 所以用它算出来的点头方向不会因为换了一只耳机当主耳就反过来。
     * @return 两耳连线在耳机坐标里的方向；没有这一项或者数值不对时为 null
     */
    private fun earsAxis(text: String): List<Float>? {
        val at = text.indexOf(TRANSFORM)
        // 名字后面先是 7 个字节的类型和长度
        val from = at + TRANSFORM.length + 7
        if (at < 0 || from + 8 > text.length) return null
        val (x, y, z, w) = List(4) { ((text[from + it * 2 + 1].code shl 8) or text[from + it * 2].code).toShort() / 32768f }
        if (x * x + y * y + z * z + w * w !in 0.98f..1.02f) return null
        return listOf(1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w))
    }
    private const val TRANSFORM = "H2HTransformation"

    /** 传感器相关的几种消息都是「1 = 编号，另一个字段 = 内容」 */
    private fun service(p: ByteArray, from: Int, to: Int, block: (id: Int, from: Int, to: Int) -> Unit) {
        var id = -1
        var a = -1
        var b = -1
        fields(p, from, to, { field, value -> if (field == 1) id = value }) { _, x, y -> a = x; b = y }
        if (id >= 0 && a >= 0) block(id, a, b)
    }

    /** 走一遍 protobuf 的字段。格式不对就抛异常，由 [Aap.parse] 统一当作认不出来 */
    private fun fields(
        p: ByteArray, from: Int, to: Int, number: (field: Int, value: Int) -> Unit = { _, _ -> },
        bytes: (field: Int, from: Int, to: Int) -> Unit,
    ) {
        var i = from
        fun varint(): Int {
            var value = 0
            var shift = 0
            while (true) {
                require(i < to && shift < 70)
                val b = p.u8(i++)
                if (shift < 32) value = value or ((b and 0x7F) shl shift)
                if (b < 0x80) return value
                shift += 7
            }
        }
        while (i < to) {
            val key = varint()
            when (key and 7) {
                0 -> number(key ushr 3, varint())
                1 -> i += 8
                2 -> {
                    val length = varint()
                    require(length >= 0 && i + length <= to)
                    bytes(key ushr 3, i, i + length)
                    i += length
                }
                5 -> i += 4
                else -> error("wire type")
            }
        }
    }

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
}
