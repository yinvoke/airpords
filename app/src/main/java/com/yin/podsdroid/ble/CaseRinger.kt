package com.yin.podsdroid.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 让充电盒响铃的进展 */
sealed interface CaseRing {
    data object Idle : CaseRing
    data object Searching : CaseRing
    /**
     * @param closeness 0（远）到 1（就在手边），响的时候一直在更新
     * @param beat 第几声，从 1 开始；界面靠它知道新的一声开始了
     * @param trend 正在靠近还是走远；没怎么动时是 null
     */
    data class Ringing(val nearness: Nearness, val closeness: Float, val beat: Int, val trend: Trend? = null) : CaseRing
    /** 响着响着收不到信号了：多半是走出了范围。还在找，回到范围里会接着响 */
    data object Lost : CaseRing
    data class Ended(val reason: Reason) : CaseRing

    /** 诊断日志记的是序号，新的加在最后。[UNKNOWN]：还不知道用户的耳机是什么型号，分不清哪个充电盒是自己的 */
    enum class Reason { NOT_FOUND, NEAR_OWNER, BLUETOOTH_OFF, NO_PERMISSION, LOCATION_OFF, FAILED, UNKNOWN }

    val active: Boolean get() = this is Searching || this is Ringing || this is Lost
}

/**
 * 找到用户的充电盒并让它一直响，直到用户停止或满 [RING_MS]。协议见 [CaseProtocol]。
 * 充电盒的地址会换、也不能配对，所以每次都要先扫描，连上后核对身份再响；认不准的一律不响。
 * 所有方法都要在主线程调用。
 */
@SuppressLint("MissingPermission")
class CaseRinger(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val diagnostics: Diagnostics,
    private val lastOwn: (CaseIdentity) -> String?,
    private val saveOwn: (String, CaseIdentity) -> Unit,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private val _state = MutableStateFlow<CaseRing>(CaseRing.Idle)
    val state: StateFlow<CaseRing> = _state.asStateFlow()

    private var job: Job? = null
    /** 系统限制的是整个 App 的扫描次数，这里只用一小部分，其余留给 [BleScanner] */
    private val budget = ScanBudget(max = 2)

    /** 平滑后的信号强度、它对应的远近、响到第几声 */
    private var signal: Float? = null
    private var near: Nearness? = null
    /** [signal] 是扫描时读到的：和连上后读到的差十来个 dBm，连上后要从头算 */
    private var scanned = false
    private val trend = TrendFinder()
    private var beat = 0
    /** 最近没连上过的陌生配件和时间：下次找的时候排到后面，不再先在它们身上耗 */
    private val strangers = HashMap<String, Long>()
    /** 试过、确定不是充电盒的配件和时间。它们的地址也是一天一换，这段时间里不用再连 */
    private val notCases = HashMap<String, Long>()

    /** 正在提前准备：照样找、连、核对，但不响，也不改 [state] */
    private var silent = false
    private var preparedFor: CaseIdentity? = null
    private var warming: Job? = null
    private var searchUntil = 0L
    /** 用户点响铃的时刻，用来记从点下到出声等了多久 */
    private var tappedAt = 0L
    private var current: Link? = null
    private var losing: Job? = null

    /** 「查找」页开着时先把充电盒认出来、连好，点响铃马上就响。最多准备 [WARM_MS] */
    fun prepare(known: CaseIdentity?) {
        if (known == null || _state.value.active || preparing) return
        silent = true
        diagnostics.record(Event.CASE_RING_PREPARE)
        launchRun(known, WARM_MS)
        warming = scope.launch {
            delay(WARM_MS)
            release()
        }
    }

    private val preparing get() = silent && job?.isActive == true

    /** 离开「查找」页：准备到一半的不要了。已经在响的不归这里管 */
    fun release() {
        if (!silent) return
        silent = false
        job?.cancel()
        warming?.cancel()
    }

    /** @param blocked 现在就能看出来做不了的原因 */
    fun start(known: CaseIdentity?, blocked: CaseRing.Reason? = null) {
        if (_state.value.active) return
        // 0 从头找，1 正在准备，2 已经连好
        val stage = if (!preparing || preparedFor != known) 0 else if (current?.ready == true) 2 else 1
        diagnostics.record(Event.CASE_RING_REQUEST, stage)
        if (blocked != null) return end(blocked)
        if (known == null) return end(CaseRing.Reason.UNKNOWN)
        log("充电盒响铃：点了响铃，${listOf("从头找", "正在准备", "已经连好")[stage]}")
        if (stage == 0) release()
        tappedAt = now()
        silent = false
        warming?.cancel()
        _state.value = CaseRing.Searching
        beat = 0
        if (stage > 0) {
            searchUntil = now() + SEARCH_MS
            current?.wake()
        } else launchRun(known, SEARCH_MS)
    }

    private fun launchRun(known: CaseIdentity, searchMs: Long) {
        val previous = job
        preparedFor = known
        signal = null
        near = null
        trend.clear()
        searchUntil = now() + searchMs
        job = scope.launch {
            // 上一次停止时还要把「停止」发给充电盒，等它收尾
            previous?.cancelAndJoin()
            run(known)
        }
    }

    fun stop() {
        // 离开页面时也会走到这里：把上次的结果清掉
        if (!_state.value.active) { _state.value = CaseRing.Idle; return }
        log("充电盒响铃：用户停止")
        diagnostics.record(Event.CASE_RING_STOPPED)
        _state.value = CaseRing.Idle
        job?.cancel()
    }

    private fun end(reason: CaseRing.Reason) {
        if (silent) return
        diagnostics.record(Event.CASE_RING_ENDED, reason.ordinal)
        log("充电盒响铃：结束，原因 $reason")
        _state.value = CaseRing.Ended(reason)
    }

    private fun timeUp() {
        log("充电盒响铃：响满时间，自动停止")
        diagnostics.record(Event.CASE_RING_STOPPED, 1)
        _state.value = CaseRing.Idle
    }

    /** 读到一次新的信号强度 */
    private fun heard(rssi: Int) {
        val s = smoothSignal(signal, rssi)
        signal = s
        near = nearness(s.roundToInt(), near)
    }

    private fun show(s: CaseRing) {
        if (!silent) _state.value = s
    }

    /** 响的时候读到的强度：除了远近，还看走对没有 */
    private fun heardWhileRinging(rssi: Int) {
        if (scanned) {
            scanned = false
            signal = null
        }
        heard(rssi)
        val before = trend.trend
        val now = trend.hear(rssi, now())
        if (now == before || now == null) return
        log("充电盒响铃：${if (now == Trend.CLOSER) "信号变强" else "信号变弱"}，${signal?.roundToInt()}dBm")
        diagnostics.record(if (now == Trend.CLOSER) Event.CASE_RING_CLOSER else Event.CASE_RING_AWAY, signal?.roundToInt())
    }

    /** 充电盒每 10 秒断开一次，几秒就能连回来。过了 [LOST_MS] 还没连回来才算没信号 */
    private fun dropped() {
        if (losing?.isActive == true || _state.value !is CaseRing.Ringing) return
        losing = scope.launch {
            delay(LOST_MS)
            if (_state.value !is CaseRing.Ringing) return@launch
            log("充电盒响铃：没有信号了，之前 ${signal?.roundToInt()}dBm")
            diagnostics.record(Event.CASE_RING_LOST, signal?.roundToInt())
            // 再收到时人已经走到别处，从头算
            signal = null
            near = null
            trend.clear()
            show(CaseRing.Lost)
        }
    }

    private fun showRinging() {
        losing?.cancel()
        show(CaseRing.Ringing(near ?: Nearness.AROUND, signal?.let(::closeness) ?: 0f, beat, trend.trend))
    }

    /** 不用扫描就能连的写法要 Android 13；更早的系统先扫到再连 */
    private fun remembered(address: String): BluetoothDevice? =
        if (Build.VERSION.SDK_INT < 33) null
        else runCatching { adapter.getRemoteLeDevice(address, BluetoothDevice.ADDRESS_TYPE_RANDOM) }.getOrNull()

    private suspend fun run(known: CaseIdentity) {
        val scan = Scan()
        log("充电盒响铃：${if (silent) "提前准备" else "开始找"}，${if (lastOwn(known) != null) "记得地址" else "不记得地址"}")
        notCases.values.removeAll { now() - it > STRANGER_MS }
        val rejected = HashSet(notCases.keys)
        val failures = HashMap<String, Int>()
        strangers.values.removeAll { now() - it > STRANGER_MS }
        for (address in strangers.keys) failures[address] = 1
        /** 记得的那个地址。先直接连它，看到它就只连它 */
        var hint = lastOwn(known)
        var direct = hint?.let(::remembered)
        var own: BluetoothDevice? = null
        var nearOwner = false
        var ringUntil = 0L
        try {
            while (true) {
                if (ringUntil != 0L && now() >= ringUntil) {
                    return if (_state.value == CaseRing.Lost) end(CaseRing.Reason.NOT_FOUND) else timeUp()
                }
                // 直接连要等它下一次广播，同时开着扫描：地址要是换过了，不用再从头等
                val device = own ?: direct?.also { scan.startNow() } ?: search(scan, rejected, failures, hint)
                    ?: return end(when {
                        scan.failed -> CaseRing.Reason.FAILED
                        nearOwner -> CaseRing.Reason.NEAR_OWNER
                        else -> CaseRing.Reason.NOT_FOUND
                    })
                direct = null
                val address = device.address
                val link = Link(device, if (own == null && address != hint) STRANGER_CONNECT_MS else CONNECT_MS)
                current = link
                try {
                    val opened = link.open()
                    if (opened == Opened.NOT_CASE) {
                        rejected += address
                        notCases[address] = now()
                        log("充电盒响铃：$address 不是充电盒")
                        continue
                    }
                    if (opened == Opened.FAILED || (own == null && !link.verify(known, rejected))) {
                        if (address in rejected) {
                            // 记错了，当没记过
                            if (address == hint) hint = null
                            continue
                        }
                        val n = (failures[address] ?: 0) + 1
                        failures[address] = n
                        if (own == null && address != hint) strangers[address] = now()
                        log("充电盒响铃：$address 没连上，第 $n 次，${link.where()}")
                        diagnostics.record(Event.CASE_RING_LINK_FAILED, link.step)
                        if (own == null && address == hint) delay(PICK_MS) // 自己的不放弃，走近些就连上了
                        else if (n >= MAX_FAILURES) {
                            // 正在响的那个突然连不上：多半是走远了，回去重新找
                            if (own != null) {
                                own = null
                                searchUntil = now() + SEARCH_MS
                                failures.remove(address)
                            } else rejected += address
                        }
                        continue
                    }
                    failures.remove(address)
                    scan.stop()
                    own = device
                    hint = address
                    saveOwn(address, known)
                    strangers.remove(address)
                    // 还没点响铃：连着等。充电盒 10 秒会断开一次，断了就再连
                    if (silent && !link.hold()) continue
                    // 刚好离开页面时不能响
                    currentCoroutineContext().ensureActive()
                    if (ringUntil == 0L) ringUntil = now() + RING_MS
                    when (link.ring(ringUntil)) {
                        Rang.TIME_UP -> return timeUp()
                        Rang.REFUSED -> {
                            nearOwner = true
                            own = null
                            rejected += address
                            show(CaseRing.Searching)
                        }
                        // 充电盒每次最多让连 10 秒，断开是正常的：接着连同一个
                        Rang.DROPPED -> {
                            log("充电盒响铃：断开了，接着连，${link.where()}")
                            diagnostics.record(Event.CASE_RING_DROPPED, beat)
                            dropped()
                        }
                    }
                } finally {
                    if (current === link) current = null
                    withContext(NonCancellable) { link.close() }
                }
            }
        } finally {
            losing?.cancel()
            scan.stop()
        }
    }

    private suspend fun search(scan: Scan, rejected: Set<String>, failures: Map<String, Int>, hint: String?): BluetoothDevice? {
        if (!scan.start()) return null
        while (now() < searchUntil && !scan.failed) {
            pickCase(scan.seen.values, rejected, now(), now() - scan.startedAt, failures, hint, only = beat > 0)?.let { pick ->
                log("充电盒响铃：试 ${pick.address} ${pick.rssi}dBm")
                diagnostics.record(Event.CASE_RING_CANDIDATE, pick.rssi)
                signal = null
                near = null
                heard(pick.rssi)
                scanned = true
                return scan.devices[pick.address]
            }
            delay(PICK_MS)
        }
        diagnostics.record(Event.CASE_RING_SEEN, scan.seen.size)
        return null
    }

    /** 找苹果「查找」网络配件的广播。整个寻找过程只开一次 */
    private inner class Scan : ScanCallback() {
        val seen = ConcurrentHashMap<String, CaseSighting>()
        val devices = ConcurrentHashMap<String, BluetoothDevice>()
        var startedAt = 0L
        @Volatile var failed = false
        private var running = false

        suspend fun start(): Boolean {
            if (running) return true
            delay(budget.waitMs(now()))
            return startNow()
        }

        /** 系统限制次数用完时不等，直接返回 false */
        fun startNow(): Boolean {
            if (running) return true
            if (budget.waitMs(now()) > 0) return false
            val scanner = adapter.bluetoothLeScanner
            // 不加过滤器：HyperOS 上实测这样收得到
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setLegacy(false).build()
            running = scanner != null && runCatching { scanner.startScan(null, settings, this) }
                .onFailure { log("充电盒响铃：扫描开不起来 $it") }.isSuccess
            failed = !running
            startedAt = now()
            budget.mark(startedAt)
            return running
        }

        fun stop() {
            if (!running) return
            running = false
            runCatching { adapter.bluetoothLeScanner?.stopScan(this) }
        }

        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val near = CaseProtocol.nearOwner(result.scanRecord?.getServiceData(ADVERT)) ?: return
            val address = result.device.address
            devices[address] = result.device
            if (seen.put(address, CaseSighting(address, result.rssi, near, now())) == null) {
                log("充电盒响铃：看到 $address ${result.rssi}dBm 主人在旁=$near")
            }
        }

        override fun onScanFailed(errorCode: Int) {
            failed = true
            diagnostics.record(Event.BLE_SCAN_FAILED, errorCode)
            log("充电盒响铃：扫描失败 $errorCode")
        }
    }

    private enum class Opened { READY, NOT_CASE, FAILED }
    private enum class Rang { TIME_UP, REFUSED, DROPPED }

    private sealed interface Signal {
        data object Up : Signal
        data object Down : Signal
        data object Services : Signal
        data object Subscribed : Signal
        data object Written : Signal
        data object Wake : Signal
        data class Rssi(val value: Int) : Signal
        data class Answer(val reply: CaseProtocol.Reply) : Signal
    }

    /** 和一个配件的一次连接。回调来自系统的蓝牙线程，全部转成 [Signal] 排队，在协程里按顺序处理 */
    private inner class Link(private val device: BluetoothDevice, private val connectMs: Long) : BluetoothGattCallback() {
        private val signals = Channel<Signal>(Channel.UNLIMITED)
        private var gatt: BluetoothGatt? = null
        private var control: BluetoothGattCharacteristic? = null
        private var down = false
        private var sounding = false
        private val openedAt = now()
        /** 走到哪一步：1 等连上，2 读服务，3 订阅，4 核对身份，5 都好了 */
        var step = 1
            private set
        @Volatile private var status = 0

        fun where() = "停在第 $step 步，用了 ${now() - openedAt} 毫秒，系统状态 $status"
        /** 已经连好并核对过，正等着响 */
        var ready = false
            private set

        /** 用户点了响铃 */
        fun wake() { signals.trySend(Signal.Wake) }

        /** 连着不响，等用户点。@return false 表示先断开了 */
        suspend fun hold(): Boolean {
            log("充电盒响铃：提前连好了，等着点响铃")
            diagnostics.record(Event.CASE_RING_READY)
            ready = true
            while (silent && !down) if (signals.receive() is Signal.Down) down = true
            if (down) log("充电盒响铃：等的时候断开了，${where()}")
            return !down
        }

        private suspend inline fun <reified T : Signal> await(ms: Long): T? = withTimeoutOrNull(ms) {
            var hit: T? = null
            while (hit == null && !down) {
                val s = signals.receive()
                if (s is Signal.Down) down = true
                if (s is T) hit = s
            }
            hit
        }

        suspend fun open(): Opened {
            val g = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE) ?: return Opened.FAILED
            gatt = g
            await<Signal.Up>(connectMs) ?: return Opened.FAILED
            step = 2
            val up = now()
            if (!g.discoverServices()) return Opened.FAILED
            await<Signal.Services>(DISCOVER_MS) ?: return Opened.FAILED
            // 只有充电盒才有的服务。AirTag、单只耳机也走同一套协议，没有它就不碰：耳机可能正戴在耳朵里
            if (g.getService(CASE_ONLY) == null) {
                diagnostics.record(Event.CASE_RING_NOT_CASE)
                return Opened.NOT_CASE
            }
            step = 3
            val c = g.getService(NON_OWNER)?.getCharacteristic(NON_OWNER_CONTROL) ?: return Opened.NOT_CASE
            control = c
            g.setCharacteristicNotification(c, true)
            val d = c.getDescriptor(CLIENT_CONFIG) ?: return Opened.FAILED
            if (!subscribe(g, d)) return Opened.FAILED
            await<Signal.Subscribed>(REPLY_MS) ?: return Opened.FAILED
            step = 4
            log("充电盒响铃：连上 ${device.address}，连接 ${up - openedAt} 毫秒，读服务和订阅 ${now() - up} 毫秒")
            diagnostics.record(Event.CASE_RING_LINKED, (now() - openedAt).toInt())
            return Opened.READY
        }

        /** 核对是不是用户自己的。确定不是的记进 [rejected]；读不到时返回 false，由调用方决定要不要再试 */
        suspend fun verify(known: CaseIdentity, rejected: MutableSet<String>): Boolean {
            val product = ask(CaseProtocol.GET_PRODUCT) { it as? CaseProtocol.Reply.Product } ?: return false
            val firmware = ask(CaseProtocol.GET_FIRMWARE) { it as? CaseProtocol.Reply.Firmware }
            val own = product.vendor == APPLE_ID && isOwnCase(product.id, firmware?.major, known)
            log("充电盒响铃：产品 %04X 固件 %s，记录里是 %s，%s".format(
                product.id, firmware?.major ?: "?", known.encode(), if (own) "相符" else "不是这一个"))
            diagnostics.record(if (own) Event.CASE_RING_MATCHED else Event.CASE_RING_OTHER, product.id)
            if (own) step = 5 else rejected += device.address
            return own
        }

        suspend fun ring(until: Long): Rang {
            step = 5
            while (now() < until) {
                val result = ask(CaseProtocol.SOUND_START) { r ->
                    (r as? CaseProtocol.Reply.Result)?.takeIf { it.op == CaseProtocol.SOUND_START }
                } ?: return Rang.DROPPED
                if (result.status != 0) {
                    diagnostics.record(Event.CASE_RING_REFUSED, result.status)
                    log("充电盒响铃：充电盒不接受，状态 ${result.status}")
                    return Rang.REFUSED
                }
                sounding = true
                val waited = now() - tappedAt
                log("充电盒响铃：开始响第 ${beat + 1} 声，离点下 $waited 毫秒")
                if (beat == 0) diagnostics.record(Event.CASE_RING_STARTED, waited.toInt())
                beat++
                showRinging()
                val ended = soundEnds()
                log("充电盒响铃：第 $beat 声，${signal?.roundToInt()}dBm $near")
                if (!ended) return Rang.DROPPED
                sounding = false
            }
            return Rang.TIME_UP
        }

        /** 等这一声响完，期间不停地读信号强度。返回 false 表示中途断开了 */
        private suspend fun soundEnds(): Boolean = coroutineScope {
            val poll = launch {
                while (true) {
                    gatt?.readRemoteRssi()
                    delay(RSSI_MS)
                }
            }
            val ended = withTimeoutOrNull(SOUND_MS) {
                var ended = false
                while (!down && !ended) when (val s = signals.receive()) {
                    Signal.Down -> down = true
                    is Signal.Rssi -> { heardWhileRinging(s.value); showRinging() }
                    is Signal.Answer -> ended = s.reply == CaseProtocol.Reply.SoundDone
                    else -> Unit
                }
                ended
            }
            poll.cancel()
            ended == true
        }

        /** 发一条指令，等到写完并且收到要的答复。两者先后不定，要都等到才能发下一条 */
        private suspend fun <T : Any> ask(op: Int, want: (CaseProtocol.Reply) -> T?): T? {
            if (down || !write(op)) return null
            return withTimeoutOrNull(REPLY_MS) {
                var written = false
                var answer: T? = null
                while (!down && (!written || answer == null)) when (val s = signals.receive()) {
                    Signal.Down -> down = true
                    Signal.Written -> written = true
                    is Signal.Answer -> want(s.reply)?.let { answer = it }
                    else -> Unit
                }
                answer.takeIf { written }
            }
        }

        private fun write(op: Int): Boolean {
            val g = gatt ?: return false
            val c = control ?: return false
            val bytes = CaseProtocol.command(op)
            return if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else @Suppress("DEPRECATION") {
                c.value = bytes
                g.writeCharacteristic(c)
            }
        }

        private fun subscribe(g: BluetoothGatt, d: BluetoothGattDescriptor): Boolean {
            val on = BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            return if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, on) == BluetoothStatusCodes.SUCCESS
            } else @Suppress("DEPRECATION") {
                d.value = on
                g.writeDescriptor(d)
            }
        }

        /** 还在响就先让它停，再断开 */
        suspend fun close() {
            val g = gatt ?: return
            if (sounding && !down && write(CaseProtocol.SOUND_STOP)) await<Signal.Written>(STOP_MS)
            g.disconnect()
            if (!down) await<Signal.Down>(STOP_MS)
            g.close()
            gatt = null
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            this.status = status
            signals.trySend(if (newState == BluetoothProfile.STATE_CONNECTED) Signal.Up else Signal.Down)
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            // 没读全时不能当成「不是充电盒」
            signals.trySend(if (status == BluetoothGatt.GATT_SUCCESS) Signal.Services else Signal.Down)
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) signals.trySend(Signal.Subscribed)
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            signals.trySend(Signal.Written)
        }
        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) signals.trySend(Signal.Rssi(rssi))
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = answer(value)
        @Deprecated("Android 12 只有这一个")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) answer(c.value ?: return)
        }
        private fun answer(value: ByteArray) {
            CaseProtocol.parse(value)?.let { signals.trySend(Signal.Answer(it)) }
        }
    }

    private companion object {
        const val APPLE_ID = 0x004C
        val ADVERT: ParcelUuid = ParcelUuid.fromString("0000fcb2-0000-1000-8000-00805f9b34fb")
        val NON_OWNER: UUID = UUID.fromString("15190001-12f4-c226-88ed-2ac5579f2a85")
        val NON_OWNER_CONTROL: UUID = UUID.fromString("8e0c0001-1d68-fb92-bf61-48377421680e")
        val CASE_ONLY: UUID = UUID.fromString("2ee26cd4-c04e-41ce-905a-b4054f5d1770")
        val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** 最多找多久 */
        const val SEARCH_MS = 40_000L
        /** 最多响多久 */
        const val RING_MS = 60_000L
        const val PICK_MS = 300L
        /** 停在「查找」页一直不点，准备这么久就停，省电 */
        const val WARM_MS = 60_000L
        /** 自己的充电盒：它最长隔 6 秒才广播一次，要等得到 */
        const val CONNECT_MS = 7_000L
        /** 还不知道是谁的：多半是不让连的，早点换下一个 */
        const val STRANGER_CONNECT_MS = 5_000L
        const val STRANGER_MS = 30 * 60_000L
        const val DISCOVER_MS = 6_000L
        const val REPLY_MS = 3_000L
        /** 响的时候隔多久读一次信号强度 */
        const val RSSI_MS = 200L
        const val LOST_MS = 5_000L
        /** 一声响约 2.6 秒 */
        const val SOUND_MS = 4_500L
        const val STOP_MS = 800L
        const val MAX_FAILURES = 3
    }
}
