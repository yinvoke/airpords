package com.yin.podsdroid.aap

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.ParcelUuid
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Constructor

/**
 * 公开 SDK 只能创建 RFCOMM 和 LE CoC socket，AirPods 的 AAP 需要经典蓝牙 L2CAP。
 * 这里通过隐藏 API 构造 TYPE_L2CAP 的 BluetoothSocket（不需要 root）。
 * 不同 Android 版本的隐藏构造函数签名不同，所以按候选逐个尝试。
 */
object L2capSockets {
    private const val TYPE_L2CAP = 3
    enum class Route { SECURE, INSECURE, CONSTRUCTOR }
    data class Candidate(val socket: BluetoothSocket, val route: Route)

    init {
        runCatching { HiddenApiBypass.addHiddenApiExemptions("L") }
    }

    /** 按优先级给出候选 socket；调用方逐个 connect，直到成功 */
    fun candidates(
        adapter: BluetoothAdapter,
        device: BluetoothDevice,
        psm: Int,
        log: (String) -> Unit,
    ): Sequence<Candidate> = sequence {
        val uuid = ParcelUuid.fromString(Aap.SERVICE_UUID)

        // 1) 隐藏工厂方法 BluetoothDevice.createL2capSocket(int)
        for (name in listOf("createL2capSocket", "createInsecureL2capSocket")) {
            val socket = runCatching {
                val m = BluetoothDevice::class.java.getDeclaredMethod(name, Int::class.javaPrimitiveType)
                m.isAccessible = true
                m.invoke(device, psm) as BluetoothSocket
            }.onFailure { log("  $name 不可用: ${it.rootMessage()}") }.getOrNull()
            if (socket != null) {
                log("  使用 BluetoothDevice.$name($psm)")
                yield(Candidate(socket, if (name == "createL2capSocket") Route.SECURE else Route.INSECURE))
            }
        }

        // 2) 直接调用 BluetoothSocket 的隐藏构造函数
        val ctors = BluetoothSocket::class.java.declaredConstructors
            .filter { c -> c.parameterTypes.any { it == BluetoothDevice::class.java } }
            .sortedBy { it.parameterCount }
        for (ctor in ctors) {
            for (intFill in intFillings(ctor, psm)) {
                val args = buildArgs(ctor, adapter, device, uuid, intFill) ?: continue
                val socket = runCatching {
                    ctor.isAccessible = true
                    ctor.newInstance(*args) as BluetoothSocket
                }.onFailure { log("  构造函数 ${ctor.sig()} 失败: ${it.rootMessage()}") }.getOrNull()
                if (socket != null) {
                    log("  使用构造函数 ${ctor.sig()} ints=$intFill")
                    yield(Candidate(socket, Route.CONSTRUCTOR))
                }
            }
        }
    }

    /**
     * int 参数的含义因版本而异：
     *  - (type, fd, auth, encrypt, device, port, uuid)       → 3 个 int: type, fd=-1, port
     *  - (device, type, auth, encrypt, port, uuid, ...)      → 2 个 int: type, port
     *  - 新版本末尾可能还有 dataPath / maxPacketSize 等 int → 填 0
     */
    private fun intFillings(ctor: Constructor<*>, psm: Int): List<List<Int>> {
        val n = ctor.parameterTypes.count { it == Int::class.javaPrimitiveType }
        return when {
            n < 2 -> emptyList()
            n == 2 -> listOf(listOf(TYPE_L2CAP, psm))
            else -> listOf(
                listOf(TYPE_L2CAP, -1, psm) + List(n - 3) { 0 },
                listOf(TYPE_L2CAP, psm) + List(n - 2) { 0 },
            )
        }
    }

    private fun buildArgs(
        ctor: Constructor<*>,
        adapter: BluetoothAdapter,
        device: BluetoothDevice,
        uuid: ParcelUuid,
        ints: List<Int>,
    ): Array<Any?>? {
        var intIdx = 0
        var boolIdx = 0
        val bools = listOf(true, true, false, false) // auth, encrypt, mitm, min16DigitPin
        return Array(ctor.parameterCount) { i ->
            when (ctor.parameterTypes[i]) {
                BluetoothAdapter::class.java -> adapter
                BluetoothDevice::class.java -> device
                ParcelUuid::class.java -> uuid
                Int::class.javaPrimitiveType -> ints.getOrElse(intIdx++) { 0 }
                Boolean::class.javaPrimitiveType -> bools.getOrElse(boolIdx++) { false }
                Long::class.javaPrimitiveType -> 0L
                String::class.java -> null
                else -> return null
            }
        }
    }

    private fun Constructor<*>.sig() = parameterTypes.joinToString(",", "(", ")") { it.simpleName }
}

fun Throwable.rootMessage(): String {
    var t: Throwable = this
    while (t.cause != null && t.cause !== t) t = t.cause!!
    return "${t.javaClass.simpleName}: ${t.message}"
}
