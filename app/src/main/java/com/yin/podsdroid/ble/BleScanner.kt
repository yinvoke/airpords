package com.yin.podsdroid.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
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

@SuppressLint("MissingPermission")
class BleScanner(
    private val adapter: BluetoothAdapter,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val diagnostics: Diagnostics,
) {
    private val _status = MutableStateFlow<BleStatus?>(null)
    val status: StateFlow<BleStatus?> = _status.asStateFlow()

    private val recent = HashMap<String, BleStatus>()
    private var scanning = false
    private var janitor: Job? = null

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = onResult(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::onResult)
        override fun onScanFailed(errorCode: Int) {
            scanning = false
            diagnostics.record(Event.BLE_SCAN_FAILED, errorCode)
            log("BLE 扫描失败，错误码 $errorCode")
        }
    }

    fun start() {
        if (scanning) return
        val scanner = adapter.bluetoothLeScanner ?: run {
            diagnostics.record(Event.BLE_UNAVAILABLE)
            log("蓝牙未开启，无法扫描")
            return
        }
        // 只按厂商 ID 过滤：部分 ROM（如 HyperOS）对带数据前缀的硬件过滤器处理有问题，收不到结果
        val filter = ScanFilter.Builder()
            .setManufacturerData(APPLE_ID, ByteArray(0))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        // 不加任何过滤器：HyperOS 的硬件过滤会吞掉 AirPods 5 的双记录广播；前台时允许无过滤扫描
        runCatching { scanner.startScan(null, settings, callback) }
            .onSuccess {
                scanning = true
                diagnostics.record(Event.BLE_SCAN_STARTED)
                log("开始 BLE 扫描 AirPods 广播")
            }
            .onFailure {
                diagnostics.record(Event.BLE_SCAN_FAILED)
                log("启动 BLE 扫描失败: ${it.message}")
            }

        janitor?.cancel()
        janitor = scope.launch {
            while (isActive) {
                delay(3_000)
                val now = System.currentTimeMillis()
                synchronized(recent) {
                    recent.entries.removeAll { now - it.value.seenAt > STALE_MS }
                    publish()
                }
            }
        }
    }

    fun stop() {
        janitor?.cancel()
        if (!scanning) return
        runCatching { adapter.bluetoothLeScanner?.stopScan(callback) }
        scanning = false
        diagnostics.record(Event.BLE_SCAN_STOPPED)
    }

    private var appleSeen = 0
    private var proximitySeen = 0

    private fun onResult(result: ScanResult) {
        val data = result.scanRecord?.getManufacturerSpecificData(APPLE_ID) ?: return
        appleSeen++
        if (appleSeen == 1 || appleSeen % 200 == 0) {
            log("BLE: 已收到 $appleSeen 个 Apple 广播（其中耳机广播 $proximitySeen 个）")
        }
        if (data.isNotEmpty() && data[0].toInt() == 0x07 && proximitySeen < 30) {
            log("BLE raw ${result.device.address} rssi=${result.rssi}: ${data.joinToString(" ") { "%02X".format(it) }}")
        }
        val parsed = parse(data, result.rssi) ?: return
        if (proximitySeen++ == 0) log("BLE: 收到耳机广播 ${parsed.modelName} rssi=${result.rssi}")
        synchronized(recent) {
            // BLE 地址是随机的，无法和经典蓝牙 MAC 对应；取信号最强的那副当作"你的耳机"
            recent[result.device.address] = parsed
            publish()
        }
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
         * [0]=0x07 类型 [1]=长度 [2]=前缀 [3..4]=型号 [5]=状态 [6]=左右耳电量(半字节) [7]=充电标志|盒电量 [8]=开盖 [9]=颜色
         */
        fun parse(d: ByteArray, rssi: Int): BleStatus? {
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
                seenAt = System.currentTimeMillis(),
            )
        }

        private fun nibble(n: Int): Int? = when (n) {
            in 0..9 -> n * 10
            in 10..14 -> 100
            else -> null // 0xF = 未知 / 不在线
        }
    }
}
