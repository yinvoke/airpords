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
    /** 电量优化（实验性）：只在界面开着时扫描耳机广播，见 [com.yin.podsdroid.ble.BleScanner]。兼容模式下不起作用，见 [UiState.smartScan] */
    val smartScan: Boolean = true,
    /** 主页的兼容模式提示被用户关掉了 */
    val limitedHintDismissed: Boolean = false,
)

/** 保存在本机的少量设置和缓存 */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("pods", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(
        Settings(sp.getBoolean(K_BATTERY, true), sp.getBoolean(K_POPUP, true), sp.getBoolean(K_DEBUG, false), sp.getBoolean(K_HIDE_RECENTS, false), sp.getBoolean(K_LOW, true), sp.getBoolean(K_SMART_SCAN, true),
            sp.getBoolean(K_LIMITED_HINT_DISMISSED, false)),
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

    /** 控制通道失败过的系统版本指纹；没有记录或系统已升级时与当前指纹不同。 */
    fun limitedBuild(): String? = sp.getString(K_LIMITED_BUILD, null)

    fun setLimitedBuild(fingerprint: String?) {
        sp.edit().putString(K_LIMITED_BUILD, fingerprint).apply()
    }

    /** 控制通道连成功过的系统版本指纹。 */
    fun workedBuild(): String? = sp.getString(K_WORKED_BUILD, null)

    fun setWorkedBuild(fingerprint: String) {
        sp.edit().putString(K_WORKED_BUILD, fingerprint).apply()
    }

    fun setSmartScan(on: Boolean) {
        sp.edit().putBoolean(K_SMART_SCAN, on).apply()
        _settings.value = _settings.value.copy(smartScan = on)
    }

    fun dismissLimitedHint() {
        sp.edit().putBoolean(K_LIMITED_HINT_DISMISSED, true).apply()
        _settings.value = _settings.value.copy(limitedHintDismissed = true)
    }

    /**
     * 给某副耳机（按蓝牙地址）写过的、耳机自己不上报的设置：identifier -> 两个字节。
     * 存成 "id:v1:v2,id:v1:v2"。
     */
    fun savedControls(address: String): Map<Int, Pair<Int, Int>> = decodeControls(sp.getString(K_CONTROLS + address, null))

    @Synchronized
    fun saveControl(address: String, id: Int, value: Int, value2: Int) {
        val next = savedControls(address) + (id to (value to value2))
        sp.edit().putString(K_CONTROLS + address, encodeControls(next)).apply()
    }

    @Synchronized
    fun forgetControls(address: String) {
        sp.edit().remove(K_CONTROLS + address).remove(K_WIDGET_PAIR + address).apply()
    }

    /** 上次查到的最新固件版本，以及查询时间（毫秒） */
    fun cachedFirmware(model: String): Pair<String?, Long> =
        sp.getString("fw_$model", null) to sp.getLong("fw_at_$model", 0)

    /** 查到了：记下结果，之前的失败记录作废 */
    fun saveFirmware(model: String, build: String?, now: Long) {
        sp.edit().putString("fw_$model", build).putLong("fw_at_$model", now)
            .remove("fw_fail_at_$model").remove("fw_fail_n_$model").apply()
    }

    /** 上次固件查询失败的时间（毫秒），以及已经连续失败了几次 */
    fun firmwareFailure(model: String): Pair<Long, Int> =
        sp.getLong("fw_fail_at_$model", 0) to sp.getInt("fw_fail_n_$model", 0)

    fun saveFirmwareFailure(model: String, now: Long, failures: Int) {
        sp.edit().putLong("fw_fail_at_$model", now).putInt("fw_fail_n_$model", failures).apply()
    }

    /** 上次成功检查 App 更新的时间（毫秒）；没查过为 0 */
    fun updateCheckedAt(): Long = sp.getLong(K_UPDATE_AT, 0)

    /** 上次查到的最新版本：版本号、更新说明、下载地址；没查到过为 null */
    fun cachedUpdate(): Triple<String, String, String>? {
        val version = sp.getString(K_UPDATE_VERSION, null) ?: return null
        return Triple(version, sp.getString(K_UPDATE_NOTES, "").orEmpty(), sp.getString(K_UPDATE_URL, "").orEmpty())
    }

    /** @param version 仓库里最新的版本号；还没有发布过版本时为 null */
    fun saveUpdateCheck(now: Long, version: String?, notes: String = "", url: String = "") {
        sp.edit().putLong(K_UPDATE_AT, now).apply {
            if (version == null) remove(K_UPDATE_VERSION).remove(K_UPDATE_NOTES).remove(K_UPDATE_URL)
            else putString(K_UPDATE_VERSION, version).putString(K_UPDATE_NOTES, notes).putString(K_UPDATE_URL, url)
        }.apply()
    }

    /** 上次连上的耳机：名字，是不是 Pro（决定图标）。桌面小组件在耳机断开后照样按它显示 */
    data class LastDevice(val name: String, val pro: Boolean)

    fun lastDevice(): LastDevice? =
        sp.getString(K_LAST_NAME, null)?.let { LastDevice(it, sp.getBoolean(K_LAST_PRO, false)) }

    fun saveLastDevice(device: LastDevice) {
        if (device == lastDevice()) return
        sp.edit().putString(K_LAST_NAME, device.name).putBoolean(K_LAST_PRO, device.pro).apply()
    }

    /** 同一副耳机的所有 2×2 小组件共用一个切换组合。 */
    fun widgetPair(address: String): Int = sp.getInt(K_WIDGET_PAIR + address, 0)
    fun setWidgetPair(address: String, code: Int) {
        sp.edit().putInt(K_WIDGET_PAIR + address, code).apply()
    }

    /** 桌面小组件的样式：false 纯色，true 玻璃 */
    fun widgetGlass(): Boolean = sp.getBoolean(K_WIDGET_GLASS, false)

    fun setWidgetGlass(on: Boolean) {
        sp.edit().putBoolean(K_WIDGET_GLASS, on).apply()
    }

    companion object {
        internal fun encodeControls(m: Map<Int, Pair<Int, Int>>): String =
            m.entries.joinToString(",") { (id, v) -> "$id:${v.first}:${v.second}" }

        /** 存的内容坏了（格式不对、数字越界）的那几项直接跳过 */
        internal fun decodeControls(s: String?): Map<Int, Pair<Int, Int>> =
            s.orEmpty().split(',').mapNotNull { item ->
                val n = item.split(':').map { it.toIntOrNull()?.takeIf { v -> v in 0..255 } ?: return@mapNotNull null }
                if (n.size == 3) n[0] to (n[1] to n[2]) else null
            }.toMap()

        private const val K_CONTROLS = "ctl_"
        private const val K_WIDGET_PAIR = "widget_pair_"
        private const val K_WIDGET_GLASS = "widget_glass"
        private const val K_LAST_NAME = "last_device_name"
        private const val K_LAST_PRO = "last_device_pro"
        private const val K_BATTERY = "battery_notification"
        private const val K_POPUP = "connect_popup"
        private const val K_LOW = "low_battery_alert"
        private const val K_DEBUG = "debug"
        private const val K_HIDE_RECENTS = "hide_recents"
        private const val K_SMART_SCAN = "smart_scan"
        private const val K_LIMITED_HINT_DISMISSED = "limited_hint_dismissed"
        private const val K_LIMITED_BUILD = "limited_build"
        private const val K_WORKED_BUILD = "worked_build"
        private const val K_UPDATE_AT = "update_at"
        private const val K_UPDATE_VERSION = "update_version"
        private const val K_UPDATE_NOTES = "update_notes"
        private const val K_UPDATE_URL = "update_url"
    }
}
