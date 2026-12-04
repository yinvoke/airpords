package com.yin.podsdroid

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    /** 耳机连着时在通知栏常驻显示电量（同时让 App 留在后台） */
    val batteryNotification: Boolean = true,
    /** 耳机连上时从屏幕顶部滑出提示 */
    val connectPopup: Boolean = true,
    /** 调试模式：主页多出「调试日志」入口。连点五次版本号切换 */
    val debug: Boolean = false,
    /** 不在最近任务（多任务）界面里显示 */
    val hideRecents: Boolean = false,
    /** 耳机或充电盒电量降到 10%、5% 时各提醒一次 */
    val lowBatteryAlert: Boolean = true,
)

/** 保存在本机的少量设置和缓存 */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("pods", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(
        Settings(sp.getBoolean(K_BATTERY, true), sp.getBoolean(K_POPUP, true), sp.getBoolean(K_DEBUG, false), sp.getBoolean(K_HIDE_RECENTS, false), sp.getBoolean(K_LOW, true)),
    )
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    fun setBatteryNotification(on: Boolean) {
        sp.edit().putBoolean(K_BATTERY, on).apply()
        _settings.value = _settings.value.copy(batteryNotification = on)
    }

    fun setConnectPopup(on: Boolean) {
        sp.edit().putBoolean(K_POPUP, on).apply()
        _settings.value = _settings.value.copy(connectPopup = on)
    }

    fun setLowBatteryAlert(on: Boolean) {
        sp.edit().putBoolean(K_LOW, on).apply()
        _settings.value = _settings.value.copy(lowBatteryAlert = on)
    }

    fun setDebug(on: Boolean) {
        sp.edit().putBoolean(K_DEBUG, on).apply()
        _settings.value = _settings.value.copy(debug = on)
    }

    fun setHideRecents(on: Boolean) {
        sp.edit().putBoolean(K_HIDE_RECENTS, on).apply()
        _settings.value = _settings.value.copy(hideRecents = on)
    }

    /** 上次查到的最新固件版本，以及查询时间（毫秒） */
    fun cachedFirmware(model: String): Pair<String?, Long> =
        sp.getString("fw_$model", null) to sp.getLong("fw_at_$model", 0)

    fun saveFirmware(model: String, build: String?, now: Long) {
        sp.edit().putString("fw_$model", build).putLong("fw_at_$model", now).apply()
    }

    private companion object {
        const val K_BATTERY = "battery_notification"
        const val K_POPUP = "connect_popup"
        const val K_LOW = "low_battery_alert"
        const val K_DEBUG = "debug"
        const val K_HIDE_RECENTS = "hide_recents"
    }
}
