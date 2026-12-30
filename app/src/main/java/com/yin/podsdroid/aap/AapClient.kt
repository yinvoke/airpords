package com.yin.podsdroid.aap

import android.annotation.SuppressLint
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.feedback.Diagnostics.EqStage
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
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
     * @param taken 耳机的控制会话又被手机上别的程序接管了，不再自动抢回来
     */
    data class Failed(
        val noSocket: Boolean, val detail: String?, val dropped: Boolean = false, val taken: Boolean = false,
    ) : AapConnection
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

/** 为什么要换一条控制通道。@param limit 耳机每次连上手机最多自动换几次：再多就是在和别的程序来回抢 */
internal enum class Renew(val limit: Int) {
    /** 用户点出来的，不限次数 */
    USER(Int.MAX_VALUE),
    /** 会话被别的程序接管 */
    TAKEN(1),
    /**
     * 耳机完全不理这条通道：别的程序同时在连，两边都落空了。要留两次：第一次换的时候对方多半也在重试，又会撞上；
     * 对方试完停下来以后再换就通了
     */
    SILENT(2),
    /** 别的都正常，只缺电量 */
    NO_BATTERY(1),
}

/** 每种原因各自计数，用户自己刷新、重试或耳机重新连上手机时重新计 */
internal class RenewBudget {
    private val used = ConcurrentHashMap<Renew, Int>()
    /** @return 还能不能再换一次；能换就算用掉一次 */
    fun take(why: Renew) = used.merge(why, 1, Int::plus)!! <= why.limit
    fun reset() = used.clear()
}

/**
 * 哪条通道的握手被耳机拒绝了。0x85 有两种意思：通道先前握手成功过，再握一次就会回它，一切正常；
 * 从没成功过却回它，说明几个程序抢着连，这条通道已经落空。
 */
internal class Handshakes<T : Any> {
    private var accepted: T? = null
    private var refused: T? = null
    @Synchronized fun reply(channel: T, status: Int) {
        if (status == 0) {
            accepted = channel
            refused = null
        } else if (accepted !== channel) refused = channel
    }
    @Synchronized fun isRefused(channel: T) = refused === channel
    @Synchronized fun clear() {
        accepted = null
        refused = null
    }
}

/** 头部动作数据的状态 */
enum class MotionFeed {
    OFF,
    /** 已经请耳机开始报，还没收到 */
    STARTING,
    ON,
    /** 几种打开方式都试过了，耳机一直没有报 */
    NONE,
}

internal fun earPreferenceOf(saved: Map<Int, Pair<Int, Int>>): Boolean? =
    saved[Aap.Ctl.EAR_DETECTION]?.first?.takeIf { it in 1..2 }?.let { it == 1 }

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
    val earPreference: Boolean? = null,
    val ear: AapMessage.EarDetection? = null,
    /** 本次连接的佩戴变化次数，用来区分重复包和被 StateFlow 合并的摘戴。 */
    val earRevision: Int = 0,
    /** 主耳是不是左耳；耳机没报过为 null */
    val primaryLeft: Boolean? = null,
    /** 耳机声明的能力；没收到能力包为 null */
    val capabilities: AapMessage.Capabilities? = null,
    /** 当前连接是否声明过可解析的动作传感器。传感器列表可能分多包到达。 */
    val motionSensor: Boolean = false,
    /** 控制命令当前值：identifier -> value */
    val controls: Map<Int, Int> = emptyMap(),
    /** 控制命令的第二个字节（少数设置用到，例如通话控制） */
    val controls2: Map<Int, Int> = emptyMap(),
    val info: AapMessage.DeviceInfo? = null,
    /** 耳机上报过才有：支持自定义均衡器 */
    val eq: AapMessage.Eq? = null,
) {
    // 本机偏好只在耳机没有明确回报时使用，不能当作耳机确认。
    val earEnabled get() = when (controls[Aap.Ctl.EAR_DETECTION]) {
        1 -> true
        2 -> false
        else -> earPreference != false
    }

    internal fun withEarPreference(enabled: Boolean) = copy(
        earPreference = enabled,
        controls = controls - Aap.Ctl.EAR_DETECTION,
        controls2 = controls2 - Aap.Ctl.EAR_DETECTION,
    )

    internal fun reported(msg: AapMessage.EarDetection) =
        if (msg == ear) this else copy(ear = msg, earRevision = earRevision + 1)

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

    /** 显示已连接，但耳机没给电量，或者没理会上一次切换：用户下拉刷新时要重新接一条通道，不能什么都不做 */
    val stuck get() = connection is AapConnection.Connected && (battery == null || modeUnconfirmed)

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

    private val _motion = MutableSharedFlow<MotionSample>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** 头部动作，[setMotion] 打开以后才有 */
    val motion: SharedFlow<MotionSample> = _motion.asSharedFlow()
    private val _motionFeed = MutableStateFlow(MotionFeed.OFF)
    val motionFeed: StateFlow<MotionFeed> = _motionFeed.asStateFlow()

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

    /** 上一次连的是哪一副，重新接通道时用 */
    @Volatile private var target: Pair<BluetoothAdapter, BluetoothDevice>? = null
    /** 会话已经被别的程序接管的那条通道 */
    @Volatile private var takenSocket: BluetoothSocket? = null
    private val handshakes = Handshakes<BluetoothSocket>()
    private val renewals = RenewBudget()
    /** 正在换通道：旧的已经关了，新的还没接通 */
    @Volatile var renewing = false
        private set
    /** 收到过多少个包，只用来判断耳机还回不回话。只有读线程写 */
    @Volatile private var received = 0
    /** 正在等的那次握手应答，读线程收到后放行 */
    @Volatile private var handshakeReply: CompletableDeferred<Unit>? = null

    @Volatile private var motionIntervalUs = 0
    private val motionPacer = MotionPacer()
    private var postureIntervalUs = Sensors.POSTURE_US
    private var motionJob: Job? = null
    /** 握过手的那条通道。握手之前发的命令耳机不理 */
    private var handshaken: BluetoothSocket? = null
    /** 用哪个编号打开的，停止时先试它 */
    @Volatile private var motionService = 0
    /** 这副耳机声明的传感器 */
    @Volatile private var sensors: Map<Int, String> = emptyMap()
    @Volatile private var ears: FloatArray? = null
    /** 收到过多少个动作数据包。只有读线程写 */
    @Volatile private var motionPackets = 0
    @Volatile private var motionSamples = 0L

    val isConnected get() = _state.value.connection is AapConnection.Connected

    /**
     * @param delayMs 先等多久再连
     * @param ready 给了的话，等待期间每隔一小会儿问一次；它一返回 true 就提前开始连，最晚仍是 [delayMs] 之后。
     * 只有耳机刚连上手机时才给
     * @param byUser 用户自己点的重试或下拉刷新：已经连着但数据不全时，换一条通道重新来
     */
    fun connect(
        adapter: BluetoothAdapter, device: BluetoothDevice, delayMs: Long = 0, byUser: Boolean = false,
        ready: (() -> Boolean?)? = null,
    ) {
        var gen = generation
        if (byUser || ready != null) renewals.reset()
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
                        if (byUser && _state.value.stuck) {
                            log("已连接但数据不全，换一条控制通道")
                            reopen(adapter, device)
                        }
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

    /** 关掉现在这条通道，等 [delayMs] 再接一条新的。要在 [connectLock] 里调用 */
    private suspend fun reopen(adapter: BluetoothAdapter, device: BluetoothDevice, delayMs: Long = 0) {
        diagnostics.record(Event.CHANNEL_RENEW)
        renewing = true
        try {
            // 直接换成「连接中」，中间不经过「未连接」：弹窗和常驻通知就不会闪一下
            disconnect(AapConnection.Connecting(displayName(device.name) ?: device.address))
            val gen = generation
            delay(delayMs)
            if (gen == generation) doConnect(adapter, device, gen)
        } finally {
            renewing = false
        }
    }

    /** 这条通道已经没用了：换一条；次数用完就让出控制权，告诉用户，不停在「已连接」却什么都没有的状态 */
    private fun renew(s: BluetoothSocket, why: Renew, delayMs: Long = 0) = scope.launch(Dispatchers.IO) {
        connectLock.withLock {
            val (adapter, device) = target ?: return@withLock
            if (socket !== s) return@withLock
            if (!renewals.take(why)) {
                // 换过还是没有电量：通道别的功能还能用，留着，等用户自己刷新
                if (why == Renew.NO_BATTERY) return@withLock
                diagnostics.record(Event.SESSION_YIELDED)
                log(if (why == Renew.TAKEN) "控制会话又被别的程序接管，不再自动抢回" else "换了几条通道耳机都不理会，不再自动重试")
                disconnect(AapConnection.Failed(noSocket = false, detail = null, taken = true))
                return@withLock
            }
            reopen(adapter, device, delayMs)
        }
    }

    private suspend fun doConnect(adapter: BluetoothAdapter, device: BluetoothDevice, gen: Int) {
        target = adapter to device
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
                diagnostics.socketFailure(attempt, e)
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
        val preferences = runCatching { recall(address) }.getOrDefault(emptyMap())
        val saved = preferences.filterKeys { it in Aap.REMEMBERED }
        _state.update {
            if (socket !== s) return
            it.copy(
                connection = AapConnection.Connected(name, address),
                earPreference = earPreferenceOf(preferences),
                controls = saved.mapValues { (_, v) -> v.first } + it.controls,
                controls2 = saved.mapValues { (_, v) -> v.second } + it.controls2,
            )
        }
        val before = received
        readerJob = scope.launch(Dispatchers.IO) { readLoop(s) }
        diagnostics.record(Event.HANDSHAKE)
        handshake(s)
        scope.launch {
            handshaken = s
            if (motionIntervalUs > 0 && usable(s)) startMotion(s)
        }
        // 正常时订阅发出几十毫秒就有电量。先补一次订阅，对正常的耳机也没有副作用
        delay(FIRST_BATTERY_MS)
        if (!usable(s)) return
        if (_state.value.battery == null) {
            diagnostics.record(Event.SUBSCRIBE_RETRY)
            log("电量没收到，重新订阅")
            send(Aap.REQUEST_NOTIFICATIONS, s)
        }
        delay(SECOND_CHECK_MS)
        if (!usable(s)) return
        if (received == before) {
            // 一个包都没有：别的程序正占着会话，握手的应答发给了它（它同时被挤掉），这条通道再怎么握手也没用。
            // 真机上换一条通道就好。耳机只是反应慢的话，这时至少已经有握手应答了
            diagnostics.record(Event.NO_REPLY)
            log("耳机没有应答握手，换一条控制通道")
            renew(s, Renew.SILENT)
            return
        }
        if (_state.value.battery == null) scope.launch(Dispatchers.IO) { chaseBattery(s) }
        if (_state.value.needsModeRetry()) scope.launch(Dispatchers.IO) { chaseMode(s) }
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

    /** 还在用这条通道，而且会话没被别的程序接管 */
    private fun usable(s: BluetoothSocket) = socket === s && takenSocket !== s

    /**
     * 耳机刚出盒时会漏掉订阅：设备信息和模式都到了，电量和入耳状态一直不来。真机上有过，也收到过反馈。
     * 补订阅（调用前已做）→ 重新握手 → 换一条通道。重新握手放在接通约 2 秒后：真机上漏掉订阅时，这时候再握手就有电量了。
     */
    private suspend fun chaseBattery(s: BluetoothSocket) {
        rehandshake(s)
        delay(BATTERY_WAIT_MS)
        if (!usable(s) || _state.value.battery != null) return
        diagnostics.record(if (_state.value.info == null) Event.NO_DEVICE_DATA else Event.NO_BATTERY)
        log("一直没有电量，换一条控制通道")
        renew(s, if (handshakes.isRefused(s)) Renew.SILENT else Renew.NO_BATTERY)
    }

    /**
     * 手机主动连耳机时，设备信息和模式要等 4 到 6 秒才来，电量早就到了；耳机自己连过来时马上就来。这是耳机自己的节奏，催不动。
     * 所以等过了这段时间还没有模式才补一次订阅。只补订阅，不向耳机写入猜测的模式。
     */
    private suspend fun chaseMode(s: BluetoothSocket) {
        delay(MODE_WAIT_MS)
        if (!usable(s) || !_state.value.needsModeRetry()) return
        diagnostics.record(Event.MODE_MISSING)
        log("模式没收到，重新订阅")
        send(Aap.REQUEST_NOTIFICATIONS, s)
    }

    /**
     * 切换模式没得到确认时，看看耳机还回不回话：重发一次订阅，正常时几十毫秒就会重新报一遍电量和入耳状态。
     * 一个包都没有，说明通道看着连着、其实已经没用了，换一条。
     */
    private suspend fun probe(s: BluetoothSocket) {
        if (!usable(s)) return
        val before = received
        diagnostics.record(Event.CHANNEL_PROBE)
        send(Aap.REQUEST_NOTIFICATIONS, s)
        delay(PROBE_WAIT_MS)
        if (!usable(s)) return
        if (received != before) return diagnostics.record(Event.CHANNEL_ALIVE, received - before)
        diagnostics.record(Event.CHANNEL_SILENT)
        log("耳机不回话了，换一条控制通道")
        renew(s, Renew.USER)
    }

    private suspend fun rehandshake(s: BluetoothSocket) {
        diagnostics.record(Event.HANDSHAKE_RETRY)
        log("未收到设备信息或电量，重新握手")
        handshake(s)
    }

    /** 收到握手应答就接着发，不等满时间；一直没有应答时，过 [STEP_MS] 照常往下发 */
    private suspend fun handshake(s: BluetoothSocket) {
        val reply = CompletableDeferred<Unit>()
        handshakeReply = reply
        send(Aap.HANDSHAKE, s)
        withTimeoutOrNull(STEP_MS) { reply.await() }
        send(Aap.FEATURE_FLAGS, s)
        delay(FLAGS_GAP_MS)
        diagnostics.record(Event.SUBSCRIBE)
        send(Aap.REQUEST_NOTIFICATIONS, s)
        delay(STEP_MS)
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
                received++
                // 一个处理不了的包只丢掉它自己，连接照常
                try {
                    handle(packet, s)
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

    private fun handle(packet: ByteArray, s: BluetoothSocket) {
        val msg = Aap.parse(packet)
        diagnostics.packet(msg)
        when (msg) {
            is AapMessage.HandshakeReply -> {
                handshakeReply?.complete(Unit)
                diagnostics.record(Event.HANDSHAKE_REPLY, msg.status)
                handshakes.reply(s, msg.status)
                log("← 握手应答 0x%02X".format(msg.status))
            }
            AapMessage.SessionTaken -> {
                takenSocket = s
                diagnostics.record(Event.SESSION_TAKEN)
                log("← 控制会话被别的程序接管: ${packet.hex(32)}")
                // 等一会儿再接回来：系统刚连上耳机时多半只是读一下电量，别打断它
                renew(s, Renew.TAKEN, delayMs = TAKEN_WAIT_MS)
            }
            is AapMessage.Battery -> {
                if (_state.value.battery != msg) diagnostics.battery(msg)
                log("← 电量 L=${msg.left?.level} R=${msg.right?.level} 盒=${msg.case?.level}")
                _state.update { it.copy(battery = msg) }
            }
            is AapMessage.EarDetection -> {
                if (_state.value.ear != msg) diagnostics.ear(msg)
                log("← 入耳 主=${msg.primary.name} 副=${msg.secondary.name}")
                _state.update { if (socket === s) it.reported(msg) else it }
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
            is AapMessage.SensorList -> {
                sensors = sensors + msg.names
                if (msg.names.any { (id, name) -> id in Sensors.MOTION_OLD..Sensors.MOTION && name == Sensors.MOTION_NAME }) {
                    _state.update { it.copy(motionSensor = true) }
                }
                msg.ears?.let { ears = it.toFloatArray() }
                log("← 传感器 ${msg.names.entries.joinToString(" ") { "${it.key}=${it.value}" }}${msg.ears?.let { " 两耳连线 $it" }.orEmpty()}")
            }
            is AapMessage.Motion -> {
                // 动作数据不写日志，即使布局不认识也只记录长度。
                if (motionPackets++ == 0 && msg.samples.isEmpty()) {
                    diagnostics.record(Event.HEAD_UNKNOWN, packet.size)
                    log("← 头部动作的格式不认识，长度 ${packet.size}")
                }
                val axis = ears
                motionSamples += msg.samples.size
                msg.samples.forEach {
                    if (motionPacer.accept(it.atUs, motionIntervalUs)) _motion.tryEmit(if (axis == null) it else it.along(axis))
                }
            }
            is AapMessage.Other -> {
                if (msg.opcode != Sensors.OPCODE) log("← opcode 0x%02X: %s".format(msg.opcode, packet.hex()))
            }
            null -> {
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
        if (mode == ListeningMode.ADAPTIVE) {
            diagnostics.adaptiveContext(reported[Aap.Ctl.LISTENING_MODE_CONFIGS],
                reported[Aap.Ctl.ALLOW_OFF_OPTION], _state.value.pendingStrength?.value)
        }
        scope.launch(Dispatchers.IO) {
            val timeout = launch {
                delay(CONFIRM_TIMEOUT_MS)
                if (expireMode(request)) probe(s)
            }
            if (send(Aap.control(Aap.Ctl.LISTENING_MODE, mode.code), s, request)) {
                diagnostics.record(Event.MODE_WRITTEN, mode.code)
            } else {
                timeout.cancel()
                expireMode(request)
            }
        }
    }

    /** @return 确实是等到超时的这一次；已经确认或被后面的点击顶替时为 false */
    private fun expireMode(request: ModeRequest): Boolean {
        _state.update {
            if (it.pendingMode !== request) return false
            it.expire(request)
        }
        diagnostics.record(Event.MODE_UNCONFIRMED, request.mode.code)
        return true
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
        if (id == Aap.Ctl.EAR_DETECTION && value in 1..2) {
            val connected = _state.value.connection as? AapConnection.Connected ?: return
            if (socket !== s) return
            remember(connected.address, checkNotNull(request))
            _state.update {
                if (socket !== s) return
                it.withEarPreference(value == 1)
            }
        }
        manuallySet.add(id)
        scope.launch(Dispatchers.IO) {
            // 人耳检测已在点击时更新偏好，不覆盖随后到达的真实回报。
            if (socket !== s) return@launch
            if (id != Aap.Ctl.EAR_DETECTION) _state.update {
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

    /** 请耳机开始或停止上报头部动作。很费电，用完就停。要在主线程调用 */
    fun setMotion(intervalUs: Int) {
        if (motionIntervalUs == intervalUs) return
        val wasSampling = motionIntervalUs == Sensors.POSTURE_US
        motionIntervalUs = intervalUs
        val on = intervalUs > 0
        val s = socket
        if (s == null || handshaken !== s) {
            // 还没接通：接通并握过手以后由 onConnected 打开
            motionJob?.cancel()
            _motionFeed.value = if (on) MotionFeed.STARTING else MotionFeed.OFF
        } else if (!on) {
            stopMotion(s, wasSampling)
        } else if (intervalUs == Sensors.POSTURE_US && motionService != 0) {
            // 本次佩戴已校准，直接复用已验证的传感器。每分钟启停不重复探测，也不写入诊断历史。
            motionJob?.cancel()
            motionJob = scope.launch {
                val service = motionService
                val before = motionSamples
                if (!send(Sensors.setInterval(service, postureIntervalUs), s, trace = false)) return@launch
                _motionFeed.value = MotionFeed.ON
                if (postureIntervalUs == Sensors.POSTURE_US) {
                    delay(3_000)
                    if (motionSamples - before < 4 && usable(s)) {
                        log("头部动作：低频采样不足，改为请求每秒 5 次")
                        postureIntervalUs = 200_000
                        send(Sensors.setInterval(service, postureIntervalUs), s, trace = false)
                    }
                }
            }
        } else if (_motionFeed.value == MotionFeed.ON) {
            // 采样过程中需要练习或识别来电手势时直接恢复高频。
            motionJob?.cancel()
            motionJob = scope.launch { send(Sensors.setInterval(motionService, intervalUs), s) }
        } else startMotion(s)
    }

    private fun startMotion(s: BluetoothSocket) {
        motionJob?.cancel()
        _motionFeed.value = MotionFeed.STARTING
        motionJob = scope.launch {
            val newStyle = AirPodsModels.newMotion(_state.value.info?.modelNumber) || sensors[Sensors.MOTION_NEW] == Sensors.MOTION_NAME
            for (service in Sensors.startOrder(newStyle)) {
                val before = motionPackets
                motionService = service
                diagnostics.record(Event.HEAD_START, service)
                if (!send(Sensors.setInterval(service, motionIntervalUs), s)) break
                var waited = 0L
                while (motionPackets == before && waited < MOTION_WAIT_MS) {
                    delay(MOTION_POLL_MS)
                    waited += MOTION_POLL_MS
                }
                if (motionPackets != before) {
                    diagnostics.record(Event.HEAD_DATA, waited.toInt())
                    log("头部动作：编号 $service 打开成功，等了 $waited 毫秒")
                    _motionFeed.value = MotionFeed.ON
                    return@launch
                }
                log("头部动作：编号 $service 没有反应")
            }
            diagnostics.record(Event.HEAD_NO_DATA)
            _motionFeed.value = MotionFeed.NONE
        }
    }

    private fun stopMotion(s: BluetoothSocket, wasSampling: Boolean) {
        motionJob?.cancel()
        _motionFeed.value = MotionFeed.OFF
        motionJob = scope.launch {
            for (service in Sensors.stopOrder(motionService)) {
                if (!send(Sensors.setInterval(service, 0), s, trace = !wasSampling)) return@launch
                // 停下之前可能还有几个包在路上
                delay(MOTION_SETTLE_MS)
                val before = motionPackets
                delay(MOTION_SILENT_MS)
                if (motionPackets == before) {
                    if (!wasSampling) {
                        diagnostics.record(Event.HEAD_STOPPED, service)
                        log("头部动作：编号 $service 停止成功")
                    }
                    return@launch
                }
                log("头部动作：往编号 $service 写停止后还在报")
            }
            diagnostics.record(Event.HEAD_STILL_ON)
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
        control: AapMessage.Control? = null, trace: Boolean = true,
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
                if (trace) log("→ ${bytes.hex(32)}")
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

    /** @param next 断开后显示成什么状态 */
    fun disconnect(next: AapConnection = AapConnection.Idle) {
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
        takenSocket = null
        handshakes.clear()
        sensors = emptyMap()
        motionService = 0
        postureIntervalUs = Sensors.POSTURE_US
        ears = null
        _state.update { AapState(connection = next) }
    }

    private companion object {
        const val CONFIRM_TIMEOUT_MS = 3000L
        const val CONTROL_RETRY_MS = 2000L
        /** 握手时每一步最多等多久 */
        const val STEP_MS = 200L
        /** 能力声明和订阅之间隔多久：耳机处理能力声明要 15 到 30 毫秒 */
        const val FLAGS_GAP_MS = 50L
        /** 握手发完后多久还没有电量就补一次订阅（通道接通后约 1 秒） */
        const val FIRST_BATTERY_MS = 600L
        /** 再过多久还没有就重新握手或换通道（通道接通后约 2 秒） */
        const val SECOND_CHECK_MS = 1000L
        /** 重新握手后等多久 */
        const val BATTERY_WAIT_MS = 2000L
        /** 从通道接通后约 2 秒算起，再等多久还没有模式就补一次订阅 */
        const val MODE_WAIT_MS = 6000L
        const val PROBE_WAIT_MS = 1500L
        /** 会话被接管后隔多久接回来 */
        const val TAKEN_WAIT_MS = 2000L
        /** 打开头部动作后等多久还没有数据就换一种方式 */
        const val MOTION_WAIT_MS = 1500L
        const val MOTION_POLL_MS = 50L
        const val MOTION_SETTLE_MS = 300L
        /** 响铃时每秒只有约 5 次，要等得比两次之间长 */
        const val MOTION_SILENT_MS = 700L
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
