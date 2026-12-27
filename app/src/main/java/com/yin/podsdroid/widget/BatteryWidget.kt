package com.yin.podsdroid.widget

import android.Manifest
import android.annotation.SuppressLint
import android.app.LocaleManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.ParcelUuid
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import android.widget.Toast
import com.yin.podsdroid.MainActivity
import com.yin.podsdroid.PodsApp
import com.yin.podsdroid.Prefs
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.deviceName
import com.yin.podsdroid.ui.labelRes
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.floor

/** 一项电量读数 */
internal data class Reading(val level: Int?, val charging: Boolean = false)

/** 小组件上显示的全部内容。只在这些变了时刷新：连接过程中别的状态（设置、设备信息……）会连着变几十次 */
internal data class WidgetContent(
    val name: String,
    val link: Link,
    val left: Reading,
    val right: Reading,
    val case: Reading,
    /** 三项都没有读数时，系统记录的总电量 */
    val system: Int?,
    val pro: Boolean,
    /** 能在小组件上切换降噪模式：控制通道连着，耳机支持降噪（判断和 App 主页的模式条一样） */
    val modes: Boolean = false,
    /** 显示成选中的模式：点了还没等到耳机确认的那个优先，和主页一样先切过去；还没读到为 null */
    val mode: ListeningMode? = null,
) {
    enum class Link {
        CONNECTED,
        CONNECTING,
        /** 耳机连着手机，但系统打不开控制通道：有电量就显示，没有就说明读不到 */
        LIMITED,
        OFF,
        /** 耳机连着手机，但 App 进程是被小组件叫起来的，还没去连：提示轻点连接 */
        IDLE,
    }

    /** 有没有任何一项电量可以显示 */
    val hasData: Boolean get() = system != null || left.level != null || right.level != null || case.level != null

    /** 纯电量小组件不用跟着模式重画，单独的模式小组件也不用跟着电量重画。 */
    fun changedFor(size: BatteryWidget.Size, old: WidgetContent): Boolean {
        if (link != old.link || pro != old.pro) return true
        if (size != BatteryWidget.Size.MINI && (modes != old.modes || (modes && mode != old.mode))) return true
        if (size.modeOnly) return false
        if (size == BatteryWidget.Size.WIDE && name != old.name) return true
        return left != old.left || right != old.right || case != old.case || system != old.system
    }
}

/** @param last 上次连上的耳机，断开后（包括进程重启后）名字和图标还按它显示 */
internal fun UiState.widgetContent(last: Prefs.LastDevice?): WidgetContent {
    val bat = aap.battery
    val left = Reading(bat?.left?.level ?: ble?.left, bat?.left?.charging ?: ble?.leftCharging ?: false)
    val right = Reading(bat?.right?.level ?: ble?.right, bat?.right?.charging ?: ble?.rightCharging ?: false)
    val case = Reading(bat?.case?.level ?: ble?.case, bat?.case?.charging ?: ble?.caseCharging ?: false)
    val link = when {
        // 兼容模式下耳机连着手机，有电量就照常显示，不写「未连接」
        limited -> WidgetContent.Link.LIMITED
        aap.connection is AapConnection.Connected -> WidgetContent.Link.CONNECTED
        aap.connection is AapConnection.Connecting -> WidgetContent.Link.CONNECTING
        else -> WidgetContent.Link.OFF
    }
    val model = aap.info?.modelNumber
    return WidgetContent(
        name = if (aap.info?.name == null && pairedDevice == null) last?.name ?: deviceName else deviceName,
        link = link,
        left = left, right = right, case = case,
        system = systemBattery.takeIf { left.level == null && right.level == null && case.level == null },
        pro = if (model != null) AirPodsModels.isPro(model) else last?.pro ?: false,
        modes = link == WidgetContent.Link.CONNECTED && AirPodsModels.supportsAnc(model),
        mode = aap.pendingMode?.mode ?: aap.reportedMode,
    )
}

internal data class ModePair(val first: ListeningMode, val second: ListeningMode) {
    val code get() = first.code * 256 + second.code
    fun target(current: ListeningMode?) = if (current == first) second else first
}

private val defaultPair = ModePair(ListeningMode.ANC, ListeningMode.TRANSPARENCY)

internal fun UiState.widgetPairs(): List<ModePair> {
    val model = aap.info?.modelNumber
    if (aap.connection !is AapConnection.Connected || limited || !AirPodsModels.supportsAnc(model)) return emptyList()
    // 型号未知时等耳机至少报过模式，不能仅凭蓝牙连接就发控制指令。
    if (AirPodsModels.nameOf(model) == null && aap.reportedMode == null) return emptyList()
    val modes = buildList {
        add(defaultPair.first)
        add(defaultPair.second)
        if (AirPodsModels.supportsAdaptive(model)) add(ListeningMode.ADAPTIVE)
        if (aap.controls[Aap.Ctl.ALLOW_OFF_OPTION] == 1) add(ListeningMode.OFF)
    }
    return modes.flatMapIndexed { i, first -> modes.drop(i + 1).map { ModePair(first, it) } }
}

internal fun List<ModePair>.selectedPair(code: Int) = firstOrNull { it.code == code } ?: firstOrNull()

/**
 * 桌面小组件：左耳、右耳、充电盒三个电量圆环。2×1 只有圆环；2×2 是田字格，右下一格没连上时写状态；
 * 4×2 是名字一行加三个大圆环。连上时不显示「已连接」（有电量就说明连着），没连上时才有一行状态。
 *
 * 连着并且耳机支持降噪时还能切换模式：2×2 右下角是可自选两个模式的切换键，4×2 换成带一排四个模式的布局，
 * 另有单独的「降噪模式」小组件：2×1（通透、自适应、降噪）和 3×1（再加「关闭」）。
 * 点按钮发广播给 [ModeTapReceiver]，由 App 去切，不在小组件里连耳机。
 *
 * 是普通的安卓小组件。布局沿用小米小部件规范里通用的部分（根布局用 @android:id/background、背景不透明、
 * 2×2 / 4×2 的标准尺寸），但不是「小米小部件」：那个要在小米应用商店上架并通过审核，
 * 没审核时 HyperOS 桌面会把带 miuiWidget 标记的小组件直接藏起来。
 *
 * 内容由 [com.yin.podsdroid.PodsRepository] 在状态变化时推过来（[watch]）；系统来要内容时
 * （[BatteryWidgetProvider.onUpdate]）按当前状态画一遍。小组件只负责显示，不会为了刷新去连耳机：
 * 从后台连上以后既起不来常驻通知，又会冒出一次「已连接」弹窗。
 */
object BatteryWidget {
    internal enum class Size(val layout: Int, val provider: Class<out BatteryWidgetProvider>) {
        MINI(R.layout.widget_mini, BatteryWidgetMini::class.java),
        SMALL(R.layout.widget_small, BatteryWidgetSmall::class.java),
        WIDE(R.layout.widget_wide, BatteryWidgetWide::class.java),
        /** 单独的「降噪模式」小组件（2×1），只有模式按钮，没有电量 */
        MODE(R.layout.widget_mode, ModeWidget::class.java),
        /** 「降噪模式」3×1：比 2×1 多一个「关闭」 */
        MODE_WIDE(R.layout.widget_mode_wide, ModeWidgetWide::class.java),
        ;

        /** 只有模式按钮、没有电量的「降噪模式」小组件 */
        val modeOnly: Boolean get() = this == MODE || this == MODE_WIDE
    }

    /**
     * 两种样式，在 App 的「桌面小组件」页里选。布局里写的是纯色，玻璃时由 [render] 换掉底板、底环和颜色。
     * 纯色跟着系统深浅色（values-night）；玻璃仿桌面文件夹，始终是深色半透明
     */
    internal enum class Style(
        val bg: Int, val track: Int, val dot: Int,
        val ink: Int, val ink2: Int, val ink3: Int, val on: Int, val warn: Int, val danger: Int,
        /** 选中的模式按钮：ink 底、onInk 图标，和 App 里「选中」的样子一样 */
        val onInk: Int,
    ) {
        SOLID(
            R.drawable.widget_bg, R.drawable.widget_ring_track, R.drawable.widget_dot,
            R.color.widget_ink, R.color.widget_ink2, R.color.widget_ink3, R.color.widget_on, R.color.widget_warn, R.color.widget_danger,
            R.color.widget_on_ink,
        ),
        GLASS(
            R.drawable.widget_bg_glass, R.drawable.widget_ring_track_glass, R.drawable.widget_dot_glass,
            R.color.widget_glass_ink, R.color.widget_glass_ink2, R.color.widget_glass_ink3,
            R.color.widget_glass_on, R.color.widget_glass_warn, R.color.widget_glass_danger,
            R.color.widget_glass_on_ink,
        ),
    }

    internal fun style(context: Context): Style = if (Prefs(context).widgetGlass()) Style.GLASS else Style.SOLID

    /**
     * 电量布局里用的是同一套 ID。@param label 圆环下面的「左耳 / 右耳 / 充电盒」，只有 4×2 有；
     * @param bolt 百分比后面的闪电，只有带模式的 4×2 有（那里圆环下面没有名字）
     */
    private class GaugeIds(val root: Int, val track: Int, val arc: Int, val icon: Int, val text: Int, val label: Int, val bolt: Int)

    private val LEFT = GaugeIds(R.id.gauge_left, R.id.gauge_left_track, R.id.gauge_left_arc, R.id.gauge_left_icon, R.id.gauge_left_text, R.id.gauge_left_label, R.id.gauge_left_bolt)
    private val RIGHT = GaugeIds(R.id.gauge_right, R.id.gauge_right_track, R.id.gauge_right_arc, R.id.gauge_right_icon, R.id.gauge_right_text, R.id.gauge_right_label, R.id.gauge_right_bolt)
    private val CASE = GaugeIds(R.id.gauge_case, R.id.gauge_case_track, R.id.gauge_case_arc, R.id.gauge_case_icon, R.id.gauge_case_text, R.id.gauge_case_label, R.id.gauge_case_bolt)

    /** 一个模式按钮：选中时才显示的底（pill）和图标。带模式的 4×2 和「降噪模式」小组件用同一套 ID */
    private class ModeIds(val mode: ListeningMode, val root: Int, val pill: Int, val icon: Int)

    private val MODE_BUTTONS = listOf(
        ModeIds(ListeningMode.OFF, R.id.mode_off, R.id.mode_off_pill, R.id.mode_off_icon),
        ModeIds(ListeningMode.TRANSPARENCY, R.id.mode_transparency, R.id.mode_transparency_pill, R.id.mode_transparency_icon),
        ModeIds(ListeningMode.ADAPTIVE, R.id.mode_adaptive, R.id.mode_adaptive_pill, R.id.mode_adaptive_icon),
        ModeIds(ListeningMode.ANC, R.id.mode_anc, R.id.mode_anc_pill, R.id.mode_anc_icon),
    )

    /** 「降噪模式」2×1 太窄，不放「关闭」；3×1 四个都有 */
    private val Size.modes: List<ListeningMode>
        get() = if (this == Size.MODE) listOf(ListeningMode.TRANSPARENCY, ListeningMode.ADAPTIVE, ListeningMode.ANC) else ListeningMode.entries

    private val ListeningMode.icon: Int
        get() = when (this) {
            ListeningMode.OFF -> R.drawable.ic_mode_off
            ListeningMode.TRANSPARENCY -> R.drawable.ic_mode_transparency
            ListeningMode.ADAPTIVE -> R.drawable.ic_mode_adaptive
            ListeningMode.ANC -> R.drawable.ic_mode_anc
        }

    internal const val ACTION_MODE = "com.yin.podsdroid.widget.MODE"
    /** 要切到的模式（[ListeningMode.code]）；0 是 2×2 的自选切换键 */
    private const val EXTRA_MODE = "mode"

    private val aapUuid: ParcelUuid = ParcelUuid.fromString(Aap.SERVICE_UUID)

    // 只记哪些尺寸还没放到桌面，不缓存实例 ID。系统新添小组件时由接收器清掉标记。
    private val absent = mutableSetOf<Size>()

    internal fun onWidgetAdded(size: Size) {
        absent.remove(size)
    }

    /** 状态变了就刷新桌面上的小组件；同时记下连着的这副耳机，断开后照样显示它的名字 */
    internal suspend fun watch(context: Context, state: StateFlow<UiState>, prefs: Prefs) {
        var previous: WidgetContent? = null
        state.map { it.widgetContent(prefs.lastDevice()) }.distinctUntilChanged().collect { c ->
            val info = state.value.aap.info
            if (c.link == WidgetContent.Link.CONNECTED && info?.name != null) prefs.saveLastDevice(Prefs.LastDevice(c.name, c.pro))
            updateAll(context, c, previous)
            previous = c
        }
    }

    /**
     * 模式小组件只给能切模式的机型：控制通道打不开的机型上把它们的接收器停用，
     * 桌面的小组件列表里就没有它们。这个系统版本后来连通过控制通道时再打开
     */
    internal fun setModeWidgetAvailable(context: Context, available: Boolean) {
        val pm = context.packageManager
        val target = if (available) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        for (size in Size.entries.filter { it.modeOnly }) {
            val component = ComponentName(context, size.provider)
            if (pm.getComponentEnabledSetting(component) == target) continue
            runCatching { pm.setComponentEnabledSetting(component, target, PackageManager.DONT_KILL_APP) }
        }
    }

    /** 样式、语言等变化时重新核对所有尺寸，按当前状态重画一遍 */
    fun refreshAll(context: Context) {
        absent.clear()
        updateAll(context, currentContent(context), null)
    }

    private fun updateAll(context: Context, content: WidgetContent, previous: WidgetContent?) {
        if (absent.size == Size.entries.size) return
        val mgr = AppWidgetManager.getInstance(context) ?: return
        for (size in Size.entries) {
            if (size in absent || (previous != null && !content.changedFor(size, previous))) continue
            val ids = mgr.getAppWidgetIds(ComponentName(context, size.provider))
            if (ids.isEmpty()) absent.add(size)
            else mgr.updateAppWidget(ids, render(context, size, content))
        }
    }

    /** App 进程里已经有耳机状态就用它；还没有（进程刚被小组件叫起来）时按未连接画，不为此去建连接 */
    internal fun currentContent(context: Context): WidgetContent {
        val app = context.applicationContext as PodsApp
        app.repoIfCreated?.let { return it.state.value.widgetContent(it.prefs.lastDevice()) }
        val idle = UiState().widgetContent(Prefs(app).lastDevice())
        return if (airPodsLinked(app)) idle.copy(link = WidgetContent.Link.IDLE) else idle
    }

    /** 系统里有没有一副已配对、此刻连着手机的 AirPods。判断方法和 PodsRepository 里挑耳机的一样 */
    @SuppressLint("MissingPermission")
    private fun airPodsLinked(context: Context): Boolean = runCatching {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return false
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return false
        if (!adapter.isEnabled) return false
        adapter.bondedDevices.orEmpty().any { d ->
            val airPods = d.uuids?.contains(aapUuid) == true || d.name?.contains("AirPods", ignoreCase = true) == true
            // BluetoothDevice.isConnected() 是隐藏 API
            airPods && d.javaClass.getMethod("isConnected").invoke(d) == true
        }
    }.getOrDefault(false)

    /** 没连上时的那行状态；连着并且有电量时为 null（有电量就说明连着，不用再写「已连接」） */
    private fun statusText(context: Context, c: WidgetContent): String? = when (c.link) {
        WidgetContent.Link.CONNECTED -> if (c.hasData) null else context.getString(R.string.reading_battery)
        WidgetContent.Link.CONNECTING -> context.getString(R.string.connecting_short)
        WidgetContent.Link.LIMITED -> if (c.hasData) null else context.getString(R.string.limited_no_battery)
        WidgetContent.Link.OFF -> context.getString(R.string.not_connected)
        WidgetContent.Link.IDLE -> context.getString(R.string.widget_tap_to_connect)
    }

    internal fun render(context: Context, size: Size, c: WidgetContent, style: Style = style(context)): RemoteViews =
        draw(inAppLanguage(context), size, c, style)

    /**
     * 小组件上的字按 App 自己的语言取。App 里单独选了语言（Android 13 起才有这个设置）时，
     * Application 的资源在打开过界面之后会退回系统语言，直接拿它取字，小组件上就成了系统语言
     */
    private fun inAppLanguage(context: Context): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return context
        val locales = context.getSystemService(LocaleManager::class.java)?.applicationLocales
        if (locales == null || locales.isEmpty) return context
        return context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocales(locales) })
    }

    private fun draw(context: Context, size: Size, c: WidgetContent, style: Style): RemoteViews {
        if (size.modeOnly) return renderModes(context, size, c, style)
        // 4×2 能切模式时换一套布局：圆环缩小、去掉圆环下面的名字，底下加一排模式。
        // 换布局而不是在一个布局里改尺寸：HyperOS 4 的桌面只认白名单里的操作，换布局一定会照做
        val wideModes = size == Size.WIDE && c.modes
        val v = RemoteViews(context.packageName, if (wideModes) R.layout.widget_wide_modes else size.layout)
        v.setInt(android.R.id.background, "setBackgroundResource", style.bg)
        val pro = c.pro
        val pair = if (pro) R.drawable.ic_pods_pro_pair else R.drawable.ic_pods_pair
        val status = statusText(context, c)
        when (size) {
            Size.MINI -> {
                // 2×1 没有名字，也没地方再放一行字：没有电量时整块换成「图标 + 状态」
                v.setViewVisibility(R.id.widget_gauges, if (c.hasData) View.VISIBLE else View.GONE)
                v.setViewVisibility(R.id.widget_status_box, if (c.hasData) View.GONE else View.VISIBLE)
                v.setImageViewResource(R.id.widget_status_icon, pair)
                v.setColorStateList(R.id.widget_status_icon, "setImageTintList", style.ink3)
                if (status != null) v.setTextViewText(R.id.widget_status, status)
            }
            Size.SMALL -> {
                // 右下那一格：连着、有电量、能切模式时是自选模式切换键；没连上时写一行状态；其余时候空着
                val toggle = status == null && c.modes
                v.setViewVisibility(R.id.widget_status, if (status != null) View.VISIBLE else View.GONE)
                if (status != null) v.setTextViewText(R.id.widget_status, status)
                v.setViewVisibility(R.id.mode_toggle, if (toggle) View.VISIBLE else View.GONE)
                if (toggle) drawToggle(context, v, c, style)
            }
            Size.WIDE -> {
                v.setTextViewText(R.id.widget_name, c.name)
                v.setColor(R.id.widget_name, "setTextColor", style.ink)
                v.setImageViewResource(R.id.widget_dot, style.dot)
                v.setViewVisibility(R.id.widget_status_box, if (status != null) View.VISIBLE else View.GONE)
                if (status != null) v.setTextViewText(R.id.widget_status, status)
                if (wideModes) drawModeButtons(context, v, c, style, ListeningMode.entries)
            }
            Size.MODE, Size.MODE_WIDE -> {} // 上面单独画
        }

        v.setColor(R.id.widget_status, "setTextColor", style.ink2)

        val g = Gauges(context, v, size, style, compact = wideModes)
        val system = c.system
        if (system != null) {
            // 只有系统记录的一个总电量：一个圆环，用一对耳机的图标。田字格里另外两格留空，不打乱格子
            g.draw(LEFT, Reading(system), pair, R.string.pods)
            val hidden = if (size == Size.SMALL) View.INVISIBLE else View.GONE
            v.setViewVisibility(RIGHT.root, hidden)
            v.setViewVisibility(CASE.root, hidden)
        } else {
            g.draw(LEFT, c.left, if (pro) R.drawable.ic_pod_pro_left else R.drawable.ic_pod_left, R.string.left)
            g.draw(RIGHT, c.right, if (pro) R.drawable.ic_pod_pro_right else R.drawable.ic_pod_right, R.string.right)
            g.draw(CASE, c.case, if (pro) R.drawable.ic_case_pro else R.drawable.ic_case, R.string.case_label)
        }
        v.setOnClickPendingIntent(android.R.id.background, openApp(context))
        return v
    }

    /**
     * 颜色都给资源 ID，由桌面按当前的深浅色解析，切换深色模式时不用重画。
     * @param compact 带模式的 4×2：圆环下面没有名字，充电的闪电跟在百分比后面
     */
    private class Gauges(val context: Context, val v: RemoteViews, val size: Size, val style: Style, val compact: Boolean) {
        /** @param label 4×2 圆环下面的名字；在充电时后面跟一个闪电 */
        fun draw(ids: GaugeIds, r: Reading, icon: Int, label: Int) {
            val level = r.level
            val charging = r.charging && level != null
            v.setViewVisibility(ids.root, View.VISIBLE)
            v.setImageViewResource(ids.track, style.track)
            v.setImageViewResource(ids.icon, icon)
            // 用着色（SRC_IN）而不是 setColorFilter：玻璃样式的灰色是半透明的，滤镜会和图标原色混在一起
            v.setColorStateList(ids.icon, "setImageTintList", if (level != null) style.ink else style.ink3)
            if (compact) {
                v.setViewVisibility(ids.bolt, if (charging) View.VISIBLE else View.GONE)
                // 圆环下面没写名字，读屏时念「左耳 · 85% · 充电中」
                v.setContentDescription(
                    ids.root,
                    listOfNotNull(context.getString(label), level?.let { "$it%" }, context.getString(R.string.charging).takeIf { charging })
                        .joinToString(" · "),
                )
            } else if (size == Size.WIDE) {
                v.setColor(ids.label, "setTextColor", style.ink2)
                v.setTextViewText(ids.label, context.getString(label))
                v.setTextViewCompoundDrawablesRelative(ids.label, 0, 0, if (charging) R.drawable.ic_bolt else 0, 0)
                // 读屏时仍然念出「充电中」
                v.setContentDescription(
                    ids.label,
                    listOfNotNull(context.getString(label), context.getString(R.string.charging).takeIf { charging }).joinToString(" · "),
                )
            }
            if (level == null) {
                v.setViewVisibility(ids.arc, View.INVISIBLE)
                v.setTextViewText(ids.text, "—")
                v.setColor(ids.text, "setTextColor", style.ink3)
                return
            }
            val low = levelColor(style, level, r.charging)
            // 每个电量一张画好的弧，只发「换图」。HyperOS 4 的桌面自己重画小组件：
            // 位图会停在旧电量上，setImageLevel 不在它的白名单里。0% 时什么都不画
            if (level > 0) {
                v.setViewVisibility(ids.arc, View.VISIBLE)
                v.setImageViewResource(ids.arc, arc(context, level))
            } else {
                v.setViewVisibility(ids.arc, View.INVISIBLE)
            }
            v.setColor(ids.arc, "setColorFilter", low ?: style.on)
            v.setTextViewText(ids.text, "$level%")
            v.setColor(ids.text, "setTextColor", low ?: style.ink)
        }
    }

    /** 和 App 里的电量圆环同一套规则：20% 及以下橙色，10% 及以下红色，充电时不算低 */
    private fun levelColor(style: Style, level: Int, charging: Boolean): Int? = when {
        charging -> null
        level <= 10 -> style.danger
        level <= 20 -> style.warn
        else -> null
    }

    /** 1%–100% 对应的那张电量弧，编译时生成（app/build.gradle.kts 里的 WidgetArcsTask），颜色由 setColorFilter 套上去 */
    private fun arc(context: Context, level: Int): Int =
        context.resources.obtainTypedArray(R.array.widget_arcs).use { it.getResourceId(level.coerceIn(1, 100) - 1, 0) }

    /** 2×2 右下角的切换键：ink 色的圆底 + 当前模式的图标，下面写模式名。点一下在选定的两个模式间切换 */
    private fun drawToggle(context: Context, v: RemoteViews, c: WidgetContent, style: Style) {
        val mode = c.mode
        val name = mode?.let { context.getString(it.labelRes) } ?: "—"
        v.setColorStateList(R.id.mode_toggle_pill, "setImageTintList", style.ink)
        v.setViewVisibility(R.id.mode_toggle_icon, if (mode != null) View.VISIBLE else View.INVISIBLE)
        if (mode != null) v.setImageViewResource(R.id.mode_toggle_icon, mode.icon)
        v.setColorStateList(R.id.mode_toggle_icon, "setImageTintList", style.onInk)
        v.setTextViewText(R.id.mode_toggle_text, name)
        v.setColor(R.id.mode_toggle_text, "setTextColor", style.ink)
        // 这一格约 69dp 宽，英文的 Transparency 13sp 放不下
        v.setTextViewTextSize(R.id.mode_toggle_text, TypedValue.COMPLEX_UNIT_SP, fitSp(context, name, 13f, 64f))
        v.setContentDescription(R.id.mode_toggle, "${context.getString(R.string.widget_mode_label)} · $name")
        v.setOnClickPendingIntent(R.id.mode_toggle, modeIntent(context, null))
    }

    /** 一排模式按钮：当前的那个显示 ink 底（App 里「选中」的样子），点哪个切到哪个 */
    private fun drawModeButtons(context: Context, v: RemoteViews, c: WidgetContent, style: Style, modes: List<ListeningMode>) {
        for (b in MODE_BUTTONS) {
            if (b.mode !in modes) continue
            val on = b.mode == c.mode
            v.setViewVisibility(b.pill, if (on) View.VISIBLE else View.INVISIBLE)
            v.setColorStateList(b.pill, "setImageTintList", style.ink)
            v.setColorStateList(b.icon, "setImageTintList", if (on) style.onInk else style.ink2)
            v.setContentDescription(b.root, context.getString(b.mode.labelRes))
            v.setOnClickPendingIntent(b.root, modeIntent(context, b.mode))
        }
    }

    /**
     * 「降噪模式」小组件：上面一行当前模式的名字，下面一排模式按钮（2×1 通透、自适应、降噪，3×1 再加「关闭」）。
     * 切不了时整块换成「图标 + 一行状态」，和 2×1 电量小组件没连上时一个样子；点状态打开 App
     */
    private fun renderModes(context: Context, size: Size, c: WidgetContent, style: Style): RemoteViews {
        val v = RemoteViews(context.packageName, size.layout)
        v.setInt(android.R.id.background, "setBackgroundResource", style.bg)
        val status = when (c.link) {
            WidgetContent.Link.CONNECTED -> if (c.modes) null else context.getString(R.string.widget_mode_unsupported)
            WidgetContent.Link.CONNECTING -> context.getString(R.string.connecting_short)
            WidgetContent.Link.LIMITED -> context.getString(R.string.limited_title)
            WidgetContent.Link.OFF -> context.getString(R.string.not_connected)
            WidgetContent.Link.IDLE -> context.getString(R.string.widget_tap_to_connect)
        }
        v.setViewVisibility(R.id.widget_modes_box, if (status == null) View.VISIBLE else View.GONE)
        v.setViewVisibility(R.id.widget_status_box, if (status == null) View.GONE else View.VISIBLE)
        if (status != null) {
            v.setImageViewResource(R.id.widget_status_icon, if (c.pro) R.drawable.ic_pods_pro_pair else R.drawable.ic_pods_pair)
            v.setColorStateList(R.id.widget_status_icon, "setImageTintList", style.ink3)
            v.setTextViewText(R.id.widget_status, status)
            v.setColor(R.id.widget_status, "setTextColor", style.ink2)
        } else {
            // 切到了「关闭」：名字写「关闭」。3×1 上「关闭」那个选中；2×1 没有这个按钮，三个都不选中
            v.setTextViewText(R.id.widget_mode_name, context.getString(c.mode?.labelRes ?: R.string.widget_mode_label))
            v.setColor(R.id.widget_mode_name, "setTextColor", style.ink)
            drawModeButtons(context, v, c, style, size.modes)
        }
        v.setOnClickPendingIntent(android.R.id.background, openApp(context))
        return v
    }

    /** 字太长时缩小字号，直到放得下。HyperOS 4 的桌面自己重画小组件，不一定认 TextView 的 autoSize，所以自己量 */
    private fun fitSp(context: Context, text: String, sp: Float, maxDp: Float): Float {
        val dm = context.resources.displayMetrics
        val paint = Paint().apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)
            typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        }
        val max = maxDp * dm.density
        val width = paint.measureText(text)
        return if (width <= max) sp else floor(sp * max / width * 2) / 2
    }

    /** @param mode null 是 2×2 的自选切换键：点的时候再按当前模式决定切到哪个 */
    private fun modeIntent(context: Context, mode: ListeningMode?): PendingIntent {
        val code = mode?.code ?: 0
        return PendingIntent.getBroadcast(
            // 每个模式一个 requestCode：只差 extra 的 PendingIntent 会被系统当成同一个
            context, 100 + code,
            Intent(context, ModeTapReceiver::class.java).setAction(ACTION_MODE).putExtra(EXTRA_MODE, code),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * 小组件上点了模式按钮。App 进程刚被叫起来、或者已经切不了（小组件停在旧画面上）时，
     * 只把小组件刷新成真实状态：不在这里连耳机，后台广播也打不开 App 界面
     */
    internal fun onModeTap(context: Context, intent: Intent) {
        val repo = (context.applicationContext as PodsApp).repoIfCreated
        val state = repo?.state?.value ?: return refreshAll(context)
        val c = state.widgetContent(null)
        if (!c.modes) return refreshAll(context)
        val connection = state.aap.connection as? AapConnection.Connected ?: return
        val code = intent.getIntExtra(EXTRA_MODE, -1)
        val target = if (code == 0) {
            val pair = state.widgetPairs().selectedPair(repo.prefs.widgetPair(connection.address)) ?: return refreshAll(context)
            pair.target(c.mode)
        } else ListeningMode.of(code) ?: return
        repo.widgetModeTap(target, connection)
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        // 和通知的 PendingIntent 分开（通知用的 requestCode 是 0）
        context, 1,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** 每种尺寸一个接收器 */
abstract class BatteryWidgetProvider internal constructor(private val size: BatteryWidget.Size) : AppWidgetProvider() {
    override fun onEnabled(context: Context) = BatteryWidget.onWidgetAdded(size)

    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        BatteryWidget.onWidgetAdded(size)
        mgr.updateAppWidget(ids, BatteryWidget.render(context, size, BatteryWidget.currentContent(context)))
    }

    override fun onAppWidgetOptionsChanged(context: Context, mgr: AppWidgetManager, id: Int, options: Bundle) {
        BatteryWidget.onWidgetAdded(size)
        // 桌面换了网格或者用户拖了大小：重画一遍
        mgr.updateAppWidget(id, BatteryWidget.render(context, size, BatteryWidget.currentContent(context)))
    }

}

class BatteryWidgetMini : BatteryWidgetProvider(BatteryWidget.Size.MINI)

class BatteryWidgetSmall : BatteryWidgetProvider(BatteryWidget.Size.SMALL)

class BatteryWidgetWide : BatteryWidgetProvider(BatteryWidget.Size.WIDE)

/** 「降噪模式」小组件 2×1 */
class ModeWidget : BatteryWidgetProvider(BatteryWidget.Size.MODE)

/** 「降噪模式」小组件 3×1 */
class ModeWidgetWide : BatteryWidgetProvider(BatteryWidget.Size.MODE_WIDE)

/**
 * 小组件上的模式按钮都发广播给它。单独一个不导出的接收器：小组件的接收器要导出给系统，
 * 别的 App 就也能发广播进来，不能让它们借此切耳机的模式
 */
class ModeTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == BatteryWidget.ACTION_MODE) BatteryWidget.onModeTap(context, intent)
    }
}

/**
 * 桌面放好了 App 请求添加的小组件。有的桌面（如小米 10 的 HyperOS 1）直接放上去，不跳回桌面，
 * 用户看不出加没加上会一直点：这里弹一句提示
 */
class WidgetPinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Toast.makeText(context, R.string.widget_added, Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** 交给 requestPinAppWidget 的成功回调；桌面会往里面塞小组件编号，所以要可变 */
        fun callback(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, WidgetPinnedReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
    }
}
