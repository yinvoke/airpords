package com.yin.podsdroid.feedback

import android.bluetooth.BluetoothSocketException
import android.os.Build
import com.yin.podsdroid.feedback.Diagnostics.Event
import java.io.IOException
import java.net.SocketTimeoutException

internal enum class SocketReason {
    PERMISSION, AUTHENTICATION, AUTHORIZATION, ENCRYPTION, SECURITY,
    NO_PSM, NO_RESOURCES, ACL, PARAMETERS, BLUETOOTH_OFF, SYSTEM, CLOSED,
    TIMEOUT, REFUSED, RESET, UNREACHABLE, IO, OTHER,
}

internal data class SocketFailure(val reason: SocketReason, val code: Int? = null) {
    val event get() = when (reason) {
        SocketReason.PERMISSION -> Event.SOCKET_DENIED
        SocketReason.OTHER -> Event.SOCKET_OTHER_ERROR
        else -> Event.SOCKET_IO_ERROR
    }
}

/** 优先用系统给的错误码。老系统和部分厂商只抛 IOException，不能把所有 I/O 错误都当成拒绝。 */
internal fun classifySocketFailure(error: Throwable): SocketFailure {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    if (causes.any { it is SecurityException }) return SocketFailure(SocketReason.PERMISSION)
    if (Build.VERSION.SDK_INT >= 34) {
        for (cause in causes) if (cause is BluetoothSocketException) {
            val code = cause.errorCode
            return SocketFailure(bluetoothReason(code) ?: ioReason(causes), code)
        }
    }
    return SocketFailure(ioReason(causes))
}

private fun ioReason(causes: List<Throwable>): SocketReason {
    if (causes.any { it is SocketTimeoutException }) return SocketReason.TIMEOUT
    for (cause in causes.asReversed()) {
        val message = cause.message?.lowercase() ?: continue
        when {
            "econnrefused" in message || "connection refused" in message -> return SocketReason.REFUSED
            "econnreset" in message || "connection reset" in message -> return SocketReason.RESET
            "etimedout" in message || "timed out" in message -> return SocketReason.TIMEOUT
            "ehostunreach" in message || "enetunreach" in message -> return SocketReason.UNREACHABLE
            "socket closed" in message || "socket is closed" in message -> return SocketReason.CLOSED
        }
    }
    return if (causes.any { it is IOException }) SocketReason.IO else SocketReason.OTHER
}

@androidx.annotation.RequiresApi(34)
internal fun bluetoothReason(code: Int): SocketReason? = when (code) {
    BluetoothSocketException.L2CAP_INSUFFICIENT_AUTHENTICATION -> SocketReason.AUTHENTICATION
    BluetoothSocketException.L2CAP_INSUFFICIENT_AUTHORIZATION -> SocketReason.AUTHORIZATION
    BluetoothSocketException.L2CAP_CLIENT_SECURITY_FAILURE -> SocketReason.SECURITY
    BluetoothSocketException.L2CAP_INSUFFICIENT_ENCRYPTION,
    BluetoothSocketException.L2CAP_INSUFFICIENT_ENCRYPT_KEY_SIZE -> SocketReason.ENCRYPTION
    BluetoothSocketException.L2CAP_NO_PSM_AVAILABLE -> SocketReason.NO_PSM
    BluetoothSocketException.L2CAP_NO_RESOURCES -> SocketReason.NO_RESOURCES
    BluetoothSocketException.L2CAP_ACL_FAILURE -> SocketReason.ACL
    BluetoothSocketException.L2CAP_INVALID_PARAMETERS,
    BluetoothSocketException.L2CAP_UNACCEPTABLE_PARAMETERS -> SocketReason.PARAMETERS
    BluetoothSocketException.L2CAP_TIMEOUT -> SocketReason.TIMEOUT
    BluetoothSocketException.SOCKET_CLOSED -> SocketReason.CLOSED
    BluetoothSocketException.BLUETOOTH_OFF_FAILURE -> SocketReason.BLUETOOTH_OFF
    BluetoothSocketException.SOCKET_MANAGER_FAILURE, BluetoothSocketException.RPC_FAILURE -> SocketReason.SYSTEM
    else -> null
}
