package com.yin.podsdroid.feedback

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.ListeningMode

/** 独立于原始调试日志。只接收固定事件和数字，避免名称、地址、序列号、异常文本或原始包进入反馈。 */
class Diagnostics {
    enum class Event {
        PAIRED_MATCHES, ACL_CONNECTED, ACL_DISCONNECTED, LINK_UP, LINK_DOWN, LINK_UNKNOWN,
        MANUAL_RETRY, ENCRYPTED, READY_TIMEOUT, SOCKET_ATTEMPT, SOCKET_TIMEOUT, SOCKET_FAILED, NO_SOCKET,
        SOCKET_CONNECTED, SOCKET_CLOSED, HANDSHAKE, HANDSHAKE_RETRY, SUBSCRIBE, SUBSCRIBE_RETRY,
        DEVICE_INFO, BATTERY, MODE_REQUEST, MODE_WRITTEN, MODE_REPORTED, MODE_UNCONFIRMED,
        STRENGTH_REQUEST, STRENGTH_REPORTED, WRITE_FAILED,
    }

    private val start = System.nanoTime()
    private val lines = ArrayDeque<String>()

    @Synchronized fun record(event: Event, value: Int? = null) {
        val ms = (System.nanoTime() - start) / 1_000_000
        if (lines.size == 120) lines.removeFirst()
        lines.addLast("+${ms}ms $event" + (value?.let { " $it" } ?: ""))
    }

    @Synchronized fun snapshot() = lines.joinToString("\n")
    @Synchronized fun clear() = lines.clear()
}

fun deviceSummary(
    version: String, phone: String, android: String, build: String,
    permission: Boolean, bluetooth: Boolean, paired: Boolean, linked: Boolean?, aap: AapState,
): String = buildString {
    val channel = when (val connection = aap.connection) {
        AapConnection.Idle -> "idle"
        is AapConnection.Connecting -> "connecting"
        is AapConnection.Connected -> "connected"
        is AapConnection.Failed -> if (connection.noSocket) "socket unavailable" else "connect failed"
    }
    val model = aap.info?.modelNumber?.takeIf { it.matches(Regex("A[0-9]{4}")) }
    val firmware = aap.info?.firmware?.takeIf { it.matches(Regex("[0-9]{1,2}[A-Z][0-9]{1,4}[a-z]?")) }
    appendLine("AirPords $version")
    appendLine("$phone · Android $android · $build")
    appendLine("AirPods ${model ?: "?"} · firmware ${firmware ?: "?"}")
    appendLine("BT permission=$permission enabled=$bluetooth paired=$paired linked=${linked ?: "?"}")
    appendLine("AAP=$channel battery=${aap.battery != null} ear=${aap.ear?.primary ?: "?"}/${aap.ear?.secondary ?: "?"}")
    val mode = aap.controls[Aap.Ctl.LISTENING_MODE]?.let(ListeningMode::of)
    append("Mode=${mode ?: "?"} strength=${aap.controls[Aap.Ctl.AUTO_ANC_STRENGTH] ?: "?"}")
}

data class DiagnosticSnapshot(val device: String, val logs: String)
