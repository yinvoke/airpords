package com.yin.podsdroid

import android.content.Context
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.ble.BleStatus

/** 界面、通知共用的电量取值：优先 AAP，其次 BLE 广播，最后是系统记录的总电量 */
data class Levels(val left: Int?, val right: Int?, val case: Int?, val system: Int?) {
    /** 两只耳机里电量较低的那只 */
    val lowestPod: Int? get() = listOfNotNull(left, right).minOrNull() ?: system
    /** 有没有任何一项读数 */
    val any: Boolean get() = left != null || right != null || case != null || system != null
}

fun UiState.levels() = Levels(
    left = aap.battery?.left?.level ?: ble?.left,
    right = aap.battery?.right?.level ?: ble?.right,
    case = aap.battery?.case?.level ?: ble?.case,
    system = systemBattery,
)

internal fun batterySources(aap: AapMessage.Battery?, ble: BleStatus?): String {
    fun source(level: Int?, fallback: Int?) = when {
        level != null -> "AAP"
        fallback != null -> "BLE"
        else -> "?"
    }
    return listOf(source(aap?.left?.level, ble?.left), source(aap?.right?.level, ble?.right),
        source(aap?.case?.level, ble?.case)).joinToString("/")
}

/** 一行文字的电量，例如"左 96% · 右 95% · 充电盒 80%" */
fun Levels.text(context: Context): String {
    val parts = listOfNotNull(
        left?.let { context.getString(R.string.bat_left, it) },
        right?.let { context.getString(R.string.bat_right, it) },
        case?.let { context.getString(R.string.bat_case, it) },
    )
    return when {
        parts.isNotEmpty() -> parts.joinToString(" · ")
        system != null -> context.getString(R.string.bat_system, system)
        else -> context.getString(R.string.reading_battery)
    }
}

val UiState.deviceName: String get() = aap.info?.name ?: pairedDevice ?: "AirPods"
