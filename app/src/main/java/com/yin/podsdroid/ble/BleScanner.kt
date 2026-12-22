package com.yin.podsdroid.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.SystemClock
import com.yin.podsdroid.aap.hex
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * AirPods 开盖/佩戴时会持续发 Apple "Proximity Pairing" BLE 广播（厂商 ID 0x004C，类型 0x07）。
 * 未加密部分就带有左右耳/充电盒电量（10% 精度）、充电状态、入耳、开盖等信息，任何手机都能读，不需要 root。
 */
data class BleStatus(
    val modelId: Int,
    val modelName: String,
    val left: Int?,
    val right: Int?,
    val case: Int?,
    val leftCharging: Boolean,
    val rightCharging: Boolean,
    val caseCharging: Boolean,
    val leftInEar: Boolean,
    val rightInEar: Boolean,
    val primaryIsLeft: Boolean,
    val lidOpen: Boolean,
    val rssi: Int,
    val seenAt: Long,
)

/**
 * 系统限制一个 App 30 秒内最多开始 5 次扫描，超了以后扫描会悄悄地收不到任何结果。
 * 这里留一次余量：记下每次开始的时间，快到上限时算出还要等多久。
 */
internal class ScanBudget(private val max: Int = 4, private val windowMs: Long = 30_000L) {
    private val starts = ArrayDeque<Long>()

    /** 现在能不能开始扫描：0 表示可以，否则是还要等的毫秒数 */
    fun waitMs(now: Long): Long {
        while (starts.isNotEmpty() && now - starts.first() >= windowMs) starts.removeFirst()
        return if (starts.size < max) 0 else starts.first() + windowMs - now
    }

    fun mark(now: Long) {
        starts.addLast(now)
    }
}

/**
 * 系统把耳机广播藏起来了：这段时间里收到过别的 Apple 设备的广播（扫描本身是通的），耳机广播却一条也没有。
 * 小米 HyperOS 就这样，耳机广播只交给系统自己的弹窗。
 */
internal fun advertsHidden(appleSeen: Int, proximitySeen: Int) = appleSeen > 0 && proximitySeen == 0

/**
 * 两种扫描方式，由设置里的「电量优化」（实验性，默认打开）决定用哪种；兼容模式固定用一直扫的那种：
 *  - 一直扫：蓝牙开着就用最高频率一直扫，每 3 秒清一次过期的读数。
 *  - 省电扫描：只在界面开着时扫。开头几秒用最高频率尽快拿到读数，之后降到低功耗；
 *    停扫以后读数再留 [STALE_MS] 就清掉；耳机连着却一直收不到它的广播（有的系统不给）时，这次连接就不扫了。
 *
 * 兼容模式下（控制通道打不开，电量全靠广播），普通扫描要是收不到耳机广播（见 [advertsHidden]），就换成批量扫描：
 * 只要 `07 19` 开头的 Apple 厂商数据，结果由系统攒着批量给，再每 [FLUSH_MS] 主动取一次。
 * HyperOS 1 和 4 上实测只有这种方式收得到，锁屏后也照样送达。换过一次就一直用到进程结束；
 * 手机不支持批量扫描时退回普通扫描，不再尝试。
 * 所有方法都要在主线程调用（扫描结果系统也是在主线程给的）。
 */
@SuppressLint("MissingPermission")
class BleScanner(
    private val adapter: BluetoothAdapter,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val diagnostics: Diagnostics,
    /** 判断读数过期用的时钟：开机以来的毫秒数，不受改系统时间影响 */
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val _status = MutableStateFlow<BleStatus?>(null)
    val status: StateFlow<BleStatus?> = _status.asStateFlow()

    private val recent = HashMap<String, BleStatus>()
    private var scanning = false
    private var janitor: Job? = null
    /** 正在用的那次扫描。每次开始扫描都换一个新的，已经停掉的扫描晚到的结果靠它认出来、丢掉 */
    private var active: Callback? = null

    // ── 下面几项只有省电扫描用 ──
    /** 现在是不是按省电扫描的方式在扫（或者在等着开始） */
    private var smart = false
    /** 先高频、再降到低功耗的这一轮安排 */
    private var session: Job? = null
    /** 清掉过期读数的任务：有读数时才存在，停扫以后也接着跑到读数清完为止 */
    private var expiry: Job? = null
    private var giveUpTimer: Job? = null
    /** 这次连接里已经认定收不到耳机广播，不再扫 */
    private var gaveUp = false
    private var headsetConnected = false
    private val budget = ScanBudget()

    // ── 下面几项只有批量扫描用 ──
    /** 兼容模式：控制通道打不开，电量全靠广播 */
    private var limited = false
    /** 已经换成批量扫描 */
    private var batch = false
    /** 这台手机开不了批量扫描，不再换 */
    private var batchUnsupported = false
    private var batchCheck: Job? = null
    private var flusher: Job? = null

    private inner class Callback : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (active === this) onResult(result)
        }
        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            if (active === this) results.forEach(::onResult)
        }
        override fun onScanFailed(errorCode: Int) {
            if (active !== this) return
            scanning = false
            flusher?.cancel()
            diagnostics.record(Event.BLE_SCAN_FAILED, errorCode)
            log("BLE 扫描失败，错误码 $errorCode")
            if (batch) {
                // 批量扫描开不起来：退回普通扫描，这个进程里不再换
                batch = false
                batchUnsupported = true
                log("批量扫描不可用，退回普通扫描")
                active = null
                val wasSmart = smart
                stop()
                start(wasSmart)
                return
            }
            if (smart) {
                // 这一轮作废；下次界面回到前台时再试，不在这里循环重试
                active = null
                smart = false
                session?.cancel()
                giveUpTimer?.cancel()
            }
        }
    }

    /** @param smartMode true 用省电扫描（实验性），false 用原来的方式 */
    fun start(smartMode: Boolean = false) {
        // 设置里切换了方式：先把正在跑的那种停掉
        if (smartMode != smart && (scanning || smart)) stop()
        if (smartMode) startSmart() else startLegacy()
    }

    private fun startLegacy() {
        if (scanning) return
        // 平时不加过滤器；HyperOS 上光加过滤器也收不到耳机广播，要配合批量上报（见类注释）
        if (!begin(ScanSettings.SCAN_MODE_LOW_LATENCY, Event.BLE_SCAN_STARTED)) return

        janitor?.cancel()
        janitor = scope.launch {
            while (isActive) {
                delay(3_000)
                val t = now()
                synchronized(recent) {
                    recent.entries.removeAll { t - it.value.seenAt > STALE_MS }
                    publish()
                }
            }
        }
    }

    private fun startSmart() {
        if (smart || gaveUp) return
        smart = true
        // 换过扫描方式的话，原来靠定时清理的读数改由这里负责
        ensureExpiry()
        session = scope.launch {
            // 快速进出界面时不要撞上系统的次数限制
            delay(budget.waitMs(now()))
            if (!begin(ScanSettings.SCAN_MODE_LOW_LATENCY, Event.BLE_SCAN_STARTED)) {
                smart = false
                return@launch
            }
            armGiveUp()
            delay(BURST_MS)
            delay(budget.waitMs(now()))
            // 读数该拿到的已经拿到了：换成低功耗接着扫，开盖、换主耳这些变化还能跟上
            end()
            if (!begin(ScanSettings.SCAN_MODE_LOW_POWER, Event.BLE_SCAN_LOW_POWER)) {
                smart = false
                giveUpTimer?.cancel()
            }
        }
    }

    /** @return 扫描有没有开始 */
    private fun begin(mode: Int, event: Event): Boolean {
        val scanner = adapter.bluetoothLeScanner ?: run {
            diagnostics.record(Event.BLE_UNAVAILABLE)
            log("蓝牙未开启，无法扫描")
            return false
        }
        val callback = Callback()
        val settings = ScanSettings.Builder().setScanMode(mode)
            .apply { if (batch) setReportDelay(BATCH_DELAY_MS) }.build()
        return runCatching { scanner.startScan(if (batch) listOf(proximityFilter()) else null, settings, callback) }
            .onSuccess {
                active = callback
                scanning = true
                budget.mark(now())
                diagnostics.record(event)
                log(if (mode == ScanSettings.SCAN_MODE_LOW_POWER) "BLE 扫描降到低功耗" else "开始 BLE 扫描 AirPods 广播")
                if (batch) startFlushing(callback) else armBatchCheck()
            }
            .onFailure {
                diagnostics.record(Event.BLE_SCAN_FAILED)
                log("启动 BLE 扫描失败: ${it.message}")
            }
            .isSuccess
    }

    /** 让系统停掉正在跑的扫描；不记诊断、不动读数 */
    private fun end() {
        val callback = active ?: return
        active = null
        scanning = false
        flusher?.cancel()
        runCatching { adapter.bluetoothLeScanner?.stopScan(callback) }
    }

    /** 只要耳机的「靠近配对」广播：Apple 厂商数据，开头 `07 19` */
    private fun proximityFilter(): ScanFilter = ScanFilter.Builder()
        .setManufacturerData(APPLE_ID, byteArrayOf(0x07, 0x19), byteArrayOf(-1, -1)).build()

    /** 批量扫描：系统攒着的结果不等它自己送，定时取一次 */
    private fun startFlushing(callback: Callback) {
        flusher?.cancel()
        flusher = scope.launch {
            while (isActive) {
                delay(FLUSH_MS)
                if (active === callback) runCatching { adapter.bluetoothLeScanner?.flushPendingScanResults(callback) }
            }
        }
    }

    /** 兼容模式下普通扫描了 [BATCH_CHECK_MS] 还收不到耳机广播，就换成批量扫描 */
    private fun armBatchCheck() {
        batchCheck?.cancel()
        if (!limited || batch || batchUnsupported || !scanning) return
        val appleBefore = appleSeen
        val proximityBefore = proximitySeen
        batchCheck = scope.launch {
            delay(BATCH_CHECK_MS)
            if (limited && !batch && scanning && advertsHidden(appleSeen - appleBefore, proximitySeen - proximityBefore)) {
                batch = true
                diagnostics.record(Event.BLE_BATCH_SCAN)
                log("收不到耳机的 BLE 广播，换成批量扫描")
                val wasSmart = smart
                stop()
                start(wasSmart)
            }
        }
    }

    fun stop() {
        janitor?.cancel()
        batchCheck?.cancel()
        // 省电扫描：读数不在这里清，expiry 会在它们过期时清掉
        smart = false
        session?.cancel()
        giveUpTimer?.cancel()
        if (!scanning) return
        end()
        diagnostics.record(Event.BLE_SCAN_STOPPED)
    }

    /** 马上清空读数：关了蓝牙、换了一副耳机、忘记了设备时，之前的读数已经不作数了 */
    fun clear() {
        expiry?.cancel()
        synchronized(recent) {
            recent.clear()
            publish()
        }
    }

    /**
     * 控制通道连上或断开了。耳机连着时它一定在发广播，这时还一直收不到，说明系统没把广播给我们；
     * 每次连接重新判断一次，所以这里也把上一次的"放弃"清掉。
     */
    fun setHeadsetConnected(connected: Boolean, limited: Boolean = false) {
        headsetConnected = connected
        this.limited = limited
        gaveUp = false
        armGiveUp()
        armBatchCheck()
    }

    /**
     * 开始计时：[GIVE_UP_MS] 内收得到别的苹果设备的广播（说明扫描本身是通的）、却一条耳机广播都没有，就不扫了。
     * 耳机没连着时不判断：它可能只是合着盖放在一边，本来就不发广播。
     */
    private fun armGiveUp() {
        giveUpTimer?.cancel()
        if (!smart || !headsetConnected || gaveUp) return
        val appleBefore = appleSeen
        val proximityBefore = proximitySeen
        giveUpTimer = scope.launch {
            delay(GIVE_UP_MS)
            if (smart && headsetConnected && appleSeen > appleBefore && proximitySeen == proximityBefore) {
                gaveUp = true
                diagnostics.record(Event.BLE_SCAN_GAVE_UP)
                log("耳机连着但收不到它的 BLE 广播，这次连接不再扫描")
                stop()
            }
        }
    }

    /** 有读数时安排一次到期检查，清完就结束；没有读数时什么都不跑 */
    private fun ensureExpiry() {
        if (expiry?.isActive == true) return
        expiry = scope.launch {
            while (true) {
                val wait = synchronized(recent) {
                    val t = now()
                    recent.entries.removeAll { t - it.value.seenAt > STALE_MS }
                    publish()
                    recent.values.minOfOrNull { it.seenAt }?.let { it + STALE_MS - t + 1 }
                } ?: break
                delay(wait)
            }
        }
    }

    private var appleSeen = 0
    private var proximitySeen = 0
    private var rawLogged = 0

    private fun onResult(result: ScanResult) {
        val data = result.scanRecord?.getManufacturerSpecificData(APPLE_ID) ?: return
        appleSeen++
        if (appleSeen == 1 || appleSeen % 200 == 0) {
            log("BLE: 已收到 $appleSeen 个 Apple 广播（其中耳机广播 $proximitySeen 个）")
        }
        // 只记前 30 条原始包。按记了几条算，不按解析成功几条算：格式不认识的包解析不出来，按后者算会一直记下去
        if (data.isNotEmpty() && data[0].toInt() == 0x07 && rawLogged < 30) {
            rawLogged++
            log("BLE raw ${result.device.address} rssi=${result.rssi}: ${data.hex(64)}")
        }
        val parsed = parse(data, result.rssi, now()) ?: return
        if (proximitySeen++ == 0) log("BLE: 收到耳机广播 ${parsed.modelName} rssi=${result.rssi}")
        synchronized(recent) {
            // BLE 地址是随机的，无法和经典蓝牙 MAC 对应；取信号最强的那副当作"你的耳机"
            recent[result.device.address] = parsed
            publish()
        }
        if (smart) ensureExpiry()
    }

    /**
     * 信号强度和时间戳每条广播都不一样，而耳机一秒会发好几条；外面只用电量、入耳这些内容，
     * 所以内容没变就不发新值，免得界面和通知跟着每条广播刷新。要在 synchronized(recent) 里调用。
     */
    private fun publish() {
        val best = pickBest()
        val cur = _status.value
        if ((best == null) != (cur == null)) diagnostics.record(if (best == null) Event.BLE_LOST else Event.BLE_AVAILABLE)
        if (best == null || cur == null || best.copy(rssi = cur.rssi, seenAt = cur.seenAt) != cur) _status.value = best
    }

    private fun pickBest(): BleStatus? =
        recent.values.filter { it.rssi > MIN_RSSI }.maxByOrNull { it.rssi }

    companion object {
        private const val APPLE_ID = 0x004C
        private const val STALE_MS = 12_000L
        private const val MIN_RSSI = -85
        /** 省电扫描：开头用最高频率扫多久 */
        private const val BURST_MS = 6_000L
        /** 省电扫描：耳机连着却收不到它的广播，等多久就不扫了 */
        private const val GIVE_UP_MS = 20_000L
        /** 兼容模式下普通扫描多久收不到耳机广播，就换成批量扫描。要比 [GIVE_UP_MS] 短，省电扫描才不会先放弃 */
        private const val BATCH_CHECK_MS = 8_000L
        /** 批量扫描：系统最多攒多久再送 */
        private const val BATCH_DELAY_MS = 2_000L
        /** 批量扫描：多久主动取一次攒着的结果 */
        private const val FLUSH_MS = 3_000L

        private val models = mapOf(
            0x0220 to "AirPods (1st generation)",
            0x0F20 to "AirPods (2nd generation)",
            0x1320 to "AirPods (3rd generation)",
            0x1920 to "AirPods 4",
            0x1B20 to "AirPods 4 (Active Noise Cancellation)",
            0x0E20 to "AirPods Pro",
            0x1420 to "AirPods Pro 2",
            0x2420 to "AirPods Pro 2 (USB-C)",
            0x0A20 to "AirPods Max",
            0x1F20 to "AirPods Max (USB-C)",
        )

        /**
         * data 为去掉厂商 ID 后的字节：
         * @param now 收到的时间，只用来判断读数过期
         * [0]=0x07 类型 [1]=长度 [2]=前缀 [3..4]=型号 [5]=状态 [6]=左右耳电量(半字节) [7]=充电标志|盒电量 [8]=开盖 [9]=颜色
         */
        fun parse(d: ByteArray, rssi: Int, now: Long = System.currentTimeMillis()): BleStatus? {
            // 必须是标准 Proximity Pairing：类型 0x07、长度 0x19（25）。其他 0x07 变体不含电量
            if (d.size < 27 || d[0].toInt() != 0x07 || d[1].toInt() != 0x19) return null
            fun u(i: Int) = d[i].toInt() and 0xFF
            val modelId = (u(3) shl 8) or u(4)
            val status = u(5)
            val pods = u(6)
            val flagsCase = u(7)
            val lid = u(8)

            val primaryLeft = (status shr 5) and 1 == 1
            val thisInCase = (status shr 6) and 1 == 1
            val swapEar = primaryLeft xor thisInCase
            val leftInEar = if (swapEar) status and 0x08 != 0 else status and 0x02 != 0
            val rightInEar = if (swapEar) status and 0x02 != 0 else status and 0x08 != 0

            val flipped = !primaryLeft
            val leftNibble = if (flipped) (pods shr 4) and 0xF else pods and 0xF
            val rightNibble = if (flipped) pods and 0xF else (pods shr 4) and 0xF
            val flags = (flagsCase shr 4) and 0xF

            return BleStatus(
                modelId = modelId,
                modelName = models[modelId] ?: "Apple headphones (0x%04X)".format(modelId),
                left = nibble(leftNibble),
                right = nibble(rightNibble),
                case = nibble(flagsCase and 0xF),
                leftCharging = if (flipped) flags and 0x02 != 0 else flags and 0x01 != 0,
                rightCharging = if (flipped) flags and 0x01 != 0 else flags and 0x02 != 0,
                caseCharging = flags and 0x04 != 0,
                leftInEar = leftInEar,
                rightInEar = rightInEar,
                primaryIsLeft = primaryLeft,
                lidOpen = (lid shr 3) and 1 == 0,
                rssi = rssi,
                seenAt = now,
            )
        }

        private fun nibble(n: Int): Int? = when (n) {
            in 0..9 -> n * 10
            in 10..14 -> 100
            else -> null // 0xF = 未知 / 不在线
        }
    }
}
