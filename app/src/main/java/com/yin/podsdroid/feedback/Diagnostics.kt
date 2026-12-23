package com.yin.podsdroid.feedback

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.PodBattery
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.ListeningMode

enum class ConnectAction { CONNECT_TAP, MANUAL_RETRY, PULL_REFRESH }

/** 独立于原始调试日志。只接收固定事件和数字，避免名称、地址、序列号、异常文本或原始包进入反馈。 */
class Diagnostics(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private companion object {
        const val MAX_EVENTS = 120
        const val FAILURE_HISTORY = 18
        const val FOLLOW_UP = 5
    }
    enum class Event {
        UI_FOREGROUND, UI_BACKGROUND, BT_PERMISSION_REQUEST, BT_PERMISSION_RESULT, NOTIFICATION_PERMISSION_RESULT,
        SCAN_PERMISSION_MISSING, BLE_SCAN_STARTED, BLE_SCAN_STOPPED, BLE_SCAN_LOW_POWER, BLE_SCAN_GAVE_UP,
        BLE_BATCH_SCAN, BLE_SCAN_FAILED, BLE_UNAVAILABLE, BLE_AVAILABLE, BLE_LOST, TARGET_CHANGED,
        CONNECT_FAILED, CONNECT_CANCELLED, NO_DEVICE_DATA, READ_EOF, STRENGTH_INTERRUPTED,
        SERVICE_STARTED, SERVICE_BLOCKED, SERVICE_STOPPED, SERVICE_START_FAILED,
        POPUP_FOREGROUND, POPUP_DISABLED, POPUP_DENIED, POPUP_INACTIVE, POPUP_FAILED, POPUP_SHOWN,
        NOTIFICATION_BLOCKED, CONNECT_NOTIFIED, LOW_BATTERY_NOTIFIED, LOW_BATTERY_BLOCKED,
        SET_POPUP, SET_LOW_BATTERY, SET_NOTIFICATION, SET_SMART_SCAN,
        FIND_REQUEST, FIND_STARTED, FIND_STOPPED, FIND_NO_OUTPUT, FIND_FAILED,
        FIND_VOLUME, FIND_VOLUME_KEPT, FIND_VOLUME_RESTORED, FIND_VOLUME_PENDING,
        CASE_RING_REQUEST, CASE_RING_SEEN, CASE_RING_CANDIDATE, CASE_RING_LINK_FAILED, CASE_RING_NOT_CASE, CASE_RING_OTHER,
        CASE_RING_PREPARE, CASE_RING_READY, CASE_RING_LINKED, CASE_RING_DROPPED,
        CASE_RING_MATCHED, CASE_RING_STARTED, CASE_RING_REFUSED, CASE_RING_STOPPED, CASE_RING_ENDED,
        SET_PLACE, PLACE_REQUEST, PLACE_SAVED, PLACE_NONE, PLACE_DENIED,
        RENAME_REQUEST, RENAME_WRITTEN, RENAME_FAILED, ALIAS_FAILED, FORGET_REQUEST, FORGOTTEN, FORGET_FAILED,
        UPDATE_CHECK, UPDATE_AVAILABLE, UP_TO_DATE, NO_RELEASE, UPDATE_NETWORK, UPDATE_HTTP, UPDATE_RATE_LIMITED,
        STARTUP, FOREGROUND_CHECK, AUTO_RETRY, BT_OFF, BT_ON, CONNECT_PERMISSION_MISSING,
        A2DP_STATE, MATCH_UUID, MATCH_NAME, TARGET_NOT_PAIRED, CONNECT_SKIPPED,
        PAIRED_MATCHES, ACL_CONNECTED, ACL_DISCONNECTED, LINK_UP, LINK_DOWN, LINK_UNKNOWN,
        ENCRYPTION_UNKNOWN, SOCKET_SECURE, SOCKET_INSECURE, SOCKET_CONSTRUCTOR,
        SOCKET_DENIED, SOCKET_IO_ERROR, SOCKET_OTHER_ERROR, READ_FAILED, FIRST_PACKET,
        ALREADY_CONNECTED, ENCRYPTED, READY_TIMEOUT, SOCKET_TIMEOUT, SOCKET_FAILED, NO_SOCKET,
        SOCKET_CONNECTED, SOCKET_CLOSED, HANDSHAKE, HANDSHAKE_RETRY, SUBSCRIBE, SUBSCRIBE_RETRY,
        DEVICE_INFO, MODE_REQUEST, MODE_WRITTEN, MODE_REPORTED, MODE_UNCONFIRMED,
        MODE_FIRST_MS, MODE_WAIT_MS, MODE_INVALID, MODE_CONFIRMED, MODE_MISMATCH, MODE_INTERRUPTED,
        MODE_TAP_BUSY, MODE_TAP_SELECTED, MODE_UNAVAILABLE, MODE_SHOWN,
        STRENGTH_WRITTEN, STRENGTH_CONFIRMED, STRENGTH_UNCONFIRMED, STRENGTH_WRITE_FAILED,
        STRENGTH_REQUEST, STRENGTH_REPORTED, WRITE_FAILED, LIMITED_MODE,
        COMPANION_APPEARED, COMPANION_REBOUND, SET_AUTO_WAKE,
        AUDIO_REQUEST, AUDIO_LINK_UP, AUDIO_CHECK, AUDIO_TIMEOUT,
        PACKET_ERROR, PRIMARY_BUD, CONTROL_RETRY, MIC_REAPPLIED, EARLY_DROP, RETRY_STOPPED, LOCATION_OFF,
        EAR_PAUSE, EAR_RESUME, TALK_START, TALK_END, TALK_DUCK, TALK_RESTORE, TALK_TIMEOUT, SLEEP_REPORT, SLEEP_PAUSE,
    }

    private val start = nowMs()
    private var awaitingModeSince: Long? = null
    private var unparsed = 0
    private var unsupported = 0

    @Synchronized fun unhandledPacket(knownHeader: Boolean) {
        if (knownHeader) unsupported++ else unparsed++
    }

    private fun packetCounts(): String = "PACKET_COUNTS unparsed=$unparsed unsupported=$unsupported"
    private data class Entry(val seq: Long, val text: String)
    private val lines = ArrayDeque<Entry>()
    private var sequence = 0L
    private var failure = emptyList<Entry>()
    private var captureUntil = 0L
    private var previousHeadset: HeadsetSummary? = null

    // 只保留最近一次关键故障的上下文。序号区分同一毫秒中相同的事件。
    private fun markFailure() {
        failure = lines.takeLast(FAILURE_HISTORY)
        captureUntil = sequence + FOLLOW_UP
    }

    @Synchronized fun deviceInfo(info: AapMessage.DeviceInfo) {
        previousHeadset = HeadsetSummary.from(info)
        record(Event.DEVICE_INFO)
    }

    @Synchronized fun lastHeadset() = previousHeadset
    @Synchronized fun forgetHeadset() { previousHeadset = null }

    @Synchronized fun battery(msg: AapMessage.Battery) =
        append(nowMs() - start, "BATTERY ${msg.summary()}")

    @Synchronized fun ear(msg: AapMessage.EarDetection) =
        append(nowMs() - start, "EAR ${msg.primary}/${msg.secondary}")

    // 只记录用户改动过的设置，忽略握手时整批上报的初始值。
    private class PendingControl(val request: AapMessage.Control, var writing: Boolean = false)
    private val pending = mutableMapOf<Int, PendingControl>()

    @Synchronized fun controlRequested(request: AapMessage.Control) {
        val old = pending.put(request.id, PendingControl(request))
        if (old != null) control("REPLACED", old.request)
        control("REQUEST", request)
    }

    @Synchronized fun controlWriting(request: AapMessage.Control) {
        val current = pending[request.id] ?: return
        if (current.request === request) current.writing = true
    }

    private fun control(stage: String, msg: AapMessage.Control) {
        append(nowMs() - start, "CONTROL_$stage ${msg.settingName()}=${msg.settingValue()}")
    }

    @Synchronized fun controlWritten(request: AapMessage.Control, written: Boolean) {
        control(if (written) "WRITTEN" else "FAILED", request)
        if (!written && pending[request.id]?.request === request) {
            pending.remove(request.id)
            markFailure()
        }
    }

    @Synchronized fun controlReported(msg: AapMessage.Control) {
        val current = pending[msg.id] ?: return
        if (!current.writing) return
        if (current.request.settingValue() == msg.settingValue()) {
            control("CONFIRMED", msg)
            pending.remove(msg.id)
        } else control("MISMATCH", msg)
    }

    @Synchronized fun controlTimeout(request: AapMessage.Control) {
        if (pending[request.id]?.request !== request) return
        pending.remove(request.id)
        control("UNCONFIRMED", request)
        markFailure()
    }

    enum class EqStage { REQUEST, WRITTEN, FAILED, REPORTED }

    @Synchronized fun eq(stage: EqStage, low: Int, mid: Int, high: Int) {
        append(nowMs() - start, "EQ_$stage $low/$mid/$high")
        if (stage == EqStage.FAILED) markFailure()
    }

    private fun append(ms: Long, line: String) {
        if (lines.size == MAX_EVENTS) lines.removeFirst()
        val entry = Entry(++sequence, "+${ms}ms $line")
        lines.addLast(entry)
        if (sequence <= captureUntil) failure = failure + entry
    }

    @Synchronized fun record(action: ConnectAction) = append(nowMs() - start, action.name)

    @Synchronized fun modeTap(shown: ListeningMode?, target: ListeningMode, pending: ListeningMode?) {
        val replacing = pending?.let { " pending=${it.code}" }.orEmpty()
        append(nowMs() - start, "MODE_TAP ${shown?.code ?: "?"}->${target.code}$replacing")
    }

    /** 耳机声明的能力，原样记下来，用来以后按能力而不是按型号决定显示哪些设置 */
    @Synchronized fun capabilities(summary: String) = append(nowMs() - start, "CAPABILITIES $summary")

    @Synchronized fun record(event: Event, value: Int? = null) {
        if (event == Event.SOCKET_CLOSED || event == Event.SOCKET_CONNECTED) {
            awaitingModeSince = if (event == Event.SOCKET_CONNECTED) nowMs() - start else null
            pending.values.forEach { control("INTERRUPTED", it.request) }
            pending.clear()
            if (event == Event.SOCKET_CLOSED && (unparsed > 0 || unsupported > 0)) {
                append(nowMs() - start, packetCounts())
            }
            unparsed = 0
            unsupported = 0
        }
        if (event == Event.TARGET_CHANGED || event == Event.FORGOTTEN) forgetHeadset()
        append(nowMs() - start, event.name + (value?.let { " $it" } ?: ""))
        when (event) {
            Event.NO_SOCKET, Event.CONNECT_FAILED, Event.NO_DEVICE_DATA, Event.MODE_UNCONFIRMED,
            Event.MODE_MISMATCH, Event.MODE_UNAVAILABLE, Event.POPUP_FAILED, Event.NOTIFICATION_BLOCKED,
            Event.STRENGTH_UNCONFIRMED, Event.STRENGTH_WRITE_FAILED, Event.WRITE_FAILED,
            Event.MODE_INTERRUPTED, Event.STRENGTH_INTERRUPTED, Event.BLE_SCAN_FAILED,
            Event.SERVICE_BLOCKED, Event.SERVICE_START_FAILED, Event.FIND_FAILED, Event.RENAME_FAILED,
            Event.FORGET_FAILED, Event.LOW_BATTERY_BLOCKED, Event.ALIAS_FAILED, Event.FIND_NO_OUTPUT,
            Event.PACKET_ERROR, Event.RETRY_STOPPED, Event.CASE_RING_ENDED -> markFailure()
            else -> Unit
        }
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
        val wait = if (waitingForMode && since != null) {
            val elapsed = nowMs() - start
            "+${elapsed}ms ${Event.MODE_WAIT_MS} ${elapsed - since}"
        } else null
        val counts = if (unparsed > 0 || unsupported > 0) "+${nowMs() - start}ms ${packetCounts()}" else null
        val extra = listOfNotNull(wait, counts)
        val limit = MAX_EVENTS - extra.size
        val result = mutableListOf<String>()
        if (failure.isNotEmpty() && sequence - failure.first().seq >= limit) {
            failure.mapTo(result) { it.text }
            val recent = lines.takeLast(limit - failure.size - 1)
            val gap = recent.first().seq - failure.last().seq - 1
            result += recent.first().text.substringBefore(' ') + " EVENTS_OMITTED $gap"
            recent.mapTo(result) { it.text }
        } else lines.takeLast(limit).mapTo(result) { it.text }
        result += extra
        return result.joinToString("\n")
    }
    @Synchronized fun clear() {
        lines.clear()
        failure = emptyList()
        captureUntil = 0L
        unparsed = 0
        unsupported = 0
        previousHeadset = null
        pending.clear()
        awaitingModeSince = null
    }
}

private fun AapMessage.Control.settingName() = when (id) {
    Aap.Ctl.EAR_DETECTION -> "EAR_DETECTION"
    Aap.Ctl.LISTENING_MODE_CONFIGS -> "MODE_CYCLE"
    Aap.Ctl.CONVERSATION_DETECT -> "CONVERSATION_DETECT"
    Aap.Ctl.ALLOW_OFF_OPTION -> "ALLOW_OFF"
    Aap.Ctl.MIC_MODE -> "MIC_MODE"
    Aap.Ctl.DOUBLE_CLICK_INTERVAL -> "DOUBLE_CLICK_INTERVAL"
    Aap.Ctl.CLICK_HOLD_INTERVAL -> "CLICK_HOLD_INTERVAL"
    Aap.Ctl.CHIME_VOLUME -> "CHIME_VOLUME"
    Aap.Ctl.CALL_MANAGEMENT -> "CALL_MANAGEMENT"
    Aap.Ctl.IN_CASE_TONE -> "IN_CASE_TONE"
    Aap.Ctl.ONE_BUD_ANC -> "ONE_BUD_ANC"
    Aap.Ctl.ADAPTIVE_VOLUME -> "ADAPTIVE_VOLUME"
    Aap.Ctl.SLEEP_DETECTION -> "SLEEP_DETECTION"
    else -> id.toString()
}

private fun AapMessage.Control.settingValue() = if (id == Aap.Ctl.CALL_MANAGEMENT) value2 else value

private fun PodBattery?.summary() = if (this == null) "?" else level.toString() + if (charging) "+" else ""
private fun AapMessage.Battery.summary() = "L=${left.summary()} R=${right.summary()} C=${case.summary()}"

class HeadsetSummary private constructor(val model: String?, val firmware: String?) {
    companion object {
        private val modelPattern = Regex("A[0-9]{4}")
        private val firmwarePattern = Regex("[0-9]{1,2}[A-Z][0-9]{1,4}[a-z]?")
        fun from(info: AapMessage.DeviceInfo): HeadsetSummary? {
            val model = info.modelNumber?.takeIf(modelPattern::matches)
            val firmware = info.firmware?.takeIf(firmwarePattern::matches)
            return if (model == null && firmware == null) null else HeadsetSummary(model, firmware)
        }
    }
}

fun deviceSummary(
    version: String, phone: String, android: String, build: String,
    permission: Boolean, bluetooth: Boolean, paired: Boolean, linked: Boolean?, aap: AapState,
    a2dpState: Int? = null, lastHeadset: HeadsetSummary? = null,
): String = buildString {
    val channel = when (val connection = aap.connection) {
        AapConnection.Idle -> "idle"
        is AapConnection.Connecting -> "connecting"
        is AapConnection.Connected -> "connected"
        is AapConnection.Failed -> when {
            connection.dropped -> "dropped after connect"
            connection.noSocket -> "socket unavailable"
            else -> "connect failed"
        }
    }
    val previous = aap.info == null && aap.connection !is AapConnection.Connected && lastHeadset != null
    val headset = if (previous) lastHeadset else aap.info?.let(HeadsetSummary::from)
    appendLine("AirPords $version")
    appendLine("$phone · Android $android · $build")
    if (previous) append("Last seen · ")
    appendLine("AirPods ${headset?.model ?: "?"} · firmware ${headset?.firmware ?: "?"}")
    appendLine("BT permission=$permission enabled=$bluetooth paired=$paired linked=${linked ?: "?"}")
    if (a2dpState != null) appendLine("A2DP (any device)=$a2dpState")
    appendLine("AAP=$channel battery=${aap.battery != null} ear=${aap.ear?.primary ?: "?"}/${aap.ear?.secondary ?: "?"}")
    aap.battery?.let { appendLine("AAP ${it.summary()}") }
    append("Mode=${aap.reportedMode ?: "?"} strength=${aap.reportedStrength ?: "?"}")
    aap.pendingMode?.let { append(" pendingMode=${it.mode}") }
    if (aap.modeQueued) append(" queued=true")
    if (aap.modeUnconfirmed) append(" modeUnconfirmed=true")
    aap.pendingStrength?.let { append(" pendingStrength=${it.value}") }
}

data class DiagnosticSnapshot(val device: String, val logs: String)
