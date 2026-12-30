package com.yin.podsdroid.feedback

import com.yin.podsdroid.HomeItem
import com.yin.podsdroid.Settings
import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.PodBattery
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.ListeningMode

enum class ConnectAction { CONNECT_TAP, MANUAL_RETRY, PULL_REFRESH }

/**
 * 独立于原始调试日志。只接收固定事件和数字，避免名称、地址、序列号、异常文本或原始包进入反馈。
 * @param sink 每条记录同时交给它，用来存到本机（见 [DiagnosticsHistory]）
 */
class Diagnostics(private val sink: ((String) -> Unit)? = null, private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private companion object {
        const val MAX_EVENTS = 120
        // 留下选设备的依据和接下来最多四次 socket 尝试。
        const val FAILURE_HISTORY = 26
        const val FOLLOW_UP = 5
        /** 每次连接的开头单独留一份：接通前几条、接通后到用户开始操作为止 */
        const val HEAD_BEFORE = 10
        const val HEAD_AFTER = 24
        const val HEAD_MS = 10_000L
        const val MAX_OPCODES = 24
        /** 这些另外累计次数：偶发的故障往往自己恢复了，等用户来反馈时早被挤出记录 */
        val COUNTED = setOf(
            Event.SOCKET_CONNECTED, Event.CONNECT_FAILED, Event.READY_TIMEOUT, Event.NO_REPLY, Event.SUBSCRIBE_RETRY,
            Event.HANDSHAKE_RETRY, Event.CHANNEL_RENEW, Event.NO_BATTERY, Event.NO_DEVICE_DATA, Event.MODE_CONFIRMED,
            Event.MODE_UNCONFIRMED, Event.SESSION_TAKEN, Event.SESSION_YIELDED, Event.CHANNEL_SILENT, Event.EARLY_DROP,
            Event.AUDIO_TIMEOUT,
        )
    }
    enum class Event {
        UI_FOREGROUND, UI_BACKGROUND, BT_PERMISSION_REQUEST, BT_PERMISSION_RESULT, NOTIFICATION_PERMISSION_RESULT,
        SCAN_PERMISSION_MISSING, BLE_SCAN_STARTED, BLE_SCAN_STOPPED, BLE_SCAN_LOW_POWER, BLE_SCAN_GAVE_UP,
        BLE_BATCH_SCAN, BLE_SCAN_FAILED, BLE_UNAVAILABLE, BLE_AVAILABLE, BLE_LOST, TARGET_CHANGED,
        CONNECT_FAILED, CONNECT_CANCELLED, NO_DEVICE_DATA, NO_BATTERY, READ_EOF, STRENGTH_INTERRUPTED,
        SERVICE_STARTED, SERVICE_BLOCKED, SERVICE_STOPPED, SERVICE_START_FAILED,
        POPUP_FOREGROUND, POPUP_DISABLED, POPUP_DENIED, POPUP_INACTIVE, POPUP_FAILED, POPUP_SHOWN,
        NOTIFICATION_BLOCKED, CONNECT_NOTIFIED, LOW_BATTERY_NOTIFIED, LOW_BATTERY_BLOCKED,
        SET_POPUP, SET_LOW_BATTERY, SET_NOTIFICATION, SET_SMART_SCAN,
        FIND_REQUEST, FIND_STARTED, FIND_STOPPED, FIND_NO_OUTPUT, FIND_FAILED,
        FIND_VOLUME, FIND_VOLUME_KEPT, FIND_VOLUME_RESTORED, FIND_VOLUME_PENDING,
        CASE_RING_REQUEST, CASE_RING_SEEN, CASE_RING_CANDIDATE, CASE_RING_LINK_FAILED, CASE_RING_NOT_CASE, CASE_RING_OTHER,
        CASE_RING_PREPARE, CASE_RING_READY, CASE_RING_LINKED, CASE_RING_DROPPED,
        CASE_RING_CLOSER, CASE_RING_AWAY, CASE_RING_LOST,
        CASE_RING_MATCHED, CASE_RING_STARTED, CASE_RING_REFUSED, CASE_RING_STOPPED, CASE_RING_ENDED,
        SET_PLACE, PLACE_REQUEST, PLACE_SAVED, PLACE_NONE, PLACE_DENIED,
        RENAME_REQUEST, RENAME_WRITTEN, RENAME_FAILED, ALIAS_FAILED,
        UPDATE_CHECK, UPDATE_AVAILABLE, UP_TO_DATE, NO_RELEASE, UPDATE_NETWORK, UPDATE_HTTP, UPDATE_RATE_LIMITED,
        STARTUP, FOREGROUND_CHECK, AUTO_RETRY, BT_OFF, BT_ON, CONNECT_PERMISSION_MISSING,
        A2DP_STATE, MATCH_UUID, MATCH_NAME, TARGET_NOT_PAIRED, CONNECT_SKIPPED,
        PAIRING_QUERY_FAILED, PAIRING_RECHECK, CANDIDATES_LINKED, CANDIDATES_AUDIO, SELECTED_A2DP, SELECTED_PLAYING,
        PAIRED_MATCHES, ACL_CONNECTED, ACL_DISCONNECTED, LINK_UP, LINK_DOWN, LINK_UNKNOWN,
        ENCRYPTION_UNKNOWN, SOCKET_SECURE, SOCKET_INSECURE, SOCKET_CONSTRUCTOR,
        SOCKET_DENIED, SOCKET_IO_ERROR, SOCKET_OTHER_ERROR, READ_FAILED, FIRST_PACKET,
        ALREADY_CONNECTED, ENCRYPTED, READY_TIMEOUT, SOCKET_TIMEOUT, SOCKET_FAILED, NO_SOCKET,
        SOCKET_CONNECTED, SOCKET_CLOSED, HANDSHAKE, HANDSHAKE_REPLY, NO_REPLY, HANDSHAKE_RETRY, SUBSCRIBE, SUBSCRIBE_RETRY, MODE_MISSING,
        SESSION_TAKEN, SESSION_YIELDED, CHANNEL_PROBE, CHANNEL_ALIVE, CHANNEL_SILENT, CHANNEL_RENEW,
        DEVICE_INFO, MODE_REQUEST, MODE_WRITTEN, MODE_REPORTED, MODE_UNCONFIRMED,
        MODE_FIRST_MS, MODE_WAIT_MS, MODE_INVALID, MODE_CONFIRMED, MODE_MISMATCH, MODE_INTERRUPTED,
        MODE_TAP_BUSY, MODE_TAP_SELECTED, MODE_UNAVAILABLE, MODE_SHOWN,
        STRENGTH_WRITTEN, STRENGTH_CONFIRMED, STRENGTH_UNCONFIRMED, STRENGTH_WRITE_FAILED,
        STRENGTH_REQUEST, STRENGTH_REPORTED, WRITE_FAILED, LIMITED_MODE,
        COMPANION_APPEARED, COMPANION_REBOUND, SET_AUTO_WAKE,
        AUDIO_REQUEST, AUDIO_LINK_UP, AUDIO_CHECK, AUDIO_TIMEOUT,
        PACKET_ERROR, PRIMARY_BUD, CONTROL_RETRY, MIC_REAPPLIED, EARLY_DROP, RETRY_STOPPED, LOCATION_OFF,
        EAR_PAUSE, EAR_RESUME, EAR_COALESCED, EAR_SUPERSEDED, EAR_DISABLED, EAR_NO_PLAYBACK, EAR_NO_BLUETOOTH,
        EAR_CHECK_FAILED, EAR_PAUSE_FAILED, EAR_RESUME_FAILED,
        TALK_START, TALK_END, TALK_DUCK, TALK_RESTORE, TALK_TIMEOUT, TALK_VOLUME_MOVED,
        SLEEP_REPORT, SLEEP_PAUSE,
        SET_HEAD, HEAD_START, HEAD_DATA, HEAD_NO_DATA, HEAD_UNKNOWN, HEAD_STOPPED, HEAD_STILL_ON, HEAD_NOD, HEAD_SHAKE,
        CALL_RINGING, CALL_BUSY, CALL_RING_END, CALL_ANSWER, CALL_DECLINE, CALL_FAILED,
    }

    private val start = nowMs()
    private var awaitingModeSince: Long? = null
    private var unparsed = 0
    private var unsupported = 0
    private var received = 0
    private var lastReceivedAt = 0L
    private var batteries = 0
    private var ears = 0
    private val opcodes = LinkedHashMap<Int, Int>()
    private val counts = java.util.EnumMap<Event, Int>(Event::class.java)

    /** App 这次启动以来，关键事件各发生了几次；一次都没有时是 null */
    @Synchronized fun totals(): String? =
        counts.entries.joinToString(" ") { (event, n) -> "$event=$n" }.ifEmpty { null }

    /** 收到一个包。电量和入耳状态没变化时不逐条记，所以另外数个数，才分得清是没变还是耳机不上报了 */
    @Synchronized fun packet(msg: AapMessage?) {
        received++
        lastReceivedAt = nowMs() - start
        when (msg) {
            is AapMessage.Battery -> batteries++
            is AapMessage.EarDetection -> ears++
            is AapMessage.Other -> {
                unsupported++
                if (msg.opcode in opcodes || opcodes.size < MAX_OPCODES) opcodes[msg.opcode] = (opcodes[msg.opcode] ?: 0) + 1
            }
            null -> unparsed++
            else -> Unit
        }
    }

    private fun packetCounts(): List<String> = buildList {
        if (received == 0) return@buildList
        // idle 是最后一个包到现在多久。只写编号和个数，不写内容
        add("PACKETS total=$received idle=${nowMs() - start - lastReceivedAt}ms battery=$batteries ear=$ears")
        if (unparsed > 0 || unsupported > 0) {
            val types = opcodes.entries.joinToString(",") { (op, n) -> "%02X".format(op) + if (n > 1) "x$n" else "" }
            add("PACKET_COUNTS unparsed=$unparsed unsupported=$unsupported" + if (types.isEmpty()) "" else " opcodes=$types")
        }
    }

    private fun resetPackets() {
        unparsed = 0
        unsupported = 0
        received = 0
        batteries = 0
        ears = 0
        opcodes.clear()
    }

    private data class Entry(val seq: Long, val text: String)
    private val lines = ArrayDeque<Entry>()
    private var sequence = 0L
    private var failure = emptyList<Entry>()
    private var captureUntil = 0L
    // 反复点模式会很快把连接开头挤出去，而没电量、不回话这类问题正要看开头
    private var head = emptyList<Entry>()
    private var headUntil = 0L
    private var headEndsAt = 0L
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
        append(nowMs() - start, "CONTROL_$stage ${msg.id.settingName()}=${msg.settingValue()}")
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

    /** 预计可用时间：电量每到整十记一次，用完一次再记一次学到的比例，用来核对估得准不准 */
    @Synchronized fun batteryTime(summary: String) = append(nowMs() - start, "BATTERY_TIME $summary")

    /** 上次运行是怎么结束的，见 [exitSummary] */
    @Synchronized fun previousExit(summary: String) = append(nowMs() - start, "PREVIOUS_EXIT $summary")

    private fun append(ms: Long, line: String) {
        if (lines.size == MAX_EVENTS) lines.removeFirst()
        val entry = Entry(++sequence, "+${ms}ms $line")
        lines.addLast(entry)
        sink?.invoke(entry.text)
        if (sequence <= captureUntil) failure = failure + entry
        if (sequence <= headUntil) {
            if (ms <= headEndsAt) head = head + entry else headUntil = 0L
        }
    }

    @Synchronized fun record(action: ConnectAction) = append(nowMs() - start, action.name)

    @Synchronized fun adaptiveContext(cycle: Int?, allowOff: Int?, pendingStrength: Int?) {
        append(nowMs() - start, "ADAPTIVE_CONTEXT cycle=${cycle ?: "?"} allowOff=${allowOff ?: "?"} strengthPending=${pendingStrength ?: "-"}")
    }

    /** 只保存固定类别和系统错误码，不把异常文本、设备名或地址写进反馈。 */
    @Synchronized internal fun socketFailure(attempt: Int, error: Throwable) {
        val failure = classifySocketFailure(error)
        val code = failure.code?.let { " code=$it" }.orEmpty()
        append(nowMs() - start, "${failure.event} $attempt reason=${failure.reason}$code")
        record(Event.SOCKET_FAILED, attempt)
    }

    @Synchronized fun modeTap(shown: ListeningMode?, target: ListeningMode, pending: ListeningMode?) {
        headUntil = 0L
        val replacing = pending?.let { " pending=${it.code}" }.orEmpty()
        append(nowMs() - start, "MODE_TAP ${shown?.code ?: "?"}->${target.code}$replacing")
    }

    /** 耳机声明的能力，原样记下来，用来以后按能力而不是按型号决定显示哪些设置 */
    @Synchronized fun capabilities(summary: String) = append(nowMs() - start, "CAPABILITIES $summary")

    /** 进程被清理后仍能分清旧缓存和新定位，只记来源类别、采样间隔和精度。 */
    @Synchronized fun placeSaved(provider: String, ageMs: Long, meters: Int) {
        val source = when (provider) {
            "gps", "network", "fused", "passive" -> provider
            else -> "other"
        }
        append(nowMs() - start, "${Event.PLACE_SAVED} $meters source=$source ageMs=$ageMs")
    }

    @Synchronized fun record(event: Event, value: Int? = null) {
        if (event == Event.SOCKET_CLOSED || event == Event.SOCKET_CONNECTED) {
            awaitingModeSince = if (event == Event.SOCKET_CONNECTED) nowMs() - start else null
            pending.values.forEach { control("INTERRUPTED", it.request) }
            pending.clear()
            if (event == Event.SOCKET_CLOSED) packetCounts().forEach { append(nowMs() - start, it) }
            resetPackets()
        }
        if (event == Event.TARGET_CHANGED) forgetHeadset()
        if (event in COUNTED) counts.merge(event, 1, Int::plus)
        append(nowMs() - start, event.name + (value?.let { " $it" } ?: ""))
        if (event == Event.SOCKET_CONNECTED) {
            head = lines.takeLast(HEAD_BEFORE + 1)
            headUntil = sequence + HEAD_AFTER
            headEndsAt = nowMs() - start + HEAD_MS
        }
        when (event) {
            Event.NO_SOCKET, Event.CONNECT_FAILED, Event.NO_DEVICE_DATA, Event.NO_BATTERY, Event.MODE_UNCONFIRMED,
            Event.MODE_MISMATCH, Event.MODE_UNAVAILABLE, Event.POPUP_FAILED, Event.NOTIFICATION_BLOCKED,
            Event.STRENGTH_UNCONFIRMED, Event.STRENGTH_WRITE_FAILED, Event.WRITE_FAILED,
            Event.MODE_INTERRUPTED, Event.STRENGTH_INTERRUPTED, Event.BLE_SCAN_FAILED,
            Event.SERVICE_BLOCKED, Event.SERVICE_START_FAILED, Event.FIND_FAILED, Event.RENAME_FAILED,
            Event.LOW_BATTERY_BLOCKED, Event.ALIAS_FAILED, Event.FIND_NO_OUTPUT,
            Event.PACKET_ERROR, Event.RETRY_STOPPED, Event.CASE_RING_ENDED,
            Event.NO_REPLY, Event.SESSION_TAKEN, Event.SESSION_YIELDED, Event.CHANNEL_SILENT -> markFailure()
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
        val extra = listOfNotNull(wait) + packetCounts().map { "+${nowMs() - start}ms $it" }
        return (window(MAX_EVENTS - extra.size) + extra).joinToString("\n")
    }

    /** 最近的事件，加上已经滚出去的连接开头和最近一次故障；中间断开的地方写明省略了几条。总数不超过 [limit] */
    private fun window(limit: Int): List<String> {
        val pinned = (head + failure).distinctBy { it.seq }.sortedBy { it.seq }
        var size = minOf(limit, lines.size)
        while (true) {
            val recent = lines.takeLast(size)
            val from = recent.firstOrNull()?.seq ?: return emptyList()
            val shown = pinned.filter { it.seq < from } + recent
            val result = mutableListOf<String>()
            shown.forEachIndexed { i, entry ->
                val gap = if (i == 0) 0 else entry.seq - shown[i - 1].seq - 1
                if (gap > 0) result += entry.text.substringBefore(' ') + " EVENTS_OMITTED $gap"
                result += entry.text
            }
            if (result.size <= limit) return result
            size--
        }
    }

    @Synchronized fun clear() {
        lines.clear()
        failure = emptyList()
        captureUntil = 0L
        head = emptyList()
        headUntil = 0L
        counts.clear()
        resetPackets()
        previousHeadset = null
        pending.clear()
        awaitingModeSince = null
    }
}

private val switches = mapOf(
    Aap.Ctl.EAR_DETECTION to "EAR_DETECTION",
    Aap.Ctl.CONVERSATION_DETECT to "CONVERSATION_DETECT",
    Aap.Ctl.SLEEP_DETECTION to "SLEEP_DETECTION",
    Aap.Ctl.ADAPTIVE_VOLUME to "ADAPTIVE_VOLUME",
    Aap.Ctl.ONE_BUD_ANC to "ONE_BUD_ANC",
    Aap.Ctl.IN_CASE_TONE to "IN_CASE_TONE",
    Aap.Ctl.ALLOW_OFF_OPTION to "ALLOW_OFF",
)
private val numericControls = mapOf(
    Aap.Ctl.MIC_MODE to "MIC_MODE",
    Aap.Ctl.LISTENING_MODE_CONFIGS to "MODE_CYCLE",
    Aap.Ctl.CALL_MANAGEMENT to "CALL_MANAGEMENT",
    Aap.Ctl.DOUBLE_CLICK_INTERVAL to "DOUBLE_CLICK_INTERVAL",
    Aap.Ctl.CLICK_HOLD_INTERVAL to "CLICK_HOLD_INTERVAL",
    Aap.Ctl.CHIME_VOLUME to "CHIME_VOLUME",
)

private fun Int.settingName() = switches[this] ?: numericControls[this] ?: toString()
private fun AapMessage.Control.settingValue() = if (id == Aap.Ctl.CALL_MANAGEMENT) value2 else value

/** 只列出已知设置。controls 还可能含本机记忆值或待确认的写入，不能当作耳机确认。 */
private fun StringBuilder.appendHeadsetSettings(aap: AapState) {
    val source = when {
        aap.controls[Aap.Ctl.EAR_DETECTION] in 1..2 -> "reported"
        aap.earPreference != null -> "preference"
        aap.connection is AapConnection.Connected -> "default"
        else -> null
    }
    val enabled = source?.let { aap.earEnabled }
    appendLine("Ear earEnabled=${enabled ?: "?"} earSource=${source ?: "?"} earPreference=${aap.earPreference ?: "?"}")
    append("Switches")
    for ((id, name) in switches) {
        val value = when (aap.controls[id]) { 1 -> "true"; 2 -> "false"; else -> "?" }
        append(" $name=$value")
    }
    append("\nControls")
    for ((id, name) in numericControls) {
        val value = if (id == Aap.Ctl.CALL_MANAGEMENT) aap.controls2[id] else aap.controls[id]
        append(" $name=${value ?: "?"}")
    }
    aap.eq?.let { append(" EQ=${it.h1} bands=${it.low}/${it.mid}/${it.high}") }
}

/** 反馈中的配置快照只随设备信息发送。不要把偏好文件、位置、校准数据或使用记录放进来。 */
internal fun Settings.settingsSummary(smartScanActive: Boolean, widgetGlass: Boolean): String = buildString {
    append("Settings popup=$connectPopup notification=$batteryNotification lowBattery=$lowBatteryAlert")
    appendLine(" smartScan=$smartScanActive batteryTime=$batteryTime smartScanPreference=$smartScan")
    appendLine("Settings hideRecents=$hideRecents debug=$debug recordPlace=$recordPlace limitedHintDismissed=$limitedHintDismissed")
    append("Settings headGestures=$headGestures headLearned=$headLearned usageAnalysis=$usageAnalysis")
    appendLine(" postureEnabled=$postureEnabled postureCalibrated=$postureCalibrated")
    append("Appearance theme=${themeMode.key} widgetGlass=$widgetGlass homeLayout=${homeLayout.key}")
    append(" homeOrder=${homeOrder.joinToString(",") { it.key }}")
    append(" hiddenHomeItems=${HomeItem.entries.filter { it in hiddenHomeItems }.joinToString(",") { it.key }.ifEmpty { "-" }}")
}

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
            connection.taken -> "taken by another app"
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
    appendLine()
    appendHeadsetSettings(aap)
}

data class DiagnosticSnapshot(val device: String, val logs: String)
