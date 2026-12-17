package com.yin.podsdroid.widget

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.ParcelUuid
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.yin.podsdroid.MainActivity
import com.yin.podsdroid.PodsApp
import com.yin.podsdroid.Prefs
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.deviceName
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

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
    )
}

/**
 * 桌面小组件：左耳、右耳、充电盒三个电量圆环。2×1 只有圆环；2×2 是田字格，右下一格空着（没连上时写状态）；
 * 4×2 是名字一行加三个大圆环。连上时不显示「已连接」（有电量就说明连着），没连上时才有一行状态。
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
    /** @param ringDp 圆环的边长，和布局里的一致 */
    internal enum class Size(val layout: Int, val ringDp: Int, val provider: Class<out BatteryWidgetProvider>) {
        MINI(R.layout.widget_mini, 40, BatteryWidgetMini::class.java),
        SMALL(R.layout.widget_small, 54, BatteryWidgetSmall::class.java),
        WIDE(R.layout.widget_wide, 64, BatteryWidgetWide::class.java),
    }

    /**
     * 两种样式，在 App 的「桌面小组件」页里选。布局里写的是纯色，玻璃时由 [render] 换掉底板、底环和颜色。
     * 纯色跟着系统深浅色（values-night）；玻璃仿桌面文件夹，始终是深色半透明
     */
    internal enum class Style(
        val bg: Int, val track: Int, val dot: Int,
        val ink: Int, val ink2: Int, val ink3: Int, val on: Int, val warn: Int, val danger: Int,
    ) {
        SOLID(
            R.drawable.widget_bg, R.drawable.widget_ring_track, R.drawable.widget_dot,
            R.color.widget_ink, R.color.widget_ink2, R.color.widget_ink3, R.color.widget_on, R.color.widget_warn, R.color.widget_danger,
        ),
        GLASS(
            R.drawable.widget_bg_glass, R.drawable.widget_ring_track_glass, R.drawable.widget_dot_glass,
            R.color.widget_glass_ink, R.color.widget_glass_ink2, R.color.widget_glass_ink3,
            R.color.widget_glass_on, R.color.widget_glass_warn, R.color.widget_glass_danger,
        ),
    }

    internal fun style(context: Context): Style = if (Prefs(context).widgetGlass()) Style.GLASS else Style.SOLID

    /** 三种尺寸的布局里用的是同一套 ID。@param label 圆环下面的「左耳 / 右耳 / 充电盒」，只有 4×2 有 */
    private class GaugeIds(val root: Int, val track: Int, val arc: Int, val icon: Int, val text: Int, val label: Int)

    private val LEFT = GaugeIds(R.id.gauge_left, R.id.gauge_left_track, R.id.gauge_left_arc, R.id.gauge_left_icon, R.id.gauge_left_text, R.id.gauge_left_label)
    private val RIGHT = GaugeIds(R.id.gauge_right, R.id.gauge_right_track, R.id.gauge_right_arc, R.id.gauge_right_icon, R.id.gauge_right_text, R.id.gauge_right_label)
    private val CASE = GaugeIds(R.id.gauge_case, R.id.gauge_case_track, R.id.gauge_case_arc, R.id.gauge_case_icon, R.id.gauge_case_text, R.id.gauge_case_label)

    private val aapUuid: ParcelUuid = ParcelUuid.fromString(Aap.SERVICE_UUID)

    /** 状态变了就刷新桌面上的小组件；同时记下连着的这副耳机，断开后照样显示它的名字 */
    internal suspend fun watch(context: Context, state: StateFlow<UiState>, prefs: Prefs) {
        state.map { it.widgetContent(prefs.lastDevice()) }.distinctUntilChanged().collect { c ->
            val info = state.value.aap.info
            if (c.link == WidgetContent.Link.CONNECTED && info?.name != null) prefs.saveLastDevice(Prefs.LastDevice(c.name, c.pro))
            updateAll(context, c)
        }
    }

    /** 按当前状态把桌面上的小组件全部重画一遍 */
    fun refreshAll(context: Context) = updateAll(context, currentContent(context))

    private fun updateAll(context: Context, content: WidgetContent) {
        val mgr = AppWidgetManager.getInstance(context) ?: return
        for (size in Size.entries) {
            val ids = mgr.getAppWidgetIds(ComponentName(context, size.provider))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, render(context, size, content))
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

    internal fun render(context: Context, size: Size, c: WidgetContent, style: Style = style(context)): RemoteViews {
        val v = RemoteViews(context.packageName, size.layout)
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
                // 右下那一格空着，只在没连上时写一行状态
                v.setViewVisibility(R.id.widget_status, if (status != null) View.VISIBLE else View.GONE)
                if (status != null) v.setTextViewText(R.id.widget_status, status)
            }
            Size.WIDE -> {
                v.setTextViewText(R.id.widget_name, c.name)
                v.setColor(R.id.widget_name, "setTextColor", style.ink)
                v.setImageViewResource(R.id.widget_dot, style.dot)
                v.setViewVisibility(R.id.widget_status_box, if (status != null) View.VISIBLE else View.GONE)
                if (status != null) v.setTextViewText(R.id.widget_status, status)
            }
        }

        v.setColor(R.id.widget_status, "setTextColor", style.ink2)

        val g = Gauges(context, v, size, style)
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

    /** 颜色都给资源 ID，由桌面按当前的深浅色解析，切换深色模式时不用重画 */
    private class Gauges(val context: Context, val v: RemoteViews, val size: Size, val style: Style) {
        private val ringPx = (size.ringDp * context.resources.displayMetrics.density).toInt()

        /** @param label 4×2 圆环下面的名字；在充电时后面跟一个闪电 */
        fun draw(ids: GaugeIds, r: Reading, icon: Int, label: Int) {
            val level = r.level
            v.setViewVisibility(ids.root, View.VISIBLE)
            v.setImageViewResource(ids.track, style.track)
            v.setImageViewResource(ids.icon, icon)
            // 用着色（SRC_IN）而不是 setColorFilter：玻璃样式的灰色是半透明的，滤镜会和图标原色混在一起
            v.setColorStateList(ids.icon, "setImageTintList", if (level != null) style.ink else style.ink3)
            if (size == Size.WIDE) {
                v.setColor(ids.label, "setTextColor", style.ink2)
                val charging = r.charging && level != null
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
            v.setViewVisibility(ids.arc, View.VISIBLE)
            v.setImageViewBitmap(ids.arc, arc(level, ringPx))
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

    /**
     * 电量那一段圆弧（圆头）。RemoteViews 里不能自己画，只好画成位图。
     * 只存透明度（ALPHA_8），颜色由 setColorFilter 套上去，体积只有彩色位图的四分之一。
     * 粗细和底环 widget_ring_track 一致：边长的 1/11。
     */
    private fun arc(level: Int, px: Int): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ALPHA_8)
        if (level <= 0) return bmp
        val stroke = px / 11f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
        }
        val inset = stroke / 2
        Canvas(bmp).drawArc(inset, inset, px - inset, px - inset, -90f, 3.6f * level.coerceAtMost(100), false, paint)
        return bmp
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
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        mgr.updateAppWidget(ids, BatteryWidget.render(context, size, BatteryWidget.currentContent(context)))
    }

    override fun onAppWidgetOptionsChanged(context: Context, mgr: AppWidgetManager, id: Int, options: Bundle) {
        // 桌面换了网格或者用户拖了大小：重画一遍
        mgr.updateAppWidget(id, BatteryWidget.render(context, size, BatteryWidget.currentContent(context)))
    }
}

class BatteryWidgetMini : BatteryWidgetProvider(BatteryWidget.Size.MINI)

class BatteryWidgetSmall : BatteryWidgetProvider(BatteryWidget.Size.SMALL)

class BatteryWidgetWide : BatteryWidgetProvider(BatteryWidget.Size.WIDE)
