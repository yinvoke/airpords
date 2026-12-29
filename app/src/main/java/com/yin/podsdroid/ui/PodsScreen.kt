package com.yin.podsdroid.ui

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import androidx.annotation.StringRes
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import android.provider.Settings
import android.content.Intent
import com.yin.podsdroid.notify.ConnectPopup
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import android.os.SystemClock
import com.yin.podsdroid.HomeItem
import com.yin.podsdroid.HomeLayout
import com.yin.podsdroid.LastPlace
import com.yin.podsdroid.ThemeMode
import com.yin.podsdroid.R
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yin.podsdroid.UiState
import com.yin.podsdroid.supportsPosture
import com.yin.podsdroid.UsageSnapshot
import com.yin.podsdroid.levels
import com.yin.podsdroid.feedback.ConnectAction
import com.yin.podsdroid.feedback.DiagnosticSnapshot
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.aap.PodPlacement
import com.yin.podsdroid.react.CallControl
import com.yin.podsdroid.react.HeadLive
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase

/** 耳机报的降噪模式要保持这么久不变才显示，过滤放回充电盒时的来回跳变 */
private const val MODE_SETTLE_MS = 1000L

/** 主页名称后面那个图标占的边长 */
private val HeaderMark = 18.dp

private enum class Page { Main, Find, Audio, Gestures, Head, Equalizer, Background, Battery, About, Faq, Widgets, Support, Version, HomeCustom, Usage, Posture, BatteryHealth, Logs, Feedback }

/** 界面能发出的全部操作 */
class PodsActions(
    val reconnect: (ConnectAction) -> Unit,
    val listeningMode: (shown: ListeningMode?, target: ListeningMode, pending: ListeningMode?) -> Unit,
    val modeShown: (ListeningMode) -> Unit,
    val ignoredModeTap: (ListeningMode, Boolean) -> Unit,
    val control: (Int, Int, Int) -> Unit,
    /** 均衡器：低 / 中 / 高频 0..100 */
    val eq: (Int, Int, Int) -> Unit,
    val rename: (String) -> Unit,
    /** 开始 / 停止播放查找提示音；返回 false 表示没法播放 */
    val find: (Boolean) -> Boolean,
    /** 开始 / 停止让充电盒响铃，进展看 [UiState.caseRing] */
    val ringCase: (Boolean) -> Unit,
    /** 「查找」页打开 / 离开：提前连好充电盒 */
    val prepareCase: (Boolean) -> Unit,
    /** 耳机断开时要不要记下位置 */
    val recordPlace: (Boolean) -> Unit,
    /** 给记下的位置查地名 */
    val resolvePlaceName: () -> Unit,
    val clearLogs: () -> Unit,
    val feedbackSnapshot: () -> DiagnosticSnapshot,
    val batteryNotification: (Boolean) -> Unit,
    val connectPopup: (Boolean) -> Unit,
    val lowBattery: (Boolean) -> Unit,
    val debug: (Boolean) -> Unit,
    /** 在最近任务中隐藏 */
    val hideRecents: (Boolean) -> Unit,
    /** 省电扫描（实验性） */
    val smartScan: (Boolean) -> Unit,
    /** 电量预估（实验性） */
    val batteryTime: (Boolean) -> Unit,
    /** 主页布局样式（卡片+列表 / 列表 / 纯卡片） */
    val homeLayout: (HomeLayout) -> Unit,
    /** 首页某个功能入口是否显示 */
    val homeItemVisible: (HomeItem, Boolean) -> Unit = { _, _ -> },
    /** 调整首页可自定义入口的顺序（移动到目标索引） */
    val moveHomeItem: (HomeItem, Int) -> Unit = { _, _ -> },
    /** 恢复首页默认显示与顺序 */
    val resetHomeItems: () -> Unit = {},
    /** 切换外观主题（跟随系统 / 浅色 / 深色） */
    val themeMode: (ThemeMode) -> Unit = {},
    /** 来电时用头部姿势；打开前要先拿到电话权限 */
    val headGestures: (Boolean) -> Unit,
    /** 学头部姿势的画面打开 / 离开：请耳机开始 / 停止上报头部动作 */
    val practiceHead: (Boolean) -> Unit,
    /** 点头和摇头都学会了 */
    val headLearned: () -> Unit,
    /** 主页的兼容模式提示「不再提示」：以后都不显示 */
    val dismissLimited: () -> Unit,
    val checkUpdate: () -> Unit,
    val takeSupportInvite: () -> Boolean = { false },
    /** 开启 / 关闭使用分析 */
    val usageAnalysis: (Boolean) -> Unit = {},
    val monitorPosture: (Boolean) -> Unit = {},
    val calibratePosture: () -> Unit = {},
    /** 清空本机保存的使用分析历史记录 */
    val clearUsage: () -> Unit = {},
    /** 清空 App 的全部数据和权限 */
    val reset: () -> Unit,
)

@Composable
fun PodsScreen(
    state: UiState, logs: StateFlow<List<String>>, head: StateFlow<HeadLive>, actions: PodsActions,
    granted: Boolean, usage: StateFlow<UsageSnapshot> = remember { kotlinx.coroutines.flow.MutableStateFlow(UsageSnapshot()) },
    posture: StateFlow<PostureLive> = remember { kotlinx.coroutines.flow.MutableStateFlow(PostureLive()) },
    onRequest: () -> Unit,
) {
    val p = LocalPalette.current
    var page by rememberSaveable { mutableStateOf(Page.Main) }
    var feedbackFrom by rememberSaveable { mutableStateOf(Page.Main) }
    var featureFrom by rememberSaveable { mutableStateOf(Page.Main) }
    val openFeedback = { feedbackFrom = page; page = Page.Feedback }
    val openFeature: (Page, Page) -> Unit = { target, from -> featureFrom = from; page = target }
    if (!granted && page != Page.Feedback) {
        PermissionScreen(onRequest, openFeedback)
        return
    }
    // 只在应用打开或从后台进入前台时检查，页面切换、临时失焦不触发。
    var showSupportInvite by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        if (granted && page != Page.Support && page != Page.Feedback) {
            showSupportInvite = actions.takeSupportInvite()
        }
        onStopOrDispose { showSupportInvite = false }
    }
    if (showSupportInvite) {
        SupportInviteDialog(
            onDismiss = { showSupportInvite = false },
            onSupport = {
                showSupportInvite = false
                page = Page.Support
            },
        )
    }
    val mainScroll = rememberScrollState()
    val usageState = rememberSaveableStateHolder()
    fun closeCalibration(): Page {
        if (posture.value.preparing) actions.monitorPosture(false)
        return Page.Usage
    }
    // 试读留在使用分析页，切后台或退出时取消。校准成功后的间歇监测不受页面切换影响。
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { if (posture.value.preparing) actions.monitorPosture(false) }
    }
    LaunchedEffect(page) {
        when (page) {
            Page.Usage -> {
                posture.first { it.phase == PosturePhase.READY }
                if (page == Page.Usage && posture.value.phase == PosturePhase.READY) page = Page.Posture
            }
            Page.Posture -> {
                posture.first { it.phase == PosturePhase.OFF }
                if (page == Page.Posture) page = Page.Usage
            }
            else -> if (posture.value.preparing) actions.monitorPosture(false)
        }
    }
    // 兼容模式提示点了「知道了」只收起这一次：放在这里，进出子页面不会又冒出来，下次打开 App 才再显示
    var limitedHidden by rememberSaveable { mutableStateOf(false) }
    val connected = state.aap.connection is AapConnection.Connected

    LaunchedEffect(connected, state.aap.supportsPosture) {
        if (page == Page.Posture && (!connected || !state.aap.supportsPosture)) page = closeCalibration()
    }
    BackHandler(page != Page.Main) { page = when (page) {
        Page.Feedback -> feedbackFrom
        Page.Faq, Page.HomeCustom, Page.Support -> Page.Version
        Page.Equalizer -> Page.Audio
        Page.Head -> Page.Gestures
        Page.Posture -> closeCalibration()
        Page.Background, Page.Widgets, Page.Find, Page.Usage, Page.BatteryHealth -> featureFrom
        else -> Page.Main
    } }
    // 这几页只有连着耳机才有意义，断开了就回上一级
    LaunchedEffect(connected) { if (!connected && page in setOf(Page.Audio, Page.Gestures, Page.Head, Page.Equalizer, Page.About, Page.Battery)) page = Page.Main }
    // 停止按钮只在「查找」页上：离开这一页就不再响
    LaunchedEffect(page) { if (page != Page.Find) { actions.find(false); actions.ringCase(false) } }
    val debug = state.settings.debug
    LaunchedEffect(debug) { if (!debug && page == Page.Logs) page = Page.Main }
    val batteryTimeOn = state.settings.batteryTime
    LaunchedEffect(batteryTimeOn) { if (!batteryTimeOn && page == Page.Battery) page = Page.Main }

    Box(Modifier.fillMaxSize().background(p.background)) {
        AnimatedContent(page, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "page") { current ->
            val back = { page = Page.Main }
            when (current) {
                Page.Main -> MainPage(state, mainScroll, limitedHidden, { limitedHidden = true }, actions) { target ->
                    when (target) {
                        Page.Feedback -> openFeedback()
                        Page.Background, Page.Widgets, Page.Find, Page.Usage, Page.BatteryHealth -> openFeature(target, Page.Main)
                        else -> page = target
                    }
                }
                Page.Feedback -> SubPage(stringResource(R.string.page_feedback), { page = feedbackFrom }) {
                    FeedbackContent(actions.feedbackSnapshot) { page = feedbackFrom }
                }
                Page.Find -> FindPage(state, actions) { page = featureFrom }
                Page.Gestures -> SubPage(stringResource(R.string.page_gestures), back) { GesturesContent(state, actions.control) { page = Page.Head } }
                Page.Head -> HeadPage(state.settings, head, actions) { page = Page.Gestures }
                Page.Audio -> SubPage(stringResource(R.string.page_audio), back) { AudioContent(state, actions.control) { page = Page.Equalizer } }
                Page.Equalizer -> SubPage(stringResource(R.string.equalizer), { page = Page.Audio }) { EqualizerContent(state.aap.eq, actions.eq) }
                Page.Background -> SubPage(stringResource(R.string.page_background), { page = featureFrom }) { BackgroundContent(state, actions) }
                Page.Battery -> SubPage(stringResource(R.string.battery_time), back) { BatteryTimeContent(state) }
                Page.About -> SubPage(stringResource(R.string.page_about), back) { AboutContent(state, actions.rename.takeIf { connected }) }
                Page.Faq -> SubPage(stringResource(R.string.page_faq), { page = Page.Version }) { FaqContent() }
                Page.Widgets -> SubPage(stringResource(R.string.page_widgets), { page = featureFrom }) { WidgetsContent(state) }
                Page.Support -> SubPage(stringResource(R.string.page_support), { page = Page.Version }) { SupportContent() }
                Page.Version -> SubPage(stringResource(R.string.page_other), back) {
                    val openItem: (HomeItem) -> Unit = { item ->
                        val target = when (item) {
                            HomeItem.POPUP -> Page.Background
                            HomeItem.WIDGETS -> Page.Widgets
                            HomeItem.FIND -> Page.Find
                            HomeItem.USAGE -> Page.Usage
                            HomeItem.BATTERY_HEALTH -> Page.BatteryHealth
                        }
                        openFeature(target, Page.Version)
                    }
                    VersionContent(state, actions, { page = Page.Support }, { page = Page.HomeCustom }, openItem, openFeedback) { page = Page.Faq }
                }
                Page.HomeCustom -> SubPage(stringResource(R.string.page_home_custom), { page = Page.Version }) {
                    HomeCustomContent(state.settings, actions.homeLayout, actions.homeItemVisible, actions.moveHomeItem, actions.resetHomeItems)
                }
                Page.Usage -> usageState.SaveableStateProvider("usage") {
                    SubPage(stringResource(R.string.page_usage), { page = featureFrom }) {
                        UsageContent(usage, state.settings.usageAnalysis, actions.usageAnalysis, actions.clearUsage) { summary ->
                            PostureCard(summary, state, posture, actions.monitorPosture)
                        }
                    }
                }
                Page.Posture -> PostureGuide(state, posture, actions.calibratePosture, onRetry = {
                    page = closeCalibration()
                    actions.monitorPosture(true)
                }) { page = closeCalibration() }
                Page.BatteryHealth -> SubPage(stringResource(R.string.page_battery_health), { page = featureFrom }) {
                    BatteryHealthContent(state, usage, actions.batteryTime)
                }
                Page.Logs -> SubPage(stringResource(R.string.page_logs), back) { LogsContent(logs, actions.clearLogs) }
            }
        }
    }
}

// ───────────────────────── 主页 ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainPage(
    state: UiState,
    scroll: ScrollState,
    limitedHidden: Boolean,
    onHideLimited: () -> Unit,
    actions: PodsActions,
    onOpen: (Page) -> Unit,
) {
    val info = state.aap.info
    val connected = state.aap.connection is AapConnection.Connected
    val connecting = state.aap.connection is AapConnection.Connecting
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // 只有用户自己下拉才显示刷新圈；自动连接时页面上已经有stringResource(R.string.connecting_short)的状态了
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(pulled, connecting) {
        if (pulled && !connecting) {
            delay(600)
            pulled = false
        }
    }
    val refreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = pulled,
        onRefresh = { pulled = true; actions.reconnect(ConnectAction.PULL_REFRESH) },
        modifier = Modifier.fillMaxSize(),
        state = refreshState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = refreshState, isRefreshing = pulled,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = statusBar),
                containerColor = LocalPalette.current.surface, color = LocalPalette.current.ink,
            )
        },
    ) {
        val version = appVersion()
        val ctx = LocalContext.current
        var tick by remember { mutableIntStateOf(0) }
        LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
        val overlay = remember(tick) { ConnectPopup.canShow(ctx) }
        val canRecordPlace = remember(tick) { LastPlace.canRecord(ctx) }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = statusBar, bottom = navBar + Ds.s8)) {
            val layout = state.settings.homeLayout
            val showBatteryTime = connected && state.settings.batteryTime
            Header(state, onAbout = { onOpen(Page.About) }.takeIf { connected })
            Stage(state, tightBottom = showBatteryTime)
            if (showBatteryTime) {
                BatteryTimeCapsule(state) { onOpen(Page.Battery) }
            }
            // 提示可以关掉；但定位关着、读不到电量时还要靠它告诉用户去打开定位
            val needLocation = state.locationOff && state.ble == null
            if (state.limited) {
                // 关掉以后这里什么都不放：兼容模式下控制通道本来就连不上，不显示「正在连接」
                if (!(state.settings.limitedHintDismissed || limitedHidden) || needLocation) {
                    LimitedPanel(needLocation, onHide = onHideLimited, onNeverShow = actions.dismissLimited)
                }
            } else if (!connected) StatusPanel(state, actions.reconnect)
            if (connected && AirPodsModels.supportsAnc(info?.modelNumber)) {
                ModeDock(state, actions, topPadding = if (showBatteryTime) Ds.s5 else Ds.s6) { onOpen(Page.Feedback) }
            }
            // 开了连接弹窗但没给悬浮窗权限：在入口上提醒一下
            val popupNote = stringResource(R.string.overlay_off).takeIf { state.settings.connectPopup && !overlay }
            val placeNote = stringResource(R.string.place_off).takeIf { state.settings.recordPlace && !canRecordPlace }
            when (layout) {
                HomeLayout.MIXED -> {
                    if (connected) DeviceTiles(state, onOpen)
                    HomeUtilityPanel(state, popupNote, placeNote, hasDeviceGroup = connected, onOpen = onOpen)
                }
                HomeLayout.LIST -> {
                    if (connected) DeviceRows(state, onOpen)
                    HomeUtilityPanel(state, popupNote, placeNote, hasDeviceGroup = connected, onOpen = onOpen)
                }
                HomeLayout.CARDS -> HomeCardGrid(state, popupNote, placeNote, onOpen)
            }
        }
    }
}

/**
 * 设备名 + 状态，主页和连接弹窗共用。名称后面的图标打开「关于耳机」，有新固件时换成更新标志
 * @param onAbout 没连着耳机、或在弹窗里时传 null，不显示图标也不能点
 */
@Composable
fun Header(state: UiState, onAbout: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val info = state.aap.info
    val title = info?.name ?: state.pairedDevice ?: "AirPods"
    val model = modelLabel(AirPodsModels.nameOf(info?.modelNumber) ?: state.ble?.modelName)?.substringBefore(" (")
    val (dot, status) = when {
        !state.bluetoothOn -> p.danger to stringResource(R.string.bt_off)
        // 兼容模式：耳机确实连着手机，只是功能不全，不算连接失败
        state.limited -> p.on to stringResource(R.string.connected)
        else -> when (state.aap.connection) {
            is AapConnection.Connected -> p.on to stringResource(R.string.connected)
            is AapConnection.Connecting -> p.ink3 to stringResource(R.string.connecting_short)
            is AapConnection.Failed -> p.danger to stringResource(R.string.connect_failed)
            AapConnection.Idle -> p.ink3 to if (state.pairedDevice == null) stringResource(R.string.not_paired) else stringResource(R.string.not_connected)
        }
    }
    val press = remember { MutableInteractionSource() }
    val tap = if (onAbout == null) Modifier else Modifier.clickable(
        press, indication = null, onClickLabel = stringResource(R.string.page_about), role = Role.Button, onClick = onAbout,
    )
    // 上边距分一半到可点区域里：名称和状态两行都能点，高度超过 48，位置不变
    Box(Modifier.fillMaxWidth().padding(horizontal = Ds.Margin).padding(top = Ds.s3), contentAlignment = Alignment.TopCenter) {
        Column(tap.padding(top = Ds.s3), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 左边空出和图标一样的宽度，名称保持居中
                if (onAbout != null) Spacer(Modifier.width(Ds.s1 + HeaderMark))
                Text(title, Modifier.weight(1f, fill = false), style = Ds.Title, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onAbout != null) {
                    Spacer(Modifier.width(Ds.s1))
                    Box(Modifier.size(HeaderMark).indication(press, ripple(bounded = false, radius = 16.dp)), contentAlignment = Alignment.Center) {
                        if (state.updateAvailable) UpdateBadge() else Icon(Icons.Outlined.Info, null, tint = p.ink2)
                    }
                }
            }
            Spacer(Modifier.height(Ds.s1))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(Ds.Dot).background(dot, Ds.FullShape))
                Spacer(Modifier.width(Ds.s2))
                Text(listOfNotNull(model, status).joinToString(" · "), style = Ds.Label, color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ───────────────────────── 展台 + 电量 ─────────────────────────

/**
 * @param sub 标签后面的状态文字（未连接、盒盖打开）；充电中不写字，标签后面画一个闪电
 * @param dim 没戴在耳朵上：图标变灰
 */
private data class PodView(val level: Int?, val charging: Boolean, val sub: String?, val dim: Boolean = false)

/** 展台 + 三项电量。主页和连接弹窗共用 */
@Composable
fun Stage(state: UiState, inCard: Boolean = false, tightBottom: Boolean = false) {
    val aapBat = state.aap.battery
    val ble = state.ble
    val ear = state.aap.ear

    // 入耳状态：优先 AAP（主耳在哪边先看广播，没有广播时看耳机自己报的），否则用 BLE
    // 省电扫描（实验性）下广播经常不在：两样都没有时不知道哪边是主耳，不去猜
    val primaryLeft = ble?.primaryIsLeft ?: state.aap.primaryLeft ?: if (state.smartScan) null else true
    /** 这只耳机确定没戴在耳朵上；只有 BLE 广播、或者耳机没报时不算 */
    fun notWorn(isLeft: Boolean): Boolean {
        if (ear == null) return false
        // 不知道主耳在哪边、两只的状态又不一样：分不清是哪只没戴，两只都照常显示，免得画反
        if (primaryLeft == null && ear.primary != ear.secondary) return false
        val pl = if (primaryLeft == null || isLeft == primaryLeft) ear.primary else ear.secondary
        return pl != PodPlacement.UNKNOWN && pl != PodPlacement.IN_EAR
    }
    fun pod(level: Int?, charging: Boolean, isLeft: Boolean) = PodView(level, charging, null, dim = notWorn(isLeft))

    val left = pod(aapBat?.left?.level ?: ble?.left, aapBat?.left?.charging ?: ble?.leftCharging ?: false, true)
    val right = pod(aapBat?.right?.level ?: ble?.right, aapBat?.right?.charging ?: ble?.rightCharging ?: false, false)
    val caseLevel = aapBat?.case?.level ?: ble?.case
    val caseCharging = aapBat?.case?.charging ?: ble?.caseCharging ?: false
    val case = PodView(
        caseLevel, caseCharging,
        when {
            // 「未连接」说的是充电盒没和耳机在一起，只有控制通道才知道；别的时候没读数就只留横线
            caseLevel == null -> stringResource(R.string.not_connected).takeIf { state.aap.connection is AapConnection.Connected }
            // 充电时只画闪电，不再跟「盒盖打开」
            caseCharging -> null
            ble?.lidOpen == true -> stringResource(R.string.lid_open)
            else -> null
        },
    )
    val noData = left.level == null && right.level == null && caseLevel == null
    val sys = state.systemBattery

    val pro = AirPodsModels.isPro(state.aap.info?.modelNumber)
    val content: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(
                start = Ds.s2, end = Ds.s2, top = Ds.s6, bottom = if (tightBottom) Ds.s5 else Ds.s6,
            ),
        ) {
            if (noData && sys != null) {
                Readout(stringResource(R.string.pods), PodView(sys, false, stringResource(R.string.system_record)), if (pro) R.drawable.ic_pods_pro_pair else R.drawable.ic_pods_pair, Modifier.weight(1f))
            } else {
                Readout(stringResource(R.string.left), left, if (pro) R.drawable.ic_pod_pro_left else R.drawable.ic_pod_left, Modifier.weight(1f))
                Readout(stringResource(R.string.right), right, if (pro) R.drawable.ic_pod_pro_right else R.drawable.ic_pod_right, Modifier.weight(1f))
                Readout(stringResource(R.string.case_label), case, if (pro) R.drawable.ic_case_pro else R.drawable.ic_case, Modifier.weight(1f))
            }
        }
    }
    // 主页上不包卡片，直接放在背景上；弹窗里本来就在卡片中
    if (inCard) content() else Box(Modifier.padding(horizontal = Ds.Margin)) { content() }
}

@Composable
private fun Readout(label: String, pod: PodView, icon: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val level = pod.level
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        BatteryRing(level, pod.charging, icon, dim = pod.dim)
        Spacer(Modifier.height(Ds.s3))
        Text(
            if (level != null) "$level%" else "—",
            style = Ds.Title.copy(fontFeatureSettings = "tnum"),
            color = if (level == null) p.ink3 else levelColor(level, pod.charging) ?: p.ink,
        )
        Spacer(Modifier.height(Ds.s1))
        // 「充电盒 · 未连接」这样并排放；一行放不下时（英文比较长）状态换到第二行
        val sub = pod.sub
        var stacked by remember(label, sub) { mutableStateOf(false) }
        val charging = pod.charging && level != null
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (sub == null || stacked) label else "$label · $sub",
                Modifier.weight(1f, fill = false), style = Ds.Label, color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (sub != null && !stacked && it.hasVisualOverflow) stacked = true },
            )
            if (charging) {
                Image(
                    painterResource(R.drawable.ic_bolt), stringResource(R.string.charging),
                    Modifier.padding(start = 2.dp).size(12.dp), colorFilter = ColorFilter.tint(p.on),
                )
            }
        }
        if (sub != null && stacked) Text(sub, style = Ds.Label, color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ───────────────────────── 未连接时的状态卡片 ─────────────────────────

@Composable
private fun StatusPanel(state: UiState, onReconnect: (ConnectAction) -> Unit) {
    val p = LocalPalette.current
    var details by rememberSaveable { mutableStateOf(false) }
    val c = state.aap.connection
    // 这两种情况的说明已经写清楚了，没有更多系统报错可看
    val explained = c is AapConnection.Failed && (c.dropped || c.taken)
    val (title, body) = when {
        !state.bluetoothOn -> stringResource(R.string.bt_off) to stringResource(R.string.bt_off_body)
        c is AapConnection.Failed && c.taken -> stringResource(R.string.taken_title) to stringResource(R.string.taken_body)
        c is AapConnection.Failed && c.dropped -> stringResource(R.string.dropped_title) to stringResource(R.string.dropped_body)
        c is AapConnection.Failed -> stringResource(R.string.cant_connect_title) to stringResource(R.string.cant_connect_body)
        c is AapConnection.Connecting -> stringResource(R.string.connecting) to stringResource(R.string.please_wait)
        state.pairedDevice == null -> stringResource(R.string.no_paired_title) to stringResource(R.string.no_paired_body)
        else -> stringResource(R.string.disconnected_title) to stringResource(R.string.disconnected_body)
    }
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s6)) {
        Column(Modifier.padding(Ds.s5)) {
            Text(title, style = Ds.Title, color = p.ink)
            Spacer(Modifier.height(Ds.s1))
            Text(body, style = Ds.Body, color = p.ink2)
            if (details && c is AapConnection.Failed && !explained) {
                Spacer(Modifier.height(Ds.s2))
                val detail = c.detail ?: stringResource(if (c.noSocket) R.string.fail_hidden_api else R.string.unknown_error)
                Text(stringResource(if (c.noSocket) R.string.fail_no_socket else R.string.fail_refused, detail), style = Ds.Foot, fontFamily = FontFamily.Monospace, color = p.ink2)
            }
            if (state.bluetoothOn && state.pairedDevice != null && c !is AapConnection.Connecting) {
                Spacer(Modifier.height(Ds.s4))
                val retry = c is AapConnection.Failed
                PrimaryButton(stringResource(if (retry) R.string.retry else R.string.connect_now)) {
                    onReconnect(if (retry) ConnectAction.MANUAL_RETRY else ConnectAction.CONNECT_TAP)
                }
            }
            if (c is AapConnection.Failed && !explained) {
                TextButton(onClick = { details = !details }, Modifier.align(Alignment.CenterHorizontally).padding(top = Ds.s1)) {
                    Text(stringResource(if (details) R.string.hide_details else R.string.show_details), style = Ds.Label, color = p.ink2)
                }
            }
        }
    }
}

/** 兼容模式的说明：系统版本低，只能显示电量 */
@Composable
private fun LimitedPanel(
    /** 定位关着时系统不把耳机广播交给 App：这时读不到左右耳和充电盒的电量，打开定位就好 */
    needLocation: Boolean,
    /** 「知道了」：这次先收起 */
    onHide: () -> Unit,
    /** 「不再提示」：以后都不显示 */
    onNeverShow: () -> Unit,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s6)) {
        Column(Modifier.padding(Ds.s5)) {
            Text(stringResource(R.string.limited_title), style = Ds.Title, color = p.ink)
            Spacer(Modifier.height(Ds.s1))
            Text(stringResource(R.string.limited_body), style = Ds.Body, color = p.ink2)
            if (needLocation) {
                Spacer(Modifier.height(Ds.s3))
                Text(stringResource(R.string.limited_location), style = Ds.Body, color = p.ink2)
                Spacer(Modifier.height(Ds.s4))
                PrimaryButton(stringResource(R.string.open_location)) {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = Ds.s1), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = onHide) { Text(stringResource(R.string.got_it), style = Ds.Label) }
                TextButton(onClick = onNeverShow) { Text(stringResource(R.string.limited_never), style = Ds.Label, color = p.ink2) }
            }
        }
    }
}

// ───────────────────────── 聆听模式 ─────────────────────────

/** 模式名：只占一行，格子里放不下时（英文的 Transparency 加粗后）自动缩小一点 */
@Composable
private fun ModeLabel(mode: ListeningMode, on: Boolean, tint: Color) {
    Text(
        stringResource(mode.labelRes),
        modifier = Modifier.padding(horizontal = Ds.s1),
        style = Ds.Label, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = tint,
        maxLines = 1, softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = Ds.Label.fontSize, stepSize = 0.5.sp),
    )
}

// 与 iPhone 一致的顺序
internal val modeOrder = listOf(ListeningMode.OFF, ListeningMode.TRANSPARENCY, ListeningMode.ADAPTIVE, ListeningMode.ANC)

@Composable
private fun ModeDock(
    state: UiState,
    actions: PodsActions,
    topPadding: androidx.compose.ui.unit.Dp = Ds.s6,
    onFeedback: () -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val controls = state.aap.controls
    val reported = state.aap.displayMode
    val pending = state.aap.pendingMode
    var current by remember { mutableStateOf(reported) }
    var requested by remember { mutableStateOf<ListeningMode?>(null) }
    LaunchedEffect(current) { current?.let(actions.modeShown) }
    LaunchedEffect(reported, pending, state.aap.modeUnconfirmed) {
        if (pending != null) {
            // 点了就先把选中条滑过去，不等耳机回话；耳机一直没确认的话，下面会滑回它实际报的模式
            current = pending.mode
            return@LaunchedEffect
        }
        if (current != null && reported != requested && !state.aap.modeUnconfirmed) delay(MODE_SETTLE_MS)
        current = reported
        requested = null
    }

    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = topPadding)) {
        BoxWithConstraints(Modifier.padding(Ds.s2).fillMaxWidth().height(72.dp)) {
            val seg = maxWidth / modeOrder.size
            val index = modeOrder.indexOf(current)
            if (index >= 0) {
                // 选中的那一格：一块会滑动的黑底
                val x by animateDpAsState(seg * index, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "seg")
                Box(Modifier.offset(x = x).width(seg).fillMaxHeight().clip(Ds.InnerShape).background(p.ink))
            }
            Row(Modifier.fillMaxSize()) {
                modeOrder.forEach { mode ->
                    val on = mode == current
                    val tint by animateColorAsState(if (on) p.onInk else p.ink2, label = "tint")
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(remember { MutableInteractionSource() }, indication = null) {
                                if (mode != (pending?.mode ?: current)) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    requested = mode
                                    actions.listeningMode(current, mode, pending?.mode)
                                } else {
                                    actions.ignoredModeTap(mode, pending != null)
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ModeIcon(mode, tint, Modifier.size(24.dp))
                        Spacer(Modifier.height(Ds.s2))
                        ModeLabel(mode, on, tint)
                    }
                }
            }
        }
        AnimatedVisibility(current == ListeningMode.ADAPTIVE) {
            val remote = controls[Aap.Ctl.AUTO_ANC_STRENGTH]
            var slider by remember(remote) { mutableFloatStateOf((remote ?: 50).toFloat()) }
            Column(Modifier.padding(start = Ds.s5, end = Ds.s5, top = Ds.s2, bottom = Ds.s4)) {
                PodsSlider(slider, 0f..100f, onChange = { slider = it }) {
                    actions.control(Aap.Ctl.AUTO_ANC_STRENGTH, slider.toInt(), 0)
                }
                Row {
                    Text(stringResource(R.string.more_ambient), style = Ds.Foot, color = p.ink2, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.less_ambient), style = Ds.Foot, color = p.ink2)
                }
            }
        }
    }
    // 等耳机确认的这一秒多不另外提示，下面照常显示新模式的说明；确认不了才说
    when {
        state.aap.modeUnconfirmed -> {
            Hint(stringResource(R.string.mode_unconfirmed))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextButton(onClick = onFeedback) { Text(stringResource(R.string.page_feedback), style = Ds.Label) }
            }
        }
        else -> Hint(stringResource(current?.descriptionRes ?: R.string.reading_mode))
    }
}

// ───────────────────────── 音频 ─────────────────────────

private data class Toggle(
    val id: Int,
    @StringRes val title: Int,
    /** 耳机没上报这个值时的默认显示 */
    val default: Boolean,
    /** 只有耳机上报过这个设置才显示（说明该型号 / 固件支持） */
    val onlyIfReported: Boolean,
    @StringRes val note: Int? = null,
    /** 耳机没上报时，还要这个型号支持才显示 */
    val feature: AirPodsModels.Feature? = null,
)

// 顺序、名称、说明都跟 Mac「音频与路径」里的一致
private val volumeToggles = listOf(
    Toggle(Aap.Ctl.ADAPTIVE_VOLUME, R.string.adaptive_volume, false, true, R.string.adaptive_volume_note),
    Toggle(Aap.Ctl.CONVERSATION_DETECT, R.string.conversation_awareness, false, false, R.string.conversation_awareness_note,
        AirPodsModels.Feature.CONVERSATION_AWARENESS),
)
private val earToggle = Toggle(Aap.Ctl.EAR_DETECTION, R.string.ear_detection, true, false)
private val tailToggles = listOf(
    Toggle(Aap.Ctl.SLEEP_DETECTION, R.string.sleep_pause, false, true),
    // 只在耳机上报这一项时显示：不上报的型号（如 AirPods 5）写了也不生效，见 Aap.Ctl.IN_CASE_TONE
    Toggle(Aap.Ctl.IN_CASE_TONE, R.string.case_sounds, true, true),
)

@Composable
private fun AudioContent(state: UiState, onControl: (Int, Int, Int) -> Unit, onEq: () -> Unit) {
    val controls = state.aap.controls
    val model = state.aap.info?.modelNumber
    fun rows(toggles: List<Toggle>) = buildList<@Composable () -> Unit> {
        for (s in toggles) {
            if (s.onlyIfReported && s.id !in controls) continue
            if (s.feature != null && s.id !in controls && !AirPodsModels.supports(model, s.feature)) continue
            add {
                val checked = if (s == earToggle) state.aap.earEnabled else controls[s.id]?.let { it == 1 } ?: s.default
                ToggleRow(stringResource(s.title), checked, s.note?.let { stringResource(it) }) { onControl(s.id, if (it) 1 else 2, 0) }
            }
        }
    }
    // 分组跟 Mac 一样：每组一张卡片
    val groups = buildList {
        add(rows(volumeToggles) + listOfNotNull<@Composable () -> Unit>(
            state.aap.eq?.let { eq -> { LinkRow(stringResource(R.string.equalizer), if (eq.flat) stringResource(R.string.eq_recommended) else stringResource(R.string.eq_custom), onClick = onEq) } },
        ))
        add(rows(listOf(earToggle)))
        if (AirPodsModels.supports(model, AirPodsModels.Feature.MIC_SIDE)) add(listOf<@Composable () -> Unit>({
            ChoiceRow(
                stringResource(R.string.microphone),
                options = listOf(0 to stringResource(R.string.mic_auto), 2 to stringResource(R.string.mic_left), 1 to stringResource(R.string.mic_right)),
                selected = controls[Aap.Ctl.MIC_MODE] ?: 0,
            ) { onControl(Aap.Ctl.MIC_MODE, it, 0) }
        }))
        tailToggles.forEach { add(rows(listOf(it))) }
    }.filter { it.isNotEmpty() }
    Caption(stringResource(R.string.caption_audio))
    groups.forEachIndexed { i, group ->
        Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = if (i == 0) 0.dp else Ds.s3)) { Rows(group) }
    }
}

// ───────────────────────── 主页的入口：卡片或列表 ─────────────────────────

/**
 * 要找的时候耳机多半没连着，所以「查找」一直都在，不和只有连着才能用的入口放在一起。
 * 蓝牙关着时读不到配对记录，但「上次位置」照样能看；确实没配对过才不放，免得响到别人的充电盒
 */
internal fun showFind(state: UiState) = state.pairedDevice != null || !state.bluetoothOn

/** 列表布局里的硬件控制分组：音频与路径、控制与手势，与卡片布局分组一致 */
@Composable
private fun DeviceRows(state: UiState, onOpen: (Page) -> Unit) {
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s6)) {
        Rows(buildList {
            add { LinkRow(stringResource(R.string.page_audio), icon = R.drawable.ic_tile_audio) { onOpen(Page.Audio) } }
            if (hasGestures(state)) add { LinkRow(stringResource(R.string.page_gestures), icon = R.drawable.ic_tile_gestures) { onOpen(Page.Gestures) } }
        })
    }
}

/** 卡片+列表布局里的硬件控制双卡：音频与路径、控制与手势并排纵卡 */
@Composable
private fun DeviceTiles(state: UiState, onOpen: (Page) -> Unit) {
    Row(
        Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s6).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Ds.s3),
    ) {
        val tile = Modifier.weight(1f).fillMaxHeight()
        IconTile(R.drawable.ic_tile_audio, stringResource(R.string.page_audio), tile) { onOpen(Page.Audio) }
        if (hasGestures(state)) IconTile(R.drawable.ic_tile_gestures, stringResource(R.string.page_gestures), tile) { onOpen(Page.Gestures) }
    }
}

/** 卡片布局：全部入口以 2 列纵卡网格展示，遵循用户自定义显隐与拖拽排序，末尾固定保留「其他」 */
@Composable
private fun HomeCardGrid(
    state: UiState,
    popupNote: String?,
    placeNote: String?,
    onOpen: (Page) -> Unit,
) {
    val connected = state.aap.connection is AapConnection.Connected
    val s = state.settings
    val tiles = buildList<@Composable (Modifier) -> Unit> {
        if (connected) {
            add { m -> IconTile(R.drawable.ic_tile_audio, stringResource(R.string.page_audio), m) { onOpen(Page.Audio) } }
            if (hasGestures(state)) add { m -> IconTile(R.drawable.ic_tile_gestures, stringResource(R.string.page_gestures), m) { onOpen(Page.Gestures) } }
        }
        for (item in s.homeOrder) {
            if (!s.showOnHome(item)) continue
            when (item) {
                HomeItem.POPUP -> add { m -> IconTile(R.drawable.ic_tile_popup, stringResource(R.string.page_background), m, note = popupNote) { onOpen(Page.Background) } }
                HomeItem.WIDGETS -> add { m -> IconTile(R.drawable.ic_tile_widgets, stringResource(R.string.page_widgets), m) { onOpen(Page.Widgets) } }
                HomeItem.FIND -> if (showFind(state)) add { m -> IconTile(R.drawable.ic_tile_find, stringResource(R.string.find_title), m, note = placeNote) { onOpen(Page.Find) } }
                HomeItem.USAGE -> add { m ->
                    IconTile(
                        R.drawable.ic_tile_usage,
                        stringResource(R.string.page_usage),
                        m,
                        note = if (s.usageAnalysis) null else stringResource(R.string.usage_off),
                    ) { onOpen(Page.Usage) }
                }
                HomeItem.BATTERY_HEALTH -> add { m -> IconTile(R.drawable.ic_tile_battery, stringResource(R.string.page_battery_health), m) { onOpen(Page.BatteryHealth) } }
            }
        }
        add { m ->
            IconTile(
                R.drawable.ic_tile_more,
                stringResource(R.string.page_other),
                m,
                note = state.newAppVersion?.let { stringResource(R.string.app_update_available) },
            ) { onOpen(Page.Version) }
        }
        if (s.debug) add { m -> IconTile(R.drawable.ic_tile_logs, stringResource(R.string.page_logs), m) { onOpen(Page.Logs) } }
    }
    val topGap = if (!connected && !state.limited) Ds.s3 else Ds.s6
    Column(
        Modifier.padding(horizontal = Ds.Margin).padding(top = topGap),
        verticalArrangement = Arrangement.spacedBy(Ds.s3),
    ) {
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Ds.s3)) {
                val cell = Modifier.weight(1f).fillMaxHeight()
                pair.forEach { draw -> draw(cell) }
            }
        }
    }
}

/** 首页合并底部卡片：按用户自定义顺序与可见性展示各项入口，末尾固定保留「其他」 */
@Composable
private fun HomeUtilityPanel(
    state: UiState,
    popupNote: String?,
    placeNote: String?,
    hasDeviceGroup: Boolean,
    onOpen: (Page) -> Unit,
) {
    val connected = state.aap.connection is AapConnection.Connected
    val s = state.settings
    val topGap = when {
        hasDeviceGroup -> Ds.s3
        !connected && !state.limited -> Ds.s3
        else -> Ds.s5
    }
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = topGap)) {
        Rows(buildList {
            for (item in s.homeOrder) {
                if (!s.showOnHome(item)) continue
                when (item) {
                    HomeItem.POPUP -> add { LinkRow(stringResource(R.string.page_background), popupNote, icon = R.drawable.ic_tile_popup) { onOpen(Page.Background) } }
                    HomeItem.WIDGETS -> add { LinkRow(stringResource(R.string.page_widgets), icon = R.drawable.ic_tile_widgets) { onOpen(Page.Widgets) } }
                    HomeItem.FIND -> if (showFind(state)) add { LinkRow(stringResource(R.string.find_title), placeNote, icon = R.drawable.ic_tile_find) { onOpen(Page.Find) } }
                    HomeItem.USAGE -> add {
                        LinkRow(
                            stringResource(R.string.page_usage),
                            value = if (s.usageAnalysis) null else stringResource(R.string.usage_off),
                            icon = R.drawable.ic_tile_usage,
                        ) { onOpen(Page.Usage) }
                    }
                    HomeItem.BATTERY_HEALTH -> add { LinkRow(stringResource(R.string.page_battery_health), icon = R.drawable.ic_tile_battery) { onOpen(Page.BatteryHealth) } }
                }
            }
            add {
                UpdateLinkRow(
                    stringResource(R.string.page_other),
                    state.newAppVersion?.let { stringResource(R.string.app_update_available) },
                    icon = R.drawable.ic_tile_more,
                ) { onOpen(Page.Version) }
            }
            if (s.debug) add { LinkRow(stringResource(R.string.page_logs), icon = R.drawable.ic_tile_logs) { onOpen(Page.Logs) } }
        })
    }
}

/** 有新固件的标记：黑色小圆 + 向上的箭头 */
@Composable
internal fun UpdateBadge() {
    val p = LocalPalette.current
    Box(Modifier.size(16.dp).background(p.ink, Ds.FullShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.ArrowUpward, stringResource(R.string.update_badge), Modifier.size(12.dp), tint = p.onInk)
    }
}

// ───────────────────────── 子页面的外壳 ─────────────────────────

@Composable
internal fun SubPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().padding(top = statusBar)) {
        SubPageBar(title, onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = navBar + Ds.s8), content = content)
    }
}

/** 子页面顶上的返回按钮和标题 */
@Composable
internal fun SubPageBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    // 返回按钮的可点区域是 48、圆是 40，所以左边距用 16，看起来仍然对齐 20 的页边距
    Box(modifier.fillMaxWidth().padding(top = Ds.s2).height(Ds.Row).padding(horizontal = Ds.s4)) {
        RoundIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), solid = false, modifier = Modifier.align(Alignment.CenterStart), onClick = onBack)
        Text(title, style = Ds.Title, color = LocalPalette.current.ink, modifier = Modifier.align(Alignment.Center))
    }
}

// ───────────────────────── 控制与手势 ─────────────────────────

@Composable
private fun GesturesContent(state: UiState, onControl: (Int, Int, Int) -> Unit, onHead: () -> Unit) {
    val p = LocalPalette.current
    val controls = state.aap.controls
    val controls2 = state.aap.controls2

    if (showHoldCycle(state)) HoldCycle(controls, onControl)
    val callControls = showCallControls(state)
    if (callControls) {
        // 通话控制：第二个字节 3 = 按一下静音、按两下挂断；2 = 反过来
        val muteOnce = (controls2[Aap.Ctl.CALL_MANAGEMENT] ?: 3) != 2
        Caption(stringResource(R.string.caption_call))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Rows(listOf(
                // 接听固定是按一下，不能改；跟 Mac 一样灰色显示
                { BaseRow(stringResource(R.string.answer_call)) { Text(stringResource(R.string.press_once), style = Ds.Body, color = p.ink3) } },
                {
                    ChoiceRow(stringResource(R.string.mute_unmute), listOf(1 to stringResource(R.string.press_once), 2 to stringResource(R.string.press_twice)), if (muteOnce) 1 else 2) {
                        onControl(Aap.Ctl.CALL_MANAGEMENT, 0, if (it == 1) 3 else 2)
                    }
                },
                {
                    ChoiceRow(stringResource(R.string.end_call), listOf(2 to stringResource(R.string.press_twice), 1 to stringResource(R.string.press_once)), if (muteOnce) 2 else 1) {
                        onControl(Aap.Ctl.CALL_MANAGEMENT, 0, if (it == 2) 3 else 2)
                    }
                },
            ))
        }
    }
    if (showHead(state)) {
        val on = state.settings.headGestures && CallControl.hasPermission(LocalContext.current)
        Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = if (callControls) Ds.s3 else Ds.s4)) {
            LinkRow(stringResource(R.string.page_head), stringResource(if (on) R.string.head_on else R.string.head_off), onClick = onHead)
        }
    }
}

// 耳机上报过的设置一定显示；没上报的看型号
private fun showHoldCycle(state: UiState) = Aap.Ctl.LISTENING_MODE_CONFIGS in state.aap.controls ||
    AirPodsModels.supports(state.aap.info?.modelNumber, AirPodsModels.Feature.HOLD_CYCLE)
private fun showCallControls(state: UiState) = Aap.Ctl.CALL_MANAGEMENT in state.aap.controls ||
    AirPodsModels.supports(state.aap.info?.modelNumber, AirPodsModels.Feature.CALL_CONTROLS)
private fun showHead(state: UiState) = state.aap.capabilities?.has(Aap.Cap.HEAD_GESTURES) == true &&
    AirPodsModels.canReadHead(state.aap.info?.modelNumber)
private fun hasGestures(state: UiState) = showHoldCycle(state) || showCallControls(state) || showHead(state)

@Composable
private fun HoldCycle(controls: Map<Int, Int>, onControl: (Int, Int, Int) -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val ctx = LocalContext.current
    // 按住耳柄来回切换的模式；耳机没上报时按苹果的出厂默认（通透 + 降噪）显示
    val mask = controls[Aap.Ctl.LISTENING_MODE_CONFIGS]
        ?: (Aap.cycleBit(ListeningMode.TRANSPARENCY) or Aap.cycleBit(ListeningMode.ANC))
    Caption(stringResource(R.string.caption_hold))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Row(Modifier.padding(Ds.s2).fillMaxWidth().height(72.dp), horizontalArrangement = Arrangement.spacedBy(Ds.s1)) {
            modeOrder.forEach { mode ->
                val bit = Aap.cycleBit(mode)
                val on = mask and bit != 0
                val bg by animateColorAsState(if (on) p.ink else Color.Transparent, label = "bg")
                val tint by animateColorAsState(if (on) p.onInk else p.ink2, label = "tint")
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(Ds.InnerShape)
                        .background(bg)
                        .clickable(remember { MutableInteractionSource() }, indication = null) {
                            val next = if (on) mask and bit.inv() else mask or bit
                            if (Integer.bitCount(next and 0x0F) < 2) {
                                Toast.makeText(ctx, R.string.min_two_modes, Toast.LENGTH_SHORT).show()
                            } else {
                                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                // 循环里包含「关闭」时，要同时打开耳机的"允许关闭"开关
                                if (mode == ListeningMode.OFF) onControl(Aap.Ctl.ALLOW_OFF_OPTION, if (on) 2 else 1, 0)
                                onControl(Aap.Ctl.LISTENING_MODE_CONFIGS, next and 0x0F, 0)
                            }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    ModeIcon(mode, tint, Modifier.size(24.dp))
                    Spacer(Modifier.height(Ds.s2))
                    ModeLabel(mode, on, tint)
                }
            }
        }
    }
    Hint(stringResource(R.string.hold_hint))
}

// ───────────────────────── 关于耳机 ─────────────────────────

@Composable
private fun AboutContent(state: UiState, onRename: ((String) -> Unit)?) {
    val p = LocalPalette.current
    val info = state.aap.info
    val c = state.aap.connection
    var renaming by remember { mutableStateOf(false) }

    if (renaming && info != null && onRename != null) {
        RenameDialog(info.name.orEmpty(), onDismiss = { renaming = false }) { onRename(it); renaming = false }
    }

    Spacer(Modifier.height(Ds.s4))
    if (state.updateAvailable) {
        Panel(Modifier.padding(horizontal = Ds.Margin).padding(bottom = Ds.s3)) {
            Row(Modifier.padding(Ds.s5)) {
                Box(Modifier.padding(top = Ds.s1)) { UpdateBadge() }
                Spacer(Modifier.width(Ds.s3))
                Column {
                    Text(stringResource(R.string.fw_available, state.latestFirmware.orEmpty()), style = Ds.Title, color = p.ink)
                    Spacer(Modifier.height(Ds.s1))
                    Text(
                        stringResource(R.string.fw_note),
                        style = Ds.Body, color = p.ink2,
                    )
                }
            }
        }
    }
    if (info == null) {
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Text(
                if (c is AapConnection.Connected) stringResource(R.string.reading_info) else stringResource(R.string.info_placeholder),
                modifier = Modifier.padding(Ds.s5),
                style = Ds.Body,
                color = p.ink2,
            )
        }
    } else {
        val modelName = modelLabel(AirPodsModels.nameOf(info.modelNumber))
        val rows = buildList<@Composable () -> Unit> {
            fun row(@StringRes label: Int, value: String?, secondary: String? = null) {
                if (!value.isNullOrBlank()) add { InfoRow(stringResource(label), value, secondary) }
            }
            if (onRename != null) add { LinkRow(stringResource(R.string.info_name), info.name.orEmpty()) { renaming = true } }
            else row(R.string.info_name, info.name)
            row(R.string.info_model_name, modelName)
            row(R.string.info_model_number, info.modelNumber)
            row(R.string.info_serial, info.serial)
            row(R.string.info_serial_left, info.leftSerial)
            row(R.string.info_serial_right, info.rightSerial)
            row(R.string.info_firmware, info.firmware ?: info.firmwareInternal, info.firmwareInternal.takeIf { info.firmware != null })
            row(R.string.info_case_firmware, info.caseFirmware, info.caseFirmwareInternal.takeIf { it != info.caseFirmware })
            if (c is AapConnection.Connected) row(R.string.info_bt_address, c.address)
        }
        Panel(Modifier.padding(horizontal = Ds.Margin)) { Rows(rows) }
        Hint(stringResource(R.string.tap_to_copy))
    }
}

// ───────────────────────── 调试日志 ─────────────────────────

@Composable
private fun LogsContent(flow: StateFlow<List<String>>, onClear: () -> Unit) {
    // 日志只在这一页读：别的页面不会因为多了一行日志而重画
    val logs by flow.collectAsStateWithLifecycle()
    val empty = stringResource(R.string.logs_empty)
    val text = remember(logs, empty) { logs.takeLast(150).joinToString("\n").ifEmpty { empty } }
    val p = LocalPalette.current
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf(
            {
                BaseRow(stringResource(R.string.copy_all), onClick = {
                    clipboard.setText(AnnotatedString(logs.joinToString("\n")))
                    Toast.makeText(ctx, R.string.logs_copied, Toast.LENGTH_SHORT).show()
                }) {}
            },
            { BaseRow(stringResource(R.string.clear), onClick = onClear, titleColor = p.danger) {} },
        ))
    }
    Hint(stringResource(R.string.logs_hint))
    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        SelectionContainer {
            Text(
                text,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(Ds.s5),
                style = Ds.Foot,
                fontFamily = FontFamily.Monospace,
                color = p.ink2,
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, secondary: String?) {
    val copied = stringResource(R.string.copied_fmt, label)
    val p = LocalPalette.current
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable {
                clipboard.setText(AnnotatedString(value))
                Toast.makeText(ctx, copied, Toast.LENGTH_SHORT).show()
            }
            .heightIn(min = Ds.Row)
            .padding(horizontal = Ds.s5, vertical = Ds.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Ds.Body, color = p.ink, maxLines = 1)
        Spacer(Modifier.width(Ds.s4))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(value, style = Ds.Body, color = p.ink2, textAlign = TextAlign.End)
            if (secondary != null) Text(secondary, style = Ds.Foot, color = p.ink3)
        }
    }
}

// ───────────────────────── 对话框 ─────────────────────────

@Composable
fun PodsDialog(
    title: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
    /** 确认按钮用红色：删除、清空这类操作 */
    danger: Boolean = false,
    content: @Composable () -> Unit,
) {
    val p = LocalPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ds.CardShape,
        containerColor = p.surface,
        title = { Text(title, style = Ds.Title) },
        text = content,
        confirmButton = {
            TextButton(enabled = confirmEnabled, onClick = onConfirm) { Text(confirm, style = Ds.Body, fontWeight = FontWeight.SemiBold, color = if (!confirmEnabled) p.ink3 else if (danger) p.danger else p.ink) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), style = Ds.Body, color = p.ink2) } },
    )
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    // 耳机名称最多 32 字节左右，这里按字节数限制
    val valid = text.isNotBlank() && text.trim().toByteArray().size <= 32
    PodsDialog(
        title = stringResource(R.string.rename_title),
        confirm = stringResource(R.string.save),
        onDismiss = onDismiss,
        onConfirm = { onConfirm(text.trim()) },
        confirmEnabled = valid && text.trim() != current,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            isError = !valid,
            shape = Ds.SmallShape,
            supportingText = { Text(stringResource(R.string.rename_note), style = Ds.Foot) },
        )
    }
}
