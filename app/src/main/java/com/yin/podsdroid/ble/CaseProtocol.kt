package com.yin.podsdroid.ble

import com.yin.podsdroid.aap.AirPodsModels
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/**
 * 充电盒的「非物主」接口：苹果和谷歌共同起草的防跟踪协议（IETF DULT accessory protocol）规定，
 * 配件离开主人后，任何手机都能连上它、让它响，不用配对也不用密钥。
 * 2026-12-22 在小米 14 + AirPods 5 上实测：合着盖也能响，每次响约 2.6 秒，连上满 10 秒会被充电盒挂断。
 */
internal object CaseProtocol {
    const val GET_PRODUCT = 0x0003
    const val GET_FIRMWARE = 0x000A
    const val SOUND_START = 0x0300
    const val SOUND_STOP = 0x0301

    /** 指令只有两个字节，低位在前 */
    fun command(op: Int) = byteArrayOf(op.toByte(), (op shr 8).toByte())

    /**
     * 广播里 0xFCB2 服务数据的开头：第一个字节是网络（1 = 苹果），第二个字节最低位表示主人的设备在不在旁边。
     * @return 主人在不在旁边；不是苹果网络的配件返回 null
     */
    fun nearOwner(data: ByteArray?): Boolean? =
        if (data == null || data.size < 2 || data[0].toInt() != 1) null else data[1].toInt() and 1 == 1

    sealed interface Reply {
        data class Product(val vendor: Int, val id: Int) : Reply
        data class Firmware(val major: Int) : Reply
        /** 对响铃、停止的答复。[status] 为 0 表示接受 */
        data class Result(val op: Int, val status: Int) : Reply
        /** 这一声响完了 */
        data object SoundDone : Reply
    }

    fun parse(d: ByteArray): Reply? {
        fun u16(i: Int) = (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8)
        if (d.size < 2) return null
        return when (u16(0)) {
            0x0803 -> if (d.size >= 10) Reply.Product(u16(2), u16(6)) else null
            // 四个字节：修订号、次版本各一个，主版本两个
            0x080A -> if (d.size >= 6) Reply.Firmware(u16(4)) else null
            0x0302 -> if (d.size >= 6) Reply.Result(u16(2), u16(4)) else null
            0x0303 -> Reply.SoundDone
            else -> null
        }
    }
}

/** 用户自己的充电盒：耳机连着时从设备信息里记下来的，兼容模式下从广播里认（没有固件）。响铃前拿来核对 */
data class CaseIdentity(val model: String, val firmwareMajor: Int?) {
    fun encode() = "$model:${firmwareMajor ?: ""}"

    companion object {
        fun of(model: String?, caseFirmware: String?): CaseIdentity? =
            model?.takeIf { it.isNotBlank() && ':' !in it }
                ?.let { CaseIdentity(it, caseFirmware?.substringBefore('.')?.toIntOrNull()) }

        fun decode(s: String?): CaseIdentity? = s?.let { of(it.substringBefore(':'), it.substringAfter(':', "")) }
    }
}

/**
 * 兼容模式下从耳机广播看出型号后，该记成什么。返回 null 表示不用改：
 * [saved] 有固件说明是设备信息给的，比广播可靠。
 */
internal fun caseFromBroadcast(modelId: Int, saved: CaseIdentity?): CaseIdentity? =
    CaseIdentity(AirPodsModels.fromBroadcast(modelId), null)
        .takeIf { saved == null || (saved.firmwareMajor == null && saved != it) }

/** 同一个值连着保持 [ms] 才放行；中途变了或者没有了（null）就重新算 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<Int?>.steady(ms: Long): Flow<Int> = distinctUntilChanged().transformLatest {
    if (it != null) {
        delay(ms)
        emit(it)
    }
}

/** 充电盒自己报的产品编号 → 耳机型号。和耳机的编号不是同一个（AirPods 5 是 0x2030），只列实测过的 */
private val caseProducts = mapOf(
    0x2035 to setOf("A3439", "A3440", "A3441", "A3529"),
)

/**
 * 找到的充电盒是不是用户自己的那一个。充电盒不报序列号，能核对的只有产品编号和固件主版本：
 * 型号不同的一定能认出来。固件只在产品编号核对过的型号上作数，别的型号没验证过两边的写法是否一致。
 */
internal fun isOwnCase(productId: Int, firmwareMajor: Int?, known: CaseIdentity): Boolean {
    val models = caseProducts[productId] ?: return caseProducts.values.none { known.model in it }
    if (known.model !in models) return false
    return known.firmwareMajor == null || firmwareMajor == null || known.firmwareMajor == firmwareMajor
}

enum class Nearness { VERY_NEAR, NEAR, AROUND, FAR }

/** 连着充电盒时读到的信号强度 → 远近。换档要多跨 [MARGIN]，免得在边界上来回跳 */
internal fun nearness(rssi: Int, previous: Nearness?): Nearness {
    fun at(offset: Int) = when {
        rssi >= VERY_NEAR_RSSI + offset -> Nearness.VERY_NEAR
        rssi >= NEAR_RSSI + offset -> Nearness.NEAR
        rssi >= AROUND_RSSI + offset -> Nearness.AROUND
        else -> Nearness.FAR
    }
    val plain = at(0)
    if (previous == null || plain == previous) return plain
    return if (plain < previous) at(MARGIN).coerceAtMost(previous) else at(-MARGIN).coerceAtLeast(previous)
}

/** 拿着手机走动时，离充电盒是越来越近还是越来越远 */
enum class Trend { CLOSER, AWAY }

/**
 * 走对没有：最近 [RECENT_MS] 的平均强度和 [PAST_MS] 之前的平均比，差出 [STEP] 才算。
 * 单次读数会上下跳几个 dBm，要用平均。站着不动时两边一样，不给提示。
 * 只收连着充电盒时读到的强度：扫描时读到的和它差十来个 dBm，混在一起会误报。
 */
internal class TrendFinder {
    private val heard = ArrayDeque<Pair<Long, Int>>()
    var trend: Trend? = null
        private set

    fun hear(rssi: Int, now: Long): Trend? {
        heard.addLast(now to rssi)
        while (now - heard.first().first > WINDOW_MS) heard.removeFirst()
        val recent = heard.filter { now - it.first <= RECENT_MS }
        val past = heard.filter { now - it.first >= PAST_MS }
        // 中途断开重连，前后的读数不够比：先保持原来的提示
        if (recent.size < ENOUGH || past.size < ENOUGH) return trend
        val change = recent.map { it.second }.average() - past.map { it.second }.average()
        val side = if (change > 0) Trend.CLOSER else Trend.AWAY
        trend = when {
            abs(change) >= STEP -> side
            // 已经在提示的，变化小了一半以上才收起来，免得一闪一闪
            abs(change) >= STEP / 2 && trend == side -> side
            else -> null
        }
        return trend
    }

    fun clear() {
        heard.clear()
        trend = null
    }

    private companion object {
        const val RECENT_MS = 1_600L
        const val PAST_MS = 3_000L
        const val WINDOW_MS = 6_000L
        const val ENOUGH = 3
        const val STEP = 5.0
    }
}

private const val VERY_NEAR_RSSI = -54
private const val NEAR_RSSI = -62
private const val AROUND_RSSI = -76
private const val MARGIN = 3

/** 单次读到的信号强度会上下跳几个 dBm，和之前的值揉在一起再用 */
internal fun smoothSignal(previous: Float?, rssi: Int): Float =
    if (previous == null) rssi.toFloat() else previous + (rssi - previous) * 0.2f

/**
 * 信号强度 → 0（快收不到了，[LOST_RSSI]）到 1（就在手边，[BESIDE_RSSI]），界面上的充电盒按它变大。
 * 远处压低一些，「信号较弱」和「就在附近」才拉得开
 */
internal fun closeness(signal: Float): Float =
    ((signal - LOST_RSSI) / (BESIDE_RSSI - LOST_RSSI)).coerceIn(0f, 1f).pow(1.25f)

/** 扫描时看到的一个配件 */
internal data class CaseSighting(val address: String, val rssi: Int, val nearOwner: Boolean, val at: Long)

/**
 * 下一个该连哪个。记得自己的充电盒的地址（[own]）时：看到了就只连它，信号弱也连，别的一概不碰；
 * 还没看到就先等它，它最长隔 6 秒才广播一次。等过了还没有，多半是换了地址，再从别的里面认：
 * 先连离开了主人的（主人在旁边的不会响），再连没失败过的，最后按信号从强到弱。
 * 不认识的信号弱于 [RING_RSSI] 就不连：多半在别的屋子里，可能是邻居的；走近了自然会变强。
 * 刚开始扫时先等一会儿，免得先看到的不是最近的那个；强到就在手边的不用等。
 * 已经响过的（[only]）只找它：走远了收不到时，不能去响别人的。
 */
internal fun pickCase(
    seen: Collection<CaseSighting>, rejected: Set<String>, now: Long, scanningFor: Long,
    failures: Map<String, Int> = emptyMap(), own: String? = null, only: Boolean = false,
): CaseSighting? {
    fun fresh(c: CaseSighting) = c.address !in rejected && now - c.at < SIGHTING_MS
    seen.firstOrNull { it.address == own }?.let { return it.takeIf(::fresh) }
    if (own != null && (only || scanningFor < OWN_WAIT_MS)) return null
    val best = seen.filter { fresh(it) && it.rssi >= RING_RSSI }
        .minWithOrNull(compareBy<CaseSighting> { it.nearOwner }.thenBy { failures[it.address] ?: 0 }.thenByDescending { it.rssi })
        ?: return null
    return best.takeIf { scanningFor >= SETTLE_MS || (!it.nearOwner && it.rssi >= BESIDE_RSSI) }
}

internal const val RING_RSSI = -75
internal const val BESIDE_RSSI = -50
/** 再弱就连不住了 */
private const val LOST_RSSI = -95
/** 合盖时平均两三秒广播一次。等得太久，点了响铃会半天没动静 */
internal const val SETTLE_MS = 3_000L
internal const val OWN_WAIT_MS = 6_500L
internal const val SIGHTING_MS = 13_000L
