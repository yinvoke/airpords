package com.yin.podsdroid.aap

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

sealed interface AapConnection {
    data object Idle : AapConnection
    data class Connecting(val deviceName: String) : AapConnection
    data class Connected(val deviceName: String, val address: String) : AapConnection
    /**
     * @param noSocket true：连 L2CAP socket 都建不出来；false：建出来了但耳机没接受
     * @param detail 系统给的原始错误，没有时为 null。给人看的文字由界面按当前语言拼
     */
    data class Failed(val noSocket: Boolean, val detail: String?) : AapConnection
}

data class AapState(
    val connection: AapConnection = AapConnection.Idle,
    val battery: AapMessage.Battery? = null,
    val ear: AapMessage.EarDetection? = null,
    /** 控制命令当前值：identifier -> value */
    val controls: Map<Int, Int> = emptyMap(),
    /** 控制命令的第二个字节（少数设置用到，例如通话控制） */
    val controls2: Map<Int, Int> = emptyMap(),
    val info: AapMessage.DeviceInfo? = null,
    /** 耳机上报过才有：支持自定义均衡器 */
    val eq: AapMessage.Eq? = null,
)

@SuppressLint("MissingPermission")
class AapClient(
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
) {
    private val _state = MutableStateFlow(AapState())
    val state: StateFlow<AapState> = _state.asStateFlow()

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
    fun connect(adapter: BluetoothAdapter, device: BluetoothDevice, delayMs: Long = 0, ready: (() -> Boolean)? = null) {
        var gen = generation
        scope.launch(Dispatchers.IO) {
            if (ready == null) {
                if (delayMs > 0) delay(delayMs)
            } else {
                var waited = 0L
                while (waited < delayMs && !ready()) {
                    delay(READY_POLL_MS)
                    waited += READY_POLL_MS
                }
                if (waited < delayMs) {
                    // 刚就绪时耳机还在忙着建别的通道，稍等一下再连
                    delay(READY_SETTLE_MS)
                    log("链路已就绪（等了 ${waited + READY_SETTLE_MS} 毫秒），开始连接控制通道")
                } else {
                    log("等了 $delayMs 毫秒链路仍未就绪，照常连接控制通道")
                }
            }
            // 正在连接时再来的请求排队等待，而不是直接丢掉（例如耳机刚连上时触发的重连）
            connectLock.withLock {
                if (gen != generation) return@withLock // 等待期间已经被 disconnect() 取消
                val cur = _state.value.connection
                if (cur is AapConnection.Connected) {
                    if (cur.address == device.address) return@withLock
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
        _state.update { it.copy(connection = AapConnection.Connecting(name)) }
        log("连接 $name (${device.address}) 的 AAP 通道 PSM 0x1001 …")
        runCatching { adapter.cancelDiscovery() }

        var lastError: Throwable? = null
        var attempts = 0
        for (candidate in L2capSockets.candidates(adapter, device, Aap.PSM, log)) {
            if (attempts++ >= 4 || gen != generation) {
                runCatching { candidate.close() }
                break
            }
            pending = candidate
            // connect() 是阻塞调用，6 秒内没连上就强制关闭
            val timeout = watchdog.schedule({ runCatching { candidate.close() } }, 6, TimeUnit.SECONDS)
            try {
                candidate.connect()
                timeout.cancel(false)
                pending = null
                if (gen != generation) {
                    runCatching { candidate.close() }
                    return
                }
                socket = candidate
                log("✅ L2CAP 已连接")
                onConnected(candidate, name, device.address)
                return
            } catch (e: Throwable) {
                timeout.cancel(false)
                pending = null
                lastError = e
                log("  connect 失败: ${e.rootMessage()}")
                runCatching { candidate.close() }
            }
        }
        if (gen != generation) return
        val reason = when {
            attempts == 0 -> "无法创建 L2CAP socket：${lastError?.rootMessage() ?: "系统不支持隐藏 API"}"
            else -> "连接被拒绝：${lastError?.rootMessage() ?: "未知错误"}"
        }
        log("❌ $reason")
        _state.update { it.copy(connection = AapConnection.Failed(noSocket = attempts == 0, detail = lastError?.rootMessage())) }
    }

    private suspend fun onConnected(s: BluetoothSocket, name: String, address: String) {
        _state.update { it.copy(connection = AapConnection.Connected(name, address)) }
        readerJob = scope.launch(Dispatchers.IO) { readLoop(s) }
        handshake()
        // 有些固件第一次握手不回包，1.5 秒内没收到设备信息就再握一次
        delay(1500)
        if (_state.value.info == null && _state.value.battery == null && isConnected) {
            log("未收到回包，重新握手")
            handshake()
        }
    }

    private suspend fun handshake() {
        send(Aap.HANDSHAKE)
        delay(200)
        send(Aap.FEATURE_FLAGS)
        delay(200)
        send(Aap.REQUEST_NOTIFICATIONS)
    }

    private fun readLoop(s: BluetoothSocket) {
        val buf = ByteArray(2048)
        try {
            val input = s.inputStream
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                if (socket !== s) break // 这条连接已经被换掉了
                handle(buf.copyOf(n))
            }
        } catch (e: IOException) {
            log("连接断开: ${e.message}")
        } finally {
            if (socket === s) {
                socket = null
                runCatching { s.close() }
                // 连接没了，上一次的电量、设置也一起清掉，免得下次连接时显示旧数据
                _state.update { AapState() }
            }
        }
    }

    private fun handle(packet: ByteArray) {
        val msg = Aap.parse(packet)
        when (msg) {
            is AapMessage.Battery -> {
                log("← 电量 L=${msg.left?.level} R=${msg.right?.level} 盒=${msg.case?.level}")
                _state.update { it.copy(battery = msg) }
            }
            is AapMessage.EarDetection -> {
                log("← 入耳 主=${msg.primary.name} 副=${msg.secondary.name}")
                _state.update { it.copy(ear = msg) }
            }
            is AapMessage.Control -> {
                log("← 控制 0x%02X = %d, %d".format(msg.id, msg.value, msg.value2))
                _state.update {
                    it.copy(controls = it.controls + (msg.id to msg.value), controls2 = it.controls2 + (msg.id to msg.value2))
                }
            }
            is AapMessage.DeviceInfo -> {
                log("← 设备信息 ${msg.tokens.withIndex().joinToString(" | ") { "${it.index}=${it.value}" }}")
                _state.update { it.copy(info = msg) }
            }
            is AapMessage.Eq -> {
                log("← 均衡器 低=${msg.low} 中=${msg.mid} 高=${msg.high}（头 ${msg.h0} ${msg.h1}）")
                _state.update { it.copy(eq = msg) }
            }
            is AapMessage.Other -> log("← opcode 0x%02X: %s".format(msg.opcode, packet.hex()))
            null -> log("← ${packet.hex(48)}")
        }
    }

    fun setListeningMode(mode: ListeningMode) = setControl(Aap.Ctl.LISTENING_MODE, mode.code)

    fun setControl(id: Int, value: Int, value2: Int = 0) {
        scope.launch(Dispatchers.IO) {
            // 乐观更新，耳机确认后会回同样的包覆盖
            _state.update {
                it.copy(controls = it.controls + (id to value), controls2 = it.controls2 + (id to value2))
            }
            send(Aap.control(id, value, value2))
        }
    }

    fun setEq(low: Int, mid: Int, high: Int) {
        scope.launch(Dispatchers.IO) {
            val cur = _state.value.eq ?: return@launch
            val next = cur.with(low, mid, high)
            _state.update { it.copy(eq = next) }
            send(Aap.eq(next))
        }
    }

    fun rename(name: String) {
        scope.launch(Dispatchers.IO) {
            send(Aap.rename(name))
            _state.update { s -> s.copy(info = s.info?.copy(name = name)) }
        }
    }

    private suspend fun send(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val s = socket ?: return@withContext
        writeLock.withLock {
            try {
                s.outputStream.write(bytes)
                s.outputStream.flush()
                log("→ ${bytes.hex(32)}")
            } catch (e: IOException) {
                log("发送失败: ${e.message}")
            }
        }
    }

    fun disconnect() {
        generation++
        val s = socket
        socket = null
        runCatching { pending?.close() }
        pending = null
        readerJob?.cancel()
        runCatching { s?.close() }
        _state.update { AapState() }
    }

    private companion object {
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
