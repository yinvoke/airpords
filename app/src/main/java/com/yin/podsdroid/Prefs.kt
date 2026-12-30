package com.yin.podsdroid

import android.content.Context
import androidx.core.content.edit
import com.yin.podsdroid.ble.CaseIdentity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 应用外观主题 */
enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
}

/** 主页布局样式 */
enum class HomeLayout(val key: String) {
    /** 硬件双卡 + 下方列表（默认） */
    MIXED("mixed"),
    /** 纯列表 */
    LIST("list"),
    /** 纯卡片 2 列网格 */
    CARDS("cards"),
}

/** 首页底部卡片中可自定义显示与顺序的功能入口（「音频与路径」「控制与手势」与「其他」固定保留） */
enum class HomeItem(val key: String) {
    POPUP("popup"),
    WIDGETS("widgets"),
    FIND("find"),
    USAGE("usage"),
    BATTERY_HEALTH("battery_health"),
}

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
    /** 电量预估（实验性）：估算耳机剩余可用时长并在主页显示入口 */
    val batteryTime: Boolean = true,
    /** 使用分析：在本地记录每日使用时长与音量 */
    val usageAnalysis: Boolean = true,
    /** 主页的兼容模式提示被用户关掉了 */
    val limitedHintDismissed: Boolean = false,
    /** 耳机连上和断开时记下手机的位置，见 [LastPlace] */
    val recordPlace: Boolean = false,
    /** 主页的布局样式：卡片+列表（默认）、列表、纯卡片 */
    val homeLayout: HomeLayout = HomeLayout.MIXED,
    /** 首页可自定义功能的显示顺序 */
    val homeOrder: List<HomeItem> = HomeItem.entries,
    /** 首页被用户隐藏的功能入口，默认为空（全部显示） */
    val hiddenHomeItems: Set<HomeItem> = emptySet(),
    /** 外观主题：跟随系统（默认）、浅色、深色 */
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** 来电响铃时点头接听、摇头拒接。没有电话权限时不起作用 */
    val headGestures: Boolean = false,
    /** 点头和摇头都学会过：「头部姿势」页不再一进来就教 */
    val headLearned: Boolean = false,
    /** 用户的开关选择与当前是否正在采样分开保存。 */
    val postureEnabled: Boolean = false,
    val postureCalibrated: Boolean = false,
) {
    fun showOnHome(item: HomeItem): Boolean = item !in hiddenHomeItems
    val isHomeCustomDefault: Boolean get() = homeLayout == HomeLayout.MIXED && hiddenHomeItems.isEmpty() && homeOrder == HomeItem.entries
}

/** 保存在本机的少量设置和缓存 */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("pods", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(
        Settings(sp.getBoolean(K_BATTERY, true), sp.getBoolean(K_POPUP, true), sp.getBoolean(K_DEBUG, false), sp.getBoolean(K_HIDE_RECENTS, false), sp.getBoolean(K_LOW, true), sp.getBoolean(K_SMART_SCAN, true),
            sp.getBoolean(K_BATTERY_TIME, true), sp.getBoolean(K_USAGE_ANALYSIS, true), sp.getBoolean(K_LIMITED_HINT_DISMISSED, false), sp.getBoolean(K_RECORD_PLACE, false),
            decodeHomeLayout(sp.getString(K_HOME_LAYOUT, null), sp.getBoolean(K_HOME_LIST, false)),
            decodeHomeOrder(sp.getString(K_HOME_ORDER, null)),
            decodeHiddenHome(sp.getString(K_HIDDEN_HOME, null)),
            decodeThemeMode(sp.getString(K_THEME_MODE, null)),
            sp.getBoolean(K_HEAD, false), sp.getBoolean(K_HEAD_LEARNED, false),
            postureEnabled = sp.getBoolean(K_POSTURE_ENABLED, false),
            postureCalibrated = sp.all.keys.any { it.startsWith(K_POSTURE_FRAME) }),
    )
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    /** 仅在应用打开时检查。与使用分析分开，关闭分析或清除记录不会再次邀请。 */
    fun takeSupportInvite(now: Long = System.currentTimeMillis()): Boolean {
        if (sp.getBoolean(SUPPORT_INVITE_ID, false)) return false
        // 旧版已展示过的也是 sponsor-01，升级后不再重复邀请。
        if (sp.getBoolean("support_invited", false)) {
            sp.edit { putBoolean(SUPPORT_INVITE_ID, true) }
            return false
        }
        val first = sp.getLong(K_FIRST_HOME, -1L)
        if (first < 0L || now < first) {
            sp.edit { putLong(K_FIRST_HOME, now) }
            return false
        }
        if (now - first < 48 * 60 * 60 * 1000L) return false
        sp.edit { putBoolean(SUPPORT_INVITE_ID, true) }
        return true
    }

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

    fun setBatteryTime(on: Boolean) {
        sp.edit().putBoolean(K_BATTERY_TIME, on).apply()
        _settings.value = _settings.value.copy(batteryTime = on)
    }

    fun setUsageAnalysis(on: Boolean) {
        sp.edit().putBoolean(K_USAGE_ANALYSIS, on).apply()
        _settings.value = _settings.value.copy(usageAnalysis = on)
    }

    /** 旧版本只保存每日统计。升级后可浏览已有历史，收到首次校准前不会自动采集。 */
    fun showExistingPostureHistory() {
        if (!sp.contains(K_POSTURE_ENABLED)) setPostureEnabled(true)
    }

    fun setPostureEnabled(on: Boolean) {
        sp.edit { putBoolean(K_POSTURE_ENABLED, on) }
        _settings.value = _settings.value.copy(postureEnabled = on)
    }

    fun postureFrame(key: String): String? = sp.getString(K_POSTURE_FRAME + key, null)

    fun savePostureFrame(key: String, frame: String) {
        sp.edit {
            putString(K_POSTURE_FRAME + key, frame)
            putBoolean(K_POSTURE_ENABLED, true)
        }
        _settings.value = _settings.value.copy(postureEnabled = true, postureCalibrated = true)
    }

    fun clearPosture() {
        sp.edit {
            for (key in sp.all.keys) if (key.startsWith(K_POSTURE_FRAME)) remove(key)
            putBoolean(K_POSTURE_ENABLED, false)
        }
        _settings.value = _settings.value.copy(postureEnabled = false, postureCalibrated = false)
    }

    fun dismissLimitedHint() {
        sp.edit().putBoolean(K_LIMITED_HINT_DISMISSED, true).apply()
        _settings.value = _settings.value.copy(limitedHintDismissed = true)
    }

    fun setRecordPlace(on: Boolean) {
        sp.edit().putBoolean(K_RECORD_PLACE, on).apply()
        _settings.value = _settings.value.copy(recordPlace = on)
    }

    fun setHomeLayout(layout: HomeLayout) {
        sp.edit().putString(K_HOME_LAYOUT, layout.key).putBoolean(K_HOME_LIST, layout == HomeLayout.LIST).apply()
        _settings.value = _settings.value.copy(homeLayout = layout)
    }

    fun setHomeItemVisible(item: HomeItem, visible: Boolean) {
        val next = if (visible) _settings.value.hiddenHomeItems - item else _settings.value.hiddenHomeItems + item
        sp.edit().putString(K_HIDDEN_HOME, encodeHiddenHome(next)).apply()
        _settings.value = _settings.value.copy(hiddenHomeItems = next)
    }

    fun moveHomeItem(item: HomeItem, toIndex: Int) {
        val cur = _settings.value.homeOrder.toMutableList()
        val from = cur.indexOf(item)
        if (from < 0 || toIndex !in cur.indices || from == toIndex) return
        cur.removeAt(from)
        cur.add(toIndex, item)
        sp.edit().putString(K_HOME_ORDER, encodeHomeOrder(cur)).apply()
        _settings.value = _settings.value.copy(homeOrder = cur)
    }

    fun resetHomeItems() {
        sp.edit().remove(K_HOME_LAYOUT).putBoolean(K_HOME_LIST, false).remove(K_HIDDEN_HOME).remove(K_HOME_ORDER).apply()
        _settings.value = _settings.value.copy(homeLayout = HomeLayout.MIXED, hiddenHomeItems = emptySet(), homeOrder = HomeItem.entries)
    }

    fun setThemeMode(mode: ThemeMode) {
        sp.edit().putString(K_THEME_MODE, mode.key).apply()
        _settings.value = _settings.value.copy(themeMode = mode)
    }

    fun setHeadGestures(on: Boolean) {
        sp.edit().putBoolean(K_HEAD, on).apply()
        _settings.value = _settings.value.copy(headGestures = on)
    }

    fun setHeadLearned() {
        sp.edit().putBoolean(K_HEAD_LEARNED, true).apply()
        _settings.value = _settings.value.copy(headLearned = true)
    }

    /** 上次记下的位置，只存一个 */
    fun place(): Place? = Place.decode(sp.getString(K_PLACE, null), sp.getString(K_PLACE_NAME, null))

    fun savePlace(p: Place?) {
        sp.edit().putString(K_PLACE, p?.encode()).putString(K_PLACE_NAME, p?.name).apply()
    }

    /** 某副耳机（按蓝牙地址）的充电盒，响铃前用来核对 */
    fun caseIdentity(address: String): CaseIdentity? = CaseIdentity.decode(sp.getString(K_CASE + address, null))

    fun saveCaseIdentity(address: String, case: CaseIdentity?) {
        sp.edit().putString(K_CASE + address, case?.encode()).apply()
    }

    /**
     * 上次认出来的充电盒的蓝牙地址，下次直接找它。协议规定充电盒离开主人后一天换一次地址，过期的不算；
     * 换了一副耳机、固件升级过的也不算。
     */
    fun lastCaseAddress(case: CaseIdentity): String? {
        val (address, at, of) = sp.getString(K_CASE_ADDRESS, null)?.split('|')?.takeIf { it.size == 3 } ?: return null
        val age = System.currentTimeMillis() - (at.toLongOrNull() ?: return null)
        return address.takeIf { of == case.encode() && age in 0 until CASE_ADDRESS_MS }
    }

    fun saveLastCaseAddress(address: String, case: CaseIdentity) {
        sp.edit().putString(K_CASE_ADDRESS, "$address|${System.currentTimeMillis()}|${case.encode()}").apply()
    }

    /** 找耳机把音量拉满之前的音量，恢复后清掉。立刻写进存储：响的时候 App 可能被杀掉 */
    internal var volumeBeforeFind: LoudVolume.Saved?
        get() = LoudVolume.Saved.decode(sp.getString(K_FIND_VOLUME, null))
        set(value) { sp.edit(commit = true) { putString(K_FIND_VOLUME, value?.encode()) } }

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

    /** 某副耳机（按蓝牙地址）左耳或右耳的放电规律和这次的记录，见 [BudTimer] */
    fun batteryUse(address: String, left: Boolean): String? = sp.getString(batteryUseKey(address, left), null)

    fun saveBatteryUse(address: String, left: Boolean, value: String) {
        sp.edit().putString(batteryUseKey(address, left), value).apply()
    }

    private fun batteryUseKey(address: String, left: Boolean) = K_BATTERY_USE + (if (left) "l_" else "r_") + address

    /** 最近存过放电曲线的耳机地址，断开状态下「使用分析」也能展示满电续航 */
    fun savedBatteryUseAddress(): String? = sp.all.keys
        .firstOrNull { it.startsWith(K_BATTERY_USE + "l_") || it.startsWith(K_BATTERY_USE + "r_") }
        ?.removePrefix(K_BATTERY_USE + "l_")
        ?.removePrefix(K_BATTERY_USE + "r_")

    /** 上次连上的耳机型号与蓝牙地址，断开状态下「使用分析」用来读取满电续航 */
    fun lastHeadset(): Pair<String, String?>? =
        sp.getString(K_LAST_ADDRESS, null)?.let { it to sp.getString(K_LAST_MODEL, null) }

    fun saveLastHeadset(address: String, model: String?) {
        val prev = lastHeadset()
        if (prev?.first == address && (model == null || prev.second == model)) return
        sp.edit().putString(K_LAST_ADDRESS, address).apply {
            if (model != null) putString(K_LAST_MODEL, model)
        }.apply()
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

        internal fun decodeThemeMode(raw: String?): ThemeMode =
            ThemeMode.entries.firstOrNull { it.key == raw } ?: ThemeMode.SYSTEM

        internal fun decodeHomeLayout(raw: String?, legacyList: Boolean): HomeLayout =
            HomeLayout.entries.firstOrNull { it.key == raw }
                ?: if (legacyList) HomeLayout.LIST else HomeLayout.MIXED

        internal fun encodeHomeOrder(items: List<HomeItem>): String =
            items.joinToString(",") { it.key }

        internal fun decodeHomeOrder(s: String?): List<HomeItem> {
            val parsed = s.orEmpty().split(',')
                .mapNotNull { key -> HomeItem.entries.firstOrNull { it.key == key } }
                .distinct()
            return parsed + HomeItem.entries.filter { it !in parsed }
        }

        internal fun encodeHiddenHome(items: Set<HomeItem>): String =
            HomeItem.entries.filter { it in items }.joinToString(",") { it.key }

        internal fun decodeHiddenHome(s: String?): Set<HomeItem> =
            s.orEmpty().split(',').mapNotNull { key -> HomeItem.entries.firstOrNull { it.key == key } }.toSet()

        private const val K_CONTROLS = "ctl_"
        private const val K_CASE = "case_"
        private const val K_BATTERY_USE = "battery_use_"
        private const val K_RECORD_PLACE = "record_place"
        private const val K_HOME_LIST = "home_list"
        private const val K_HOME_LAYOUT = "home_layout"
        private const val K_HOME_ORDER = "home_item_order"
        private const val K_HIDDEN_HOME = "hidden_home_items"
        private const val K_THEME_MODE = "theme_mode"
        private const val K_HEAD = "head_gestures"
        private const val K_HEAD_LEARNED = "head_learned"
        private const val K_CASE_ADDRESS = "last_case_address"
        private const val CASE_ADDRESS_MS = 24 * 60 * 60_000L
        private const val K_FIND_VOLUME = "volume_before_find"
        private const val K_PLACE = "last_place"
        private const val K_PLACE_NAME = "last_place_name"
        private const val K_WIDGET_GLASS = "widget_glass"
        private const val K_LAST_NAME = "last_device_name"
        private const val K_LAST_PRO = "last_device_pro"
        private const val K_LAST_ADDRESS = "last_device_address"
        private const val K_LAST_MODEL = "last_device_model"
        private const val K_BATTERY = "battery_notification"
        private const val K_POPUP = "connect_popup"
        private const val K_LOW = "low_battery_alert"
        private const val K_DEBUG = "debug"
        private const val K_HIDE_RECENTS = "hide_recents"
        private const val K_SMART_SCAN = "smart_scan"
        private const val K_BATTERY_TIME = "battery_time"
        private const val K_USAGE_ANALYSIS = "usage_analysis"
        private const val K_POSTURE_ENABLED = "posture_enabled"
        private const val K_POSTURE_FRAME = "posture_frame_"
        private const val K_FIRST_HOME = "first_home_ms"
        private const val SUPPORT_INVITE_ID = "sponsor-01"
        private const val K_LIMITED_HINT_DISMISSED = "limited_hint_dismissed"
        private const val K_LIMITED_BUILD = "limited_build"
        private const val K_WORKED_BUILD = "worked_build"
        private const val K_UPDATE_AT = "update_at"
        private const val K_UPDATE_VERSION = "update_version"
        private const val K_UPDATE_NOTES = "update_notes"
        private const val K_UPDATE_URL = "update_url"
    }
}
