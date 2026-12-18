package com.yin.podsdroid.aap

import android.annotation.SuppressLint
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.feedback.Diagnostics.EqStage
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

sealed interface AapConnection {
    data object Idle : AapConnection
    data class Connecting(val deviceName: String) : AapConnection
    data class Connected(val deviceName: String, val address: String) : AapConnection
    /**
     * @param noSocket true：连 L2CAP socket 都建不出来；false：建出来了但耳机没接受
     * @param detail 系统给的原始错误，没有时为 null。给人看的文字由界面按当前语言拼
     * @param dropped 通道接通了，但耳机每次都马上把它断开，已经不再自动重连
     */
    data class Failed(val noSocket: Boolean, val detail: String?, val dropped: Boolean = false) : AapConnection
}

/**
 * 麦克风选了固定用左耳或右耳时，耳机重新连接后会回到「自动」：每次连上要把上次的选择再写一遍。
 * @param saved 上次在这台手机上选的；@param reported 这次连接里耳机自己报的（没报为 null）
 * @return 要重新写入的值；不用写时为 null
 */
internal fun micModeToReapply(saved: Int?, reported: Int?, manuallyChanged: Boolean = false): Int? =
    saved?.takeIf { !manuallyChanged && it in 1..2 && it != reported }

/** 按控制项跟踪待确认的写入。旧请求到期时不能撤掉后来写入的相同值。 */
internal class PendingControls {
    private val pending = ConcurrentHashMap<Int, AapMessage.Control>()

    fun register(request: AapMessage.Control) {
        pending[request.id] = request
    }

    fun acknowledge(id: Int) { pending.remove(id) }
    fun needsRetry(request: AapMessage.Control) = pending[request.id] === request
    fun discard(request: AapMessage.Control) {
        pending.computeIfPresent(request.id) { _, current -> current.takeUnless { it === request } }
    }
    fun clear() = pending.clear()
}

class ModeRequest(val mode: ListeningMode, val previous: ListeningMode? = null)
class StrengthRequest(val value: Int)

data class AapState(
    val pendingMode: ModeRequest? = null,
    val modeQueued: Boolean = false,
    val modeUnconfirmed: Boolean = false,
    val pendingStrength: StrengthRequest? = null,
    val reportedStrength: Int? = null,
    val connection: AapConnection = AapConnection.Idle,
    val battery: AapMessage.Battery? = null,
    val ear: AapMessage.EarDetection? = null,
    /** 主耳是不是左耳；耳机没报过为 null */
    val primaryLeft: Boolean? = null,
    /** 耳机声明的能力；没收到能力包为 null */
    val capabilities: AapMessage.Capabilities? = null,
    /** 控制命令当前值：identifier -> value */
    val controls: Map<Int, Int> = emptyMap(),
    /** 控制命令的第二个字节（少数设置用到，例如通话控制） */
    val controls2: Map<Int, Int> = emptyMap(),
    val info: AapMessage.DeviceInfo? = null,
    /** 耳机上报过才有：支持自定义均衡器 */
    val eq: AapMessage.Eq? = null,
) {
    val reportedMode get() = controls[Aap.Ctl.LISTENING_MODE]?.let(ListeningMode::of)
    // 中途回包保留在 controls 供诊断和超时回退使用，不能抢走最后一次点击的选中态。
    val displayMode get() = if (pendingMode != null) pendingMode.previous else reportedMode

    fun requestMode(mode: ListeningMode): AapState {
        if (pendingMode?.mode == mode) return this
        return copy(pendingMode = ModeRequest(mode, displayMode), modeQueued = true, modeUnconfirmed = false)
    }

    fun beginModeWrite(request: ModeRequest) =
        if (pendingMode === request) copy(modeQueued = false) else this

    fun reported(msg: AapMessage.Control): AapState {
        val isMode = msg.id == Aap.Ctl.LISTENING_MODE && ListeningMode.of(msg.value) != null
        val isStrength = msg.id == Aap.Ctl.AUTO_ANC_STRENGTH
        // 普通设置重复上报时复用当前状态；模式和强度仍要处理待确认的请求。
        if (!isMode && !isStrength && controls[msg.id] == msg.value && controls2[msg.id] == msg.value2) return this
        return copy(
            controls = controls + (msg.id to msg.value),
            controls2 = controls2 + (msg.id to msg.value2),
            pendingMode = pendingMode?.takeUnless { !modeQueued && isMode && it.mode.code == msg.value },
            modeUnconfirmed = modeUnconfirmed && !isMode,
            pendingStrength = pendingStrength?.takeUnless { isStrength && it.value == msg.value },
            reportedStrength = if (isStrength) msg.value else reportedStrength,
        )
    }

    fun needsModeRetry() = AirPodsModels.supportsAnc(info?.modelNumber) && reportedMode == null

    fun expire(request: ModeRequest) =
        if (pendingMode === request) copy(pendingMode = null, modeQueued = false, modeUnconfirmed = true) else this

    fun expire(request: StrengthRequest) =
        if (pendingStrength === request) copy(pendingStrength = null) else this
}

@SuppressLint("MissingPermission")
class AapClient(
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val diagnostics: Diagnostics,
    /** 上次给这副耳机（按蓝牙地址）写过的、耳机自己不上报的设置：identifier -> 两个字节 */
    private val recall: (String) -> Map<Int, Pair<Int, Int>> = { emptyMap() },
    private val remember: (String, AapMessage.Control) -> Unit = { _, _ -> },
) {
    private val _state = MutableStateFlow(AapState())
    val state: StateFlow<AapState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<AapMessage>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** 一次性的通知（对话感知、入睡），不属于可以反复读的状态 */
    val events: SharedFlow<AapMessage> = _events.asSharedFlow()

    private val unacked = PendingControls()
    private val manuallySet = ConcurrentHashMap.newKeySet<Int>()
    /** 这次连接里耳机自己报过的设置（和按上次写入的值先显示的那几项区分开） */
    private val reported = ConcurrentHashMap<Int, Int>()

    @Volatile private var socket: BluetoothSocket? = null
    /** 正在 connect() 的 socket，断开时要一起关掉 */
    @Volatile private var pending: BluetoothSocket? = null
    /** 每次 disconnect() 加一：之前发起的连接、之前的读线程看到数字变了就不再写状态 */
    @Volatile private var generation = 0
    private var readerJob: Job? = null
    private val writeLock = Mutex()
    private val connectLock = Mutex()
    private val watchdog = Executors.newSingleThreadScheduledExecutor()

    val isConnected get() = _state.value.connection is AapConnection.Connected

    /**
     * @param delayMs 先等多久再连
     * @param ready 给了的话，等待期间每隔一小会儿问一次；它一返回 true 就提前开始连，最晚仍是 [delayMs] 之后
     */
    fun connect(adapter: BluetoothAdapter, device: BluetoothDevice, delayMs: Long = 0, ready: (() -> Boolean?)? = null) {
        var gen = generation
        // 等待加密时也标记为连接中，避免回前台时重复发起连接。
        if (ready != null) {
            _state.update {
                if (it.connection is AapConnection.Idle || it.connection is AapConnection.Failed)
                    it.copy(connection = AapConnection.Connecting(displayName(device.name) ?: device.address))
                else it
            }
        }
        scope.launch(Dispatchers.IO) {
            if (ready == null) {
                if (delayMs > 0) delay(delayMs)
            } else {
                var waited = 0L
                var readable = false
                while (waited < delayMs) {
                    if (gen != generation) return@launch
                    val encrypted = ready()
                    if (encrypted == true) break
                    if (encrypted != null) readable = true
                    delay(READY_POLL_MS)
                    waited += READY_POLL_MS
                }
                if (waited < delayMs) {
                    // 刚就绪时耳机还在忙着建别的通道，稍等一下再连
                    diagnostics.record(Event.ENCRYPTED, waited.toInt())
                    delay(READY_SETTLE_MS)
                    log("链路已就绪（等了 ${waited + READY_SETTLE_MS} 毫秒），开始连接控制通道")
                } else {
                    diagnostics.record(if (readable) Event.READY_TIMEOUT else Event.ENCRYPTION_UNKNOWN)
                    log("等了 $delayMs 毫秒链路仍未就绪，照常连接控制通道")
                }
            }
            // 正在连接时再来的请求排队等待，而不是直接丢掉（例如耳机刚连上时触发的重连）
            connectLock.withLock {
                if (gen != generation) return@withLock diagnostics.record(Event.CONNECT_CANCELLED)
                val cur = _state.value.connection
                if (cur is AapConnection.Connected) {
                    if (cur.address == device.address) {
                        diagnostics.record(Event.ALREADY_CONNECTED)
                        return@withLock
                    }
                    // 要连的是另一副耳机：先断开现在这副
                    disconnect()
                    gen = generation
                }
                doConnect(adapter, device, gen)
            }
        }
    }

    private suspend fun doConnect(adapter: BluetoothAdapter, device: BluetoothDevice, gen: Int) {
        val name = displayName(device.name) ?: device.address
        _state.update {
            if (gen != generation) return
            it.copy(connection = AapConnection.Connecting(name))
        }
        log("连接 $name (${device.address}) 的 AAP 通道 PSM 0x1001 …")
        runCatching { adapter.cancelDiscovery() }

        var lastError: Throwable? = null
        var attempts = 0
        for ((candidate, route) in L2capSockets.candidates(adapter, device, Aap.PSM, log)) {
            if (attempts >= 4 || gen != generation) {
                runCatching { candidate.close() }
                break
            }
            val attempt = ++attempts
            diagnostics.record(when (route) {
                L2capSockets.Route.SECURE -> Event.SOCKET_SECURE
                L2capSockets.Route.INSECURE -> Event.SOCKET_INSECURE
                L2capSockets.Route.CONSTRUCTOR -> Event.SOCKET_CONSTRUCTOR
            }, attempt)
            pending = candidate
            // connect() 是阻塞调用，6 秒内没连上就强制关闭
            val timeout = watchdog.schedule({
                if (pending === candidate && gen == generation) diagnostics.record(Event.SOCKET_TIMEOUT, attempt)
                runCatching { candidate.close() }
            }, 6, TimeUnit.SECONDS)
            try {
                candidate.connect()
                timeout.cancel(false)
                // 先交接 socket 再核对代次，避免断开发生在核对与赋值之间。
                socket = candidate
                pending = null
                if (gen != generation) {
                    socket = null
                    runCatching { candidate.close() }
                    return
                }
                diagnostics.record(Event.SOCKET_CONNECTED)
                log("✅ L2CAP 已连接")
                onConnected(candidate, name, device.address)
                return
            } catch (e: Throwable) {
                timeout.cancel(false)
                pending = null
                runCatching { candidate.close() }
                if (gen != generation) return
                diagnostics.record(when (e) {
                    is SecurityException -> Event.SOCKET_DENIED
                    is IOException -> Event.SOCKET_IO_ERROR
                    else -> Event.SOCKET_OTHER_ERROR
                }, attempt)
                diagnostics.record(Event.SOCKET_FAILED, attempt)
                lastError = e
                log("  connect 失败: ${e.rootMessage()}")
            }
        }
        if (gen != generation) return
        if (attempts == 0) diagnostics.record(Event.NO_SOCKET) else diagnostics.record(Event.CONNECT_FAILED, attempts)
        val reason = when {
            attempts == 0 -> "无法创建 L2CAP socket：${lastError?.rootMessage() ?: "系统不支持隐藏 API"}"
            else -> "连接被拒绝：${lastError?.rootMessage() ?: "未知错误"}"
        }
        log("❌ $reason")
        _state.update {
            if (gen != generation) return
            it.copy(connection = AapConnection.Failed(noSocket = attempts == 0, detail = lastError?.rootMessage()))
        }
    }

    private suspend fun onConnected(s: BluetoothSocket, name: String, address: String) {
        // 耳机不上报的几项设置先按上次写入的值显示；耳机报了的话以它为准
        val saved = runCatching { recall(address) }.getOrDefault(emptyMap()).filterKeys { it in Aap.REMEMBERED }
        _state.update {
            if (socket !== s) return
            it.copy(
                connection = AapConnection.Connected(name, address),
                controls = saved.mapValues { (_, v) -> v.first } + it.controls,
                controls2 = saved.mapValues { (_, v) -> v.second } + it.controls2,
            )
        }
        readerJob = scope.launch(Dispatchers.IO) { readLoop(s) }
        diagnostics.record(Event.HANDSHAKE)
        handshake(s)
        delay(1500)
        if (socket !== s) return
        val state = _state.value
        if (state.info == null && state.battery == null) {
            diagnostics.record(Event.HANDSHAKE_RETRY)
            log("未收到设备信息和电量，重新握手")
            handshake(s)
            scope.launch {
                delay(CONFIRM_TIMEOUT_MS)
                val latest = _state.value
                if (socket === s && latest.info == null && latest.battery == null) {
                    diagnostics.record(Event.NO_DEVICE_DATA)
                }
            }
        } else if (state.needsModeRetry()) {
            // 收到电量不代表已经收到模式。只补订阅一次，不向耳机写入猜测的模式。
            diagnostics.record(Event.SUBSCRIBE_RETRY)
            send(Aap.REQUEST_NOTIFICATIONS, s)
        }
        val mic = micModeToReapply(
            saved[Aap.Ctl.MIC_MODE]?.first, reported[Aap.Ctl.MIC_MODE], Aap.Ctl.MIC_MODE in manuallySet,
        ) ?: return
        if (socket !== s) return
        if (send(Aap.control(Aap.Ctl.MIC_MODE, mic), s)) {
            diagnostics.record(Event.MIC_REAPPLIED, mic)
            log("麦克风恢复成上次选的${if (mic == 1) "右耳" else "左耳"}")
            _state.update { if (socket === s) it.copy(controls = it.controls + (Aap.Ctl.MIC_MODE to mic)) else it }
        }
    }

    private suspend fun handshake(s: BluetoothSocket) {
        send(Aap.HANDSHAKE, s)
        delay(200)
        send(Aap.FEATURE_FLAGS, s)
        delay(200)
        diagnostics.record(Event.SUBSCRIBE)
        send(Aap.REQUEST_NOTIFICATIONS, s)
        delay(200)
        send(Aap.EQ_UNLOCK, s)
    }

    private fun readLoop(s: BluetoothSocket) {
        val buf = ByteArray(2048)
        var first = true
        try {
            val input = s.inputStream
            while (true) {
                val n = input.read(buf)
                if (n < 0) {
                    if (socket === s) diagnostics.record(Event.READ_EOF)
                    break
                }
                if (n == 0) continue
                if (socket !== s) break // 这条连接已经被换掉了
                if (first) {
                    diagnostics.record(Event.FIRST_PACKET)
                    first = false
                }
                val packet = buf.copyOf(n)
                // 一个处理不了的包只丢掉它自己，连接照常
                try {
                    handle(packet)
                } catch (e: Exception) {
                    diagnostics.record(Event.PACKET_ERROR)
                    log("处理数据包出错（已忽略）: $e ← ${packet.hex(48)}")
                }
            }
        } catch (e: IOException) {
            if (socket === s) diagnostics.record(Event.READ_FAILED)
            log("连接断开: ${e.message}")
        } catch (e: Exception) {
            // 个别系统的蓝牙实现在连接关闭时抛的不是 IOException
            if (socket === s) diagnostics.record(Event.READ_FAILED)
            log("连接断开: $e")
        } finally {
            if (socket === s) {
                recordClosure()
                socket = null
                runCatching { s.close() }
                // 连接没了，上一次的电量、设置也一起清掉，免得下次连接时显示旧数据
                unacked.clear()
                manuallySet.clear()
                reported.clear()
                _state.update { AapState() }
            }
        }
    }

    private fun handle(packet: ByteArray) {
        val msg = Aap.parse(packet)
        when (msg) {
            is AapMessage.Battery -> {
                if (_state.value.battery != msg) diagnostics.battery(msg)
                log("← 电量 L=${msg.left?.level} R=${msg.right?.level} 盒=${msg.case?.level}")
                _state.update { it.copy(battery = msg) }
            }
            is AapMessage.EarDetection -> {
                if (_state.value.ear != msg) diagnostics.ear(msg)
                log("← 入耳 主=${msg.primary.name} 副=${msg.secondary.name}")
                _state.update { it.copy(ear = msg) }
            }
            is AapMessage.Capabilities -> {
                if (_state.value.capabilities != msg) diagnostics.capabilities(msg.summary())
                log("← 能力 ${msg.summary()}")
                _state.update { it.copy(capabilities = msg) }
            }
            is AapMessage.PrimaryBud -> {
                if (_state.value.primaryLeft != msg.left) diagnostics.record(Event.PRIMARY_BUD, if (msg.left) 1 else 2)
                log("← 主耳 ${if (msg.left) "左" else "右"}")
                _state.update { it.copy(primaryLeft = msg.left) }
            }
            is AapMessage.Conversation -> {
                log("← 对话感知 状态 ${msg.status}")
                _events.tryEmit(msg)
            }
            AapMessage.Sleep -> {
                log("← 入睡检测: ${packet.hex(32)}")
                _events.tryEmit(msg)
            }
            is AapMessage.Control -> {
                log("← 控制 0x%02X = %d, %d".format(msg.id, msg.value, msg.value2))
                unacked.acknowledge(msg.id)
                reported[msg.id] = msg.value
                val before = _state.getAndUpdate { it.reported(msg) }
                when (msg.id) {
                    Aap.Ctl.LISTENING_MODE -> diagnostics.modeReported(msg.value,
                        if (before.modeQueued) null else before.pendingMode?.mode)
                    Aap.Ctl.AUTO_ANC_STRENGTH -> {
                        diagnostics.record(Event.STRENGTH_REPORTED, msg.value)
                        if (before.pendingStrength?.value == msg.value) diagnostics.record(Event.STRENGTH_CONFIRMED, msg.value)
                    }
                    else -> diagnostics.controlReported(msg)
                }
            }
            is AapMessage.DeviceInfo -> {
                diagnostics.deviceInfo(msg)
                log("← 设备信息 ${msg.tokens.withIndex().joinToString(" | ") { "${it.index}=${it.value}" }}")
                _state.update { it.copy(info = msg) }
            }
            is AapMessage.Eq -> {
                diagnostics.eq(EqStage.REPORTED, msg.low, msg.mid, msg.high)
                log("← 均衡器 低=${msg.low} 中=${msg.mid} 高=${msg.high}（头 ${msg.h0} ${msg.h1}）")
                _state.update { it.copy(eq = msg) }
            }
            is AapMessage.Other -> {
                diagnostics.unhandledPacket(knownHeader = true)
                log("← opcode 0x%02X: %s".format(msg.opcode, packet.hex()))
            }
            null -> {
                diagnostics.unhandledPacket(knownHeader = false)
                log("← ${packet.hex(48)}")
            }
        }
    }

    fun setListeningMode(mode: ListeningMode) {
        val s = socket ?: return diagnostics.record(Event.MODE_UNAVAILABLE, mode.code)
        val request = _state.updateAndGet {
            if (it.pendingMode?.mode == mode) return diagnostics.record(Event.MODE_TAP_BUSY, mode.code)
            if (it.connection !is AapConnection.Connected || socket !== s) {
                return diagnostics.record(Event.MODE_UNAVAILABLE, mode.code)
            }
            it.requestMode(mode)
        }.pendingMode ?: return
        diagnostics.record(Event.MODE_REQUEST, mode.code)
        scope.launch(Dispatchers.IO) {
            val timeout = launch {
                delay(CONFIRM_TIMEOUT_MS)
                expireMode(request)
            }
            if (send(Aap.control(Aap.Ctl.LISTENING_MODE, mode.code), s, request)) {
                diagnostics.record(Event.MODE_WRITTEN, mode.code)
            } else {
                timeout.cancel()
                expireMode(request)
            }
        }
    }

    private fun expireMode(request: ModeRequest) {
        _state.update {
            if (it.pendingMode !== request) return
            it.expire(request)
        }
        diagnostics.record(Event.MODE_UNCONFIRMED, request.mode.code)
    }

    fun setControl(id: Int, value: Int, value2: Int = 0) {
        val strength = if (id == Aap.Ctl.AUTO_ANC_STRENGTH) StrengthRequest(value) else null
        val request = if (strength == null) AapMessage.Control(id, value, value2) else null
        if (request != null) diagnostics.controlRequested(request) else diagnostics.record(Event.STRENGTH_REQUEST, value)
        val s = socket
        if (s == null) {
            if (request != null) diagnostics.controlWritten(request, false)
            else diagnostics.record(Event.STRENGTH_WRITE_FAILED, value)
            return
        }
        manuallySet.add(id)
        scope.launch(Dispatchers.IO) {
            // 滑块先更新显示，诊断摘要只取耳机实际回报的值。
            _state.update {
                if (socket !== s) return@launch
                it.copy(controls = it.controls + (id to value), controls2 = it.controls2 + (id to value2),
                    pendingStrength = strength ?: it.pendingStrength)
            }
            // 写完马上就可能收到确认，不能等两次重新订阅结束后才登记。
            if (request != null) unacked.register(request)
            val written = send(Aap.control(id, value, value2), s, control = request)
            if (request != null) {
                if (!written) unacked.discard(request)
                diagnostics.controlWritten(request, written)
                if (written) {
                    // 连接中途打开对话感知时，耳机要重新收到一次能力声明和订阅才开始发通知，否则要等下次连接
                    if (id == Aap.Ctl.CONVERSATION_DETECT && value == 1) {
                        delay(200)
                        send(Aap.FEATURE_FLAGS, s)
                        delay(200)
                        send(Aap.REQUEST_NOTIFICATIONS, s)
                    }
                    if (id in Aap.REMEMBERED) {
                        (_state.value.connection as? AapConnection.Connected)?.let { remember(it.address, request) }
                    }
                    // 一直没回话就原样再写一次。有的设置耳机本来就不回话，所以再没回话也只记进诊断，不打扰用户
                    delay(CONTROL_RETRY_MS)
                    if (unacked.needsRetry(request) && socket === s) {
                        diagnostics.record(Event.CONTROL_RETRY, id)
                        send(Aap.control(id, value, value2), s)
                    }
                    delay(CONFIRM_TIMEOUT_MS - CONTROL_RETRY_MS)
                    unacked.discard(request)
                    diagnostics.controlTimeout(request)
                }
                return@launch
            }
            if (strength == null) return@launch
            if (written) {
                diagnostics.record(Event.STRENGTH_WRITTEN, value)
                delay(CONFIRM_TIMEOUT_MS)
            }
            val before = _state.getAndUpdate { it.expire(strength) }
            if (before.pendingStrength === strength) {
                diagnostics.record(if (written) Event.STRENGTH_UNCONFIRMED else Event.STRENGTH_WRITE_FAILED, value)
            }
        }
    }

    fun setEq(low: Int, mid: Int, high: Int) {
        diagnostics.eq(EqStage.REQUEST, low, mid, high)
        scope.launch(Dispatchers.IO) {
            val cur = _state.value.eq ?: return@launch diagnostics.eq(EqStage.FAILED, low, mid, high)
            val next = cur.with(low, mid, high)
            _state.update { it.copy(eq = next) }
            val written = send(Aap.eq(next))
            diagnostics.eq(if (written) EqStage.WRITTEN else EqStage.FAILED, next.low, next.mid, next.high)
        }
    }

    fun rename(name: String) {
        diagnostics.record(Event.RENAME_REQUEST)
        scope.launch(Dispatchers.IO) {
            diagnostics.record(if (send(Aap.rename(name))) Event.RENAME_WRITTEN else Event.RENAME_FAILED)
            _state.update { s -> s.copy(info = s.info?.copy(name = name)) }
        }
    }

    private suspend fun send(
        bytes: ByteArray, s: BluetoothSocket? = socket, request: ModeRequest? = null,
        control: AapMessage.Control? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        writeLock.withLock {
            if (s == null || socket !== s) return@withLock false
            if (request != null) {
                // 快速点 A → B → A 时，最后一次 A 排队期间收到的旧 A 不能取消新写入。
                val before = _state.getAndUpdate { it.beginModeWrite(request) }
                if (before.pendingMode !== request) return@withLock false
            }
            try {
                if (control != null) diagnostics.controlWriting(control)
                s.outputStream.write(bytes)
                s.outputStream.flush()
                log("→ ${bytes.hex(32)}")
                true
            } catch (e: IOException) {
                diagnostics.record(Event.WRITE_FAILED)
                log("发送失败: ${e.message}")
                false
            }
        }
    }

    private fun recordClosure() {
        _state.value.pendingMode?.let { diagnostics.record(Event.MODE_INTERRUPTED, it.mode.code) }
        _state.value.pendingStrength?.let { diagnostics.record(Event.STRENGTH_INTERRUPTED, it.value) }
        diagnostics.record(Event.SOCKET_CLOSED)
    }

    /** 还没开始连控制通道、但已经在请系统把耳机连上：界面先显示连接中 */
    fun markConnecting(device: BluetoothDevice) = _state.update {
        if (it.connection is AapConnection.Idle || it.connection is AapConnection.Failed)
            it.copy(connection = AapConnection.Connecting(displayName(device.name) ?: device.address))
        else it
    }

    /** 调试包模拟旧系统：不去连，直接按控制通道打不开处理。 */
    fun markUnavailable() {
        disconnect()
        _state.update { it.copy(connection = AapConnection.Failed(noSocket = false, detail = null)) }
    }

    /** 耳机连上就断、已经试过几次：停在失败状态，等用户自己重试或耳机重新连上手机 */
    fun markDropped() {
        disconnect()
        _state.update { it.copy(connection = AapConnection.Failed(noSocket = false, detail = null, dropped = true)) }
    }

    fun disconnect() {
        generation++
        val s = socket
        if (s != null) recordClosure()
        socket = null
        runCatching { pending?.close() }
        pending = null
        readerJob?.cancel()
        runCatching { s?.close() }
        unacked.clear()
        manuallySet.clear()
        reported.clear()
        _state.update { AapState() }
    }

    private companion object {
        const val CONFIRM_TIMEOUT_MS = 3000L
        const val CONTROL_RETRY_MS = 2000L
        const val READY_POLL_MS = 50L
        const val READY_SETTLE_MS = 100L
    }
}

private const val HEX_DIGITS = "0123456789ABCDEF"

/** 每收发一个包都会调用，所以不用 String.format（它每个字节都要解析一遍格式串） */
fun ByteArray.hex(max: Int = Int.MAX_VALUE): String {
    val n = minOf(size, max)
    val sb = StringBuilder(n * 3 + 16)
    for (i in 0 until n) {
        if (i > 0) sb.append(' ')
        val b = this[i].toInt()
        sb.append(HEX_DIGITS[(b shr 4) and 0xF]).append(HEX_DIGITS[b and 0xF])
    }
    if (size > max) sb.append(" …(").append(size).append("B)")
    return sb.toString()
}
