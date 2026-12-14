package com.yin.podsdroid.feedback

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.ListeningMode

/** 独立于原始调试日志。只接收固定事件和数字，避免名称、地址、序列号、异常文本或原始包进入反馈。 */
class Diagnostics(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private companion object { const val MAX_EVENTS = 120 }
    enum class Event {
        STARTUP, FOREGROUND_CHECK, AUTO_RETRY, BT_OFF, BT_ON, CONNECT_PERMISSION_MISSING,
        A2DP_STATE, MATCH_UUID, MATCH_NAME, TARGET_NOT_PAIRED, CONNECT_SKIPPED,
        PAIRED_MATCHES, ACL_CONNECTED, ACL_DISCONNECTED, LINK_UP, LINK_DOWN, LINK_UNKNOWN,
        ENCRYPTION_UNKNOWN, SOCKET_SECURE, SOCKET_INSECURE, SOCKET_CONSTRUCTOR,
        SOCKET_DENIED, SOCKET_IO_ERROR, SOCKET_OTHER_ERROR, READ_FAILED, FIRST_PACKET,
        MANUAL_RETRY, ENCRYPTED, READY_TIMEOUT, SOCKET_TIMEOUT, SOCKET_FAILED, NO_SOCKET,
        SOCKET_CONNECTED, SOCKET_CLOSED, HANDSHAKE, HANDSHAKE_RETRY, SUBSCRIBE, SUBSCRIBE_RETRY,
        DEVICE_INFO, BATTERY, MODE_REQUEST, MODE_WRITTEN, MODE_REPORTED, MODE_UNCONFIRMED,
        MODE_FIRST_MS, MODE_WAIT_MS, MODE_INVALID, MODE_CONFIRMED, MODE_MISMATCH, MODE_INTERRUPTED,
        MODE_TAP_BUSY, MODE_TAP_SELECTED, MODE_UNAVAILABLE,
        STRENGTH_WRITTEN, STRENGTH_CONFIRMED, STRENGTH_UNCONFIRMED, STRENGTH_WRITE_FAILED,
        STRENGTH_REQUEST, STRENGTH_REPORTED, WRITE_FAILED,
    }

    private val start = nowMs()
    private var awaitingModeSince: Long? = null
    private val lines = ArrayDeque<String>()

    @Synchronized fun record(event: Event, value: Int? = null) {
        val ms = nowMs() - start
        if (event == Event.SOCKET_CONNECTED) awaitingModeSince = ms
        if (event == Event.SOCKET_CLOSED) awaitingModeSince = null
        if (lines.size == MAX_EVENTS) lines.removeFirst()
        lines.addLast("+${ms}ms $event" + (value?.let { " $it" } ?: ""))
    }

    @Synchronized fun modeReported(code: Int, requested: ListeningMode?) {
        val mode = ListeningMode.of(code) ?: return record(Event.MODE_INVALID, code)
        awaitingModeSince?.let {
            record(Event.MODE_FIRST_MS, (nowMs() - start - it).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            awaitingModeSince = null
        }
        record(Event.MODE_REPORTED, code)
        if (requested != null) record(if (mode == requested) Event.MODE_CONFIRMED else Event.MODE_MISMATCH, code)
    }

    @Synchronized fun snapshot(waitingForMode: Boolean = false): String {
        val since = awaitingModeSince
        if (waitingForMode && since != null) {
            val elapsed = nowMs() - start
            val wait = "+${elapsed}ms ${Event.MODE_WAIT_MS} ${elapsed - since}"
            return (lines.takeLast(MAX_EVENTS - 1) + wait).joinToString("\n")
        }
        return lines.joinToString("\n")
    }
    @Synchronized fun clear() {
        lines.clear()
        awaitingModeSince = null
    }
}

fun deviceSummary(
    version: String, phone: String, android: String, build: String,
    permission: Boolean, bluetooth: Boolean, paired: Boolean, linked: Boolean?, aap: AapState,
    a2dpState: Int? = null,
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
    if (a2dpState != null) appendLine("A2DP (any device)=$a2dpState")
    appendLine("AAP=$channel battery=${aap.battery != null} ear=${aap.ear?.primary ?: "?"}/${aap.ear?.secondary ?: "?"}")
    val mode = aap.controls[Aap.Ctl.LISTENING_MODE]?.let(ListeningMode::of)
    append("Mode=${mode ?: "?"} strength=${aap.reportedStrength ?: "?"}")
    aap.pendingMode?.let { append(" pendingMode=${it.mode}") }
    if (aap.modeUnconfirmed) append(" modeUnconfirmed=true")
    aap.pendingStrength?.let { append(" pendingStrength=${it.value}") }
}

data class DiagnosticSnapshot(val device: String, val logs: String)
