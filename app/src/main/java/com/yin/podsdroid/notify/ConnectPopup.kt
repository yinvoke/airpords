package com.yin.podsdroid.notify

import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.yin.podsdroid.R
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.ui.levelColor
import kotlinx.coroutines.delay

import androidx.compose.runtime.setValue
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import android.view.ViewTreeObserver
import com.yin.podsdroid.ui.PairIcon
import com.yin.podsdroid.ui.LocalPalette
import com.yin.podsdroid.text
import com.yin.podsdroid.levels
import com.yin.podsdroid.deviceName
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.UiState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.background
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.yin.podsdroid.MainActivity
import com.yin.podsdroid.repo
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.ui.Ds
import com.yin.podsdroid.ui.Header
import com.yin.podsdroid.ui.Panel
import com.yin.podsdroid.ui.PodsTheme
import com.yin.podsdroid.ui.Stage

/**
 * 耳机连上时从屏幕顶部滑出来的一条轻弹窗（名字 + 三个电量圆环），电量读到后圆环转起来，几秒后自己收起；
 * 轻点进入 App，往上划提前收起。耳机一连上手机就弹，不等控制通道，所以刚出来时电量可能还是空的。
 * 画在别的 App 上面，所以需要「悬浮窗」权限；没有权限时由调用方改发通知。
 * 所有方法都要在主线程调用。
 */
object ConnectPopup {
    /** 电量显示出来后再停留多久 */
    private const val READY_MS = 3500L
    /** 一直读不到电量时，最多显示多久 */
    private const val MAX_MS = 9000L
    private const val ANIM_MS = 240

    private val handler = Handler(Looper.getMainLooper())
    private var current: Shown? = null

    private class Shown(val view: View, val owner: Owner, val visible: MutableTransitionState<Boolean>)

    fun canShow(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun show(context: Context, log: (String) -> Unit): Event {
        val app = context.applicationContext
        if (!canShow(app)) return Event.POPUP_DENIED
        // 息屏或锁屏时卡片看不到，交给通知（会显示在锁屏上）
        val locked = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (locked || !app.getSystemService(PowerManager::class.java).isInteractive) return Event.POPUP_INACTIVE
        dismissNow(app)

        // 悬浮窗拿不到系统栏的边距，自己读状态栏高度，让弹窗从状态栏下面出来
        val barId = app.resources.getIdentifier("status_bar_height", "dimen", "android")
        val topInset = if (barId != 0) app.resources.getDimensionPixelSize(barId) else 0
        val owner = Owner()
        val visible = MutableTransitionState(false).apply { targetState = true }
        val initialContent = app.repo.state.value.popupContent()
        val view = ComposeView(app).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                // 卡片显示期间电量变了会跟着刷新。只挑出弹窗用得到的几项：
                // 连接过程中别的状态（各项设置、设备信息……）会连着变几十次，那些不该打断弹窗的动画
                val content by remember { app.repo.state.map { it.popupContent() }.distinctUntilChanged() }
                    .collectAsState(initialContent)
                val themeMode by remember { app.repo.prefs.settings.map { it.themeMode }.distinctUntilChanged() }
                    .collectAsState(app.repo.prefs.settings.value.themeMode)
                PodsTheme(themeMode = themeMode, fillBackground = false) {
                    // 收起动画放完后再把窗口拿掉
                    LaunchedEffect(visible.isIdle, visible.currentState) {
                        if (visible.isIdle && !visible.currentState) dismissNow(app)
                    }
                    AnimatedVisibility(
                        visibleState = visible,
                        // 带一点回弹地落下来
                        enter = slideInVertically(spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)) { -it } +
                            scaleIn(spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.9f) +
                            fadeIn(tween(ANIM_MS)),
                        exit = slideOutVertically(tween(ANIM_MS)) { -it } + fadeOut(tween(ANIM_MS)),
                    ) {
                        Banner(content, topInset) {
                            dismiss()
                            app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // 不抢焦点、卡片以外的触摸照常交给下面的 App
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP }

        return try {
            owner.start()
            app.getSystemService(WindowManager::class.java).addView(view, params)
            current = Shown(view, owner, visible)
            handler.postDelayed(::dismiss, MAX_MS)
            Event.POPUP_SHOWN
        } catch (e: Exception) {
            owner.stop()
            log("弹窗显示失败: $e")
            Event.POPUP_FAILED
        }
    }

    /** 弹窗上显示的全部内容 */
    private data class Content(
        val name: String,
        val left: Int?,
        val right: Int?,
        val case: Int?,
        val leftCharging: Boolean,
        val rightCharging: Boolean,
        val caseCharging: Boolean,
        /** 三项电量都没有时，用系统记录的总电量顶上 */
        val sys: Int?,
        val ready: Boolean,
        /** 控制通道已经接通。电量可能还没到，但不能再写「正在连接」 */
        val linked: Boolean,
        val pro: Boolean,
    )

    private fun UiState.popupContent(): Content {
        val bat = aap.battery
        val left = bat?.left?.level ?: ble?.left
        val right = bat?.right?.level ?: ble?.right
        val case = bat?.case?.level ?: ble?.case
        val sys = systemBattery.takeIf { left == null && right == null && case == null }
        val linked = aap.connection is AapConnection.Connected || limited
        return Content(
            name = deviceName,
            left = left, right = right, case = case,
            leftCharging = bat?.left?.charging ?: false,
            rightCharging = bat?.right?.charging ?: false,
            caseCharging = bat?.case?.charging ?: false,
            sys = sys,
            ready = left != null || right != null || case != null || (linked && sys != null),
            linked = linked,
            pro = AirPodsModels.isPro(aap.info?.modelNumber),
        )
    }

    /** 胶囊最宽多少：竖屏手机都到不了，横屏、折叠屏、平板上不再拉满整个屏幕 */
    private val MaxWidth = 420.dp

    /** 贴边的一圈淡阴影：把胶囊的上沿也勾出来 */
    private val EdgeShadow = Shadow(radius = 6.dp, color = Color.Black.copy(alpha = 0.08f), offset = DpOffset(0.dp, 1.dp))
    /** 大而柔、往下沉的阴影 */
    private val DropShadow = Shadow(radius = 22.dp, color = Color.Black.copy(alpha = 0.12f), spread = (-4).dp, offset = DpOffset(0.dp, 8.dp))

    private val GaugeText = Ds.Foot.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum", fontSize = 11.sp, lineHeight = 14.sp)

    /** 弹窗本身：一条胶囊形的横条 */
    @Composable
    private fun Banner(c: Content, topInsetPx: Int, onClick: () -> Unit) {
        val p = LocalPalette.current
        // 有的系统已经把悬浮窗放在状态栏下面了，有的从屏幕最顶上算起：
        // 看窗口实际在屏幕上的位置，只补还差的那一段，让横条正好贴在状态栏下面
        // 横向同理：横屏时窗口可能让开挖孔或导航栏，比屏幕窄、也不居中，胶囊按屏幕中线摆
        val view = LocalView.current
        var windowX by remember { mutableIntStateOf(0) }
        var windowY by remember { mutableIntStateOf(0) }
        var screenWidth by remember { mutableIntStateOf(0) }
        DisposableEffect(view) {
            val xy = IntArray(2)
            val wm = view.context.getSystemService(WindowManager::class.java)
            val listener = ViewTreeObserver.OnGlobalLayoutListener {
                view.getLocationOnScreen(xy)
                windowX = xy[0]
                windowY = xy[1]
                screenWidth = wm.maximumWindowMetrics.bounds.width()
            }
            view.viewTreeObserver.addOnGlobalLayoutListener(listener)
            onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
        }
        val top = with(LocalDensity.current) { (topInsetPx - windowY).coerceAtLeast(0).toDp() }
        val ready = c.ready
        val sys = c.sys
        val pro = c.pro
        // 电量出来后再停几秒就收起
        LaunchedEffect(ready) {
            if (ready) {
                delay(READY_MS)
                dismiss()
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                // 左右留一些，不要占满整个屏幕宽。上下留出阴影淡出的地方：
                // 窗口外面画不了，阴影散到窗口边上会被切出一道硬边
                .padding(start = Ds.s6, end = Ds.s6, top = top + Ds.s3, bottom = Ds.s8)
                // 屏幕宽的时候不超过 MaxWidth，对准屏幕中线；摆不下就贴着窗口边
                .layout { measurable, constraints ->
                    val card = measurable.measure(constraints.copy(minWidth = 0))
                    val free = (constraints.maxWidth - card.width).coerceAtLeast(0)
                    val margin = Ds.s6.roundToPx()
                    val x = if (screenWidth == 0) free / 2 else (screenWidth / 2 - windowX - margin - card.width / 2).coerceIn(0, free)
                    layout(constraints.maxWidth, card.height) { card.place(x, 0) }
                }
                .widthIn(max = MaxWidth)
                .fillMaxWidth()
                // 两头整圆的胶囊形
                .dropShadow(Ds.FullShape, DropShadow)
                .dropShadow(Ds.FullShape, EdgeShadow)
                .clip(Ds.FullShape)
                .background(p.surface)
                .pointerInput(Unit) {
                    // 往上划：提前收起
                    var total = 0f
                    detectVerticalDragGestures(onDragStart = { total = 0f }) { _, dy ->
                        total += dy
                        if (total < -24.dp.toPx()) dismiss()
                    }
                }
                .clickable(onClick = onClick)
                // 内边距让最右边的圆环和胶囊右端的半圆大致同心，斜上方不会贴着边
                .padding(horizontal = Ds.s6, vertical = Ds.s4),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(c.name, style = Ds.Title, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(Ds.s1))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(ready)
                    Spacer(Modifier.width(Ds.s2))
                    Text(if (ready || c.linked) stringResource(R.string.connected) else stringResource(R.string.connecting), style = Ds.Label, color = p.ink2, maxLines = 1)
                }
            }
            Spacer(Modifier.width(Ds.s3))
            Row(horizontalArrangement = Arrangement.spacedBy(Ds.s3)) {
                if (sys != null) {
                    Gauge(sys, false, if (pro) R.drawable.ic_pods_pro_pair else R.drawable.ic_pods_pair, 0)
                } else {
                    Gauge(c.left, c.leftCharging, if (pro) R.drawable.ic_pod_pro_left else R.drawable.ic_pod_left, 0)
                    Gauge(c.right, c.rightCharging, if (pro) R.drawable.ic_pod_pro_right else R.drawable.ic_pod_right, 1)
                    Gauge(c.case, c.caseCharging, if (pro) R.drawable.ic_case_pro else R.drawable.ic_case, 2)
                }
            }
        }
    }

    /** 状态点：还在读电量时一明一暗。读到以后就不再跑这个动画，否则弹窗在屏幕上的几秒里每一帧都要重画 */
    @Composable
    private fun StatusDot(ready: Boolean) {
        val p = LocalPalette.current
        if (ready) {
            Box(Modifier.size(Ds.Dot).background(p.on, Ds.FullShape))
        } else {
            val pulse = rememberInfiniteTransition(label = "pulse").animateFloat(
                1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha",
            )
            Box(Modifier.size(Ds.Dot).graphicsLayer { alpha = pulse.value }.background(p.on, Ds.FullShape))
        }
    }

    /** 小号电量圆环：读到电量时从 0 转到实际值，下面的数字跟着涨；三个环依次错开一点 */
    @Composable
    private fun Gauge(level: Int?, charging: Boolean, icon: Int, index: Int) {
        val p = LocalPalette.current
        // 第一帧从 0 开始，这样预览（电量早就有了）时也有动画
        var target by remember { mutableIntStateOf(0) }
        LaunchedEffect(level) { target = level ?: 0 }
        // 动画的值只在画圆环时和下面的数字里读，所以转的过程中每一帧只重画圆环，不用把整个 Gauge 重组一遍
        val shown = animateFloatAsState(
            target.toFloat(), tween(800, delayMillis = 150 + index * 110, easing = FastOutSlowInEasing), label = "level",
        )
        val color = levelColor(level, charging) ?: p.on
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val w = 4.dp.toPx()
                    val v = shown.value
                    val inset = Offset(w / 2, w / 2)
                    val arc = Size(size.width - w, size.height - w)
                    drawArc(p.track, 0f, 360f, false, inset, arc, style = Stroke(w))
                    if (v > 0.5f) drawArc(color, -90f, 3.6f * v, false, inset, arc, style = Stroke(w, cap = StrokeCap.Round))
                }
                Image(painterResource(icon), null, Modifier.size(25.dp), colorFilter = ColorFilter.tint(if (level != null) p.ink else p.ink3))
            }
            Spacer(Modifier.height(Ds.s1))
            GaugeLabel(level != null, shown)
        }
    }

    /** 圆环下面的数字：只在整数变了的时候重组 */
    @Composable
    private fun GaugeLabel(known: Boolean, shown: State<Float>) {
        val p = LocalPalette.current
        val percent by remember(shown) { derivedStateOf { shown.value.toInt() } }
        Text(if (known) "$percent%" else "—", style = GaugeText, color = if (known) p.ink else p.ink3)
    }

    /** 收起（带动画） */
    fun dismiss() {
        handler.removeCallbacksAndMessages(null)
        current?.visible?.targetState = false
    }

    private fun dismissNow(context: Context) {
        handler.removeCallbacksAndMessages(null)
        val shown = current ?: return
        current = null
        runCatching { context.getSystemService(WindowManager::class.java).removeViewImmediate(shown.view) }
        shown.owner.stop()
    }

    /** ComposeView 不在 Activity 里时，需要自己提供生命周期 */
    private class Owner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val controller = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

        fun start() {
            controller.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}
