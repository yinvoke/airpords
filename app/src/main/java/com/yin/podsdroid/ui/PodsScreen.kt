package com.yin.podsdroid.ui

import android.provider.Settings
import android.content.Intent
import com.yin.podsdroid.notify.ConnectPopup
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import android.os.SystemClock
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.aap.PodPlacement

/** 耳机报的降噪模式要保持这么久不变才显示，过滤放回充电盒时的来回跳变 */
private const val MODE_SETTLE_MS = 1000L

private enum class Page { Main, Audio, Gestures, Equalizer, Background, About, Faq, Support, Version, Logs }

/** 界面能发出的全部操作 */
class PodsActions(
    val reconnect: () -> Unit,
    val listeningMode: (ListeningMode) -> Unit,
    val control: (Int, Int, Int) -> Unit,
    /** 均衡器：低 / 中 / 高频 0..100 */
    val eq: (Int, Int, Int) -> Unit,
    val rename: (String) -> Unit,
    /** 开始 / 停止播放查找提示音；返回 false 表示没法播放 */
    val find: (Boolean) -> Boolean,
    val clearLogs: () -> Unit,
    val batteryNotification: (Boolean) -> Unit,
    val connectPopup: (Boolean) -> Unit,
    val lowBattery: (Boolean) -> Unit,
    val debug: (Boolean) -> Unit,
    /** 在最近任务中隐藏 */
    val hideRecents: (Boolean) -> Unit,
    val checkUpdate: () -> Unit,
    /** 在系统蓝牙里取消配对这副耳机；返回 false 表示要用户自己去系统设置里删 */
    val forget: () -> Boolean,
    /** 清空 App 的全部数据和权限 */
    val reset: () -> Unit,
)

@Composable
fun PodsScreen(state: UiState, logs: StateFlow<List<String>>, actions: PodsActions) {
    val p = LocalPalette.current
    var page by rememberSaveable { mutableStateOf(Page.Main) }
    val mainScroll = rememberScrollState()
    val connected = state.aap.connection is AapConnection.Connected

    BackHandler(page != Page.Main) { page = when (page) {
        Page.Faq -> Page.Version
        Page.Equalizer -> Page.Audio
        else -> Page.Main
    } }
    // 这几页只有连着耳机才有意义，断开了就回主页
    LaunchedEffect(connected) { if (!connected && page in setOf(Page.Audio, Page.Gestures, Page.Equalizer, Page.About)) page = Page.Main }
    val debug = state.settings.debug
    LaunchedEffect(debug) { if (!debug && page == Page.Logs) page = Page.Main }

    Box(Modifier.fillMaxSize().background(p.background)) {
        AnimatedContent(page, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "page") { current ->
            val back = { page = Page.Main }
            when (current) {
                Page.Main -> MainPage(state, mainScroll, actions) { page = it }
                Page.Gestures -> SubPage("控制与手势", back) { GesturesContent(state, actions.control) }
                Page.Audio -> SubPage("音频与路径", back) { AudioContent(state, actions.control) { page = Page.Equalizer } }
                Page.Equalizer -> SubPage("均衡器", { page = Page.Audio }) { EqualizerContent(state.aap.eq, actions.eq) }
                Page.Background -> SubPage("弹窗与通知", back) { BackgroundContent(state, actions) }
                Page.About -> SubPage("关于设备", back) { AboutContent(state, actions.rename.takeIf { connected }, actions.forget, back) }
                Page.Faq -> SubPage("常见问题", { page = Page.Version }) { FaqContent() }
                Page.Support -> SubPage("支持作者", back) { SupportContent() }
                Page.Version -> SubPage("其他", back) { VersionContent(state, actions) { page = Page.Faq } }
                Page.Logs -> SubPage("调试日志", back) { LogsContent(logs, actions.clearLogs) }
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
    actions: PodsActions,
    onOpen: (Page) -> Unit,
) {
    val info = state.aap.info
    val connected = state.aap.connection is AapConnection.Connected
    val connecting = state.aap.connection is AapConnection.Connecting
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // 只有用户自己下拉才显示刷新圈；自动连接时页面上已经有"连接中"的状态了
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
        onRefresh = { pulled = true; actions.reconnect() },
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
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(top = statusBar, bottom = navBar + Ds.s8)) {
            Header(state)
            Stage(state)
            if (!connected) StatusPanel(state, actions.reconnect)
            if (connected && AirPodsModels.supportsAnc(info?.modelNumber)) ModeDock(state, actions.listeningMode, actions.control)
            if (connected) {
                DevicePanel(state, actions.find, onOpen)
            }
            Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s3)) {
                Rows(buildList {
                    if (connected) add {
                        LinkRow(
                            "关于设备",
                            value = info?.firmware ?: info?.firmwareInternal,
                            badge = if (state.updateAvailable) ({ UpdateBadge() }) else null,
                        ) { onOpen(Page.About) }
                    }
                    add {
                        // 开了连接弹窗但没给悬浮窗权限：在入口上提醒一下
                        LinkRow("弹窗与通知", "悬浮窗未开启".takeIf { state.settings.connectPopup && !overlay }) { onOpen(Page.Background) }
                    }
                    add { LinkRow("支持作者") { onOpen(Page.Support) } }
                    add { LinkRow("其他", "点击更新".takeIf { state.newAppVersion != null }) { onOpen(Page.Version) } }
                    if (state.settings.debug) add { LinkRow("调试日志") { onOpen(Page.Logs) } }
                })
            }
        }
    }
}

/** 设备名 + 状态。主页和连接弹窗共用 */
@Composable
fun Header(state: UiState) {
    val p = LocalPalette.current
    val info = state.aap.info
    val title = info?.name ?: state.pairedDevice ?: "AirPods"
    val model = (AirPodsModels.nameOf(info?.modelNumber) ?: state.ble?.modelName)?.substringBefore(" (")
    val (dot, status) = when {
        !state.bluetoothOn -> p.danger to "蓝牙已关闭"
        else -> when (state.aap.connection) {
            is AapConnection.Connected -> p.on to "已连接"
            is AapConnection.Connecting -> p.ink3 to "连接中"
            is AapConnection.Failed -> p.danger to "连接失败"
            AapConnection.Idle -> p.ink3 to if (state.pairedDevice == null) "未配对" else "未连接"
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Ds.Margin).padding(top = Ds.s6),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = Ds.Title, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(Ds.s1))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(Ds.Dot).background(dot, Ds.FullShape))
            Spacer(Modifier.width(Ds.s2))
            Text(listOfNotNull(model, status).joinToString(" · "), style = Ds.Label, color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ───────────────────────── 展台 + 电量 ─────────────────────────

/** @param dim 没戴在耳朵上：图标变灰 */
private data class PodView(val level: Int?, val charging: Boolean, val sub: String?, val dim: Boolean = false)

/** 展台 + 三项电量。主页和连接弹窗共用 */
@Composable
fun Stage(state: UiState, inCard: Boolean = false) {
    val aapBat = state.aap.battery
    val ble = state.ble
    val ear = state.aap.ear

    // 入耳状态：优先 AAP（按 BLE 的主耳信息映射左右），否则用 BLE
    val primaryLeft = ble?.primaryIsLeft ?: true
    fun earLabel(isLeft: Boolean): String? {
        if (ear != null) {
            val pl = if (isLeft == primaryLeft) ear.primary else ear.secondary
            return pl.takeIf { it != PodPlacement.UNKNOWN }?.label
        }
        if (ble != null) return if (if (isLeft) ble.leftInEar else ble.rightInEar) "佩戴中" else null
        return null
    }
    fun pod(level: Int?, charging: Boolean, isLeft: Boolean) =
        PodView(level, charging, "充电中".takeIf { charging && level != null }, dim = earLabel(isLeft).let { it != null && it != "佩戴中" })

    val left = pod(aapBat?.left?.level ?: ble?.left, aapBat?.left?.charging ?: ble?.leftCharging ?: false, true)
    val right = pod(aapBat?.right?.level ?: ble?.right, aapBat?.right?.charging ?: ble?.rightCharging ?: false, false)
    val caseLevel = aapBat?.case?.level ?: ble?.case
    val caseCharging = aapBat?.case?.charging ?: ble?.caseCharging ?: false
    val case = PodView(
        caseLevel, caseCharging,
        when {
            caseLevel == null -> "未连接"
            caseCharging -> "充电中"
            ble?.lidOpen == true -> "已开盖"
            else -> null
        },
    )
    val noData = left.level == null && right.level == null && caseLevel == null
    val sys = state.systemBattery

    val pro = AirPodsModels.isPro(state.aap.info?.modelNumber)
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(horizontal = Ds.s2, vertical = Ds.s6)) {
            if (noData && sys != null) {
                Readout("耳机", PodView(sys, false, "系统记录"), if (pro) R.drawable.ic_pods_pro_pair else R.drawable.ic_pods_pair, Modifier.weight(1f))
            } else {
                Readout("左耳", left, if (pro) R.drawable.ic_pod_pro_left else R.drawable.ic_pod_left, Modifier.weight(1f))
                Readout("右耳", right, if (pro) R.drawable.ic_pod_pro_right else R.drawable.ic_pod_right, Modifier.weight(1f))
                Readout("充电盒", case, if (pro) R.drawable.ic_case_pro else R.drawable.ic_case, Modifier.weight(1f))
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
        Text(listOfNotNull(label, pod.sub).joinToString(" · "), style = Ds.Label, color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ───────────────────────── 未连接时的状态卡片 ─────────────────────────

@Composable
private fun StatusPanel(state: UiState, onReconnect: () -> Unit) {
    val p = LocalPalette.current
    var details by rememberSaveable { mutableStateOf(false) }
    val c = state.aap.connection
    val (title, body) = when {
        !state.bluetoothOn -> "蓝牙已关闭" to "打开蓝牙后会自动连接耳机。"
        c is AapConnection.Failed -> "无法连接耳机" to "请确认耳机已连接这台手机并能播放声音，然后再试一次。如果耳机正连着其他设备，先在蓝牙设置里切换回来。"
        c is AapConnection.Connecting -> "正在连接…" to "请稍候。"
        state.pairedDevice == null -> "尚未配对 AirPods" to "请先在「设置」>「蓝牙」中配对耳机。"
        else -> "耳机未连接" to "打开充电盒盖或戴上耳机，连接后会自动显示。"
    }
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s6)) {
        Column(Modifier.padding(Ds.s5)) {
            Text(title, style = Ds.Title, color = p.ink)
            Spacer(Modifier.height(Ds.s1))
            Text(body, style = Ds.Body, color = p.ink2)
            if (details && c is AapConnection.Failed) {
                Spacer(Modifier.height(Ds.s2))
                Text(c.reason, style = Ds.Foot, fontFamily = FontFamily.Monospace, color = p.ink2)
            }
            if (state.bluetoothOn && state.pairedDevice != null && c !is AapConnection.Connecting) {
                Spacer(Modifier.height(Ds.s4))
                PrimaryButton(if (c is AapConnection.Failed) "重试" else "立即连接", onClick = onReconnect)
            }
            if (c is AapConnection.Failed) {
                Box(
                    Modifier.fillMaxWidth().padding(top = Ds.s1).height(48.dp).clip(Ds.FullShape).clickable { details = !details },
                    contentAlignment = Alignment.Center,
                ) { Text(if (details) "收起详情" else "查看详情", style = Ds.Label, color = p.ink2) }
            }
        }
    }
}

// ───────────────────────── 聆听模式 ─────────────────────────

private val ListeningMode.description: String
    get() = when (this) {
        ListeningMode.OFF -> "关闭降噪和通透"
        ListeningMode.TRANSPARENCY -> "让外界声音进来，方便留意周围环境"
        ListeningMode.ADAPTIVE -> "根据环境自动调节降噪强度"
        ListeningMode.ANC -> "隔绝外界噪声"
    }

// 与 iPhone 一致的顺序
private val modeOrder = listOf(ListeningMode.OFF, ListeningMode.TRANSPARENCY, ListeningMode.ADAPTIVE, ListeningMode.ANC)

@Composable
private fun ModeDock(state: UiState, onListeningMode: (ListeningMode) -> Unit, onControl: (Int, Int, Int) -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val controls = state.aap.controls
    val reported = controls[Aap.Ctl.LISTENING_MODE]?.let(ListeningMode::of)
    // 耳机放回充电盒、取出来时会连着报好几次模式，选中块会左右横跳：
    // 耳机报的新模式要稳定一会儿才显示；第一次读到、或者是用户自己点的，马上显示
    var current by remember { mutableStateOf(reported) }
    LaunchedEffect(reported) {
        if (reported == current) return@LaunchedEffect
        if (current != null) delay(MODE_SETTLE_MS)
        current = reported
    }

    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s6)) {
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
                                if (!on) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    current = mode
                                    onListeningMode(mode)
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ModeIcon(mode, tint, Modifier.size(24.dp))
                        Spacer(Modifier.height(Ds.s2))
                        Text(mode.label, style = Ds.Label, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = tint)
                    }
                }
            }
        }
        AnimatedVisibility(current == ListeningMode.ADAPTIVE) {
            val remote = controls[Aap.Ctl.AUTO_ANC_STRENGTH]
            var slider by remember(remote) { mutableFloatStateOf((remote ?: 50).toFloat()) }
            Column(Modifier.padding(start = Ds.s5, end = Ds.s5, top = Ds.s2, bottom = Ds.s4)) {
                PodsSlider(slider, 0f..100f, onChange = { slider = it }) {
                    onControl(Aap.Ctl.AUTO_ANC_STRENGTH, slider.toInt(), 0)
                }
                Row {
                    Text("更多环境声", style = Ds.Foot, color = p.ink2, modifier = Modifier.weight(1f))
                    Text("更少环境声", style = Ds.Foot, color = p.ink2)
                }
            }
        }
    }
    Hint(current?.description ?: "正在读取当前模式…")
}

// ───────────────────────── 音频 ─────────────────────────

private data class Toggle(
    val id: Int,
    val title: String,
    /** 耳机没上报这个值时的默认显示 */
    val default: Boolean,
    /** 只有耳机上报过这个设置才显示（说明该型号 / 固件支持） */
    val onlyIfReported: Boolean,
    val note: String? = null,
)

// 顺序、名称、说明都跟 Mac「音频与路径」里的一致
private val volumeToggles = listOf(
    Toggle(Aap.Ctl.ADAPTIVE_VOLUME, "个性化音量", false, true, "根据所处环境调整媒体音量"),
    Toggle(Aap.Ctl.CONVERSATION_DETECT, "对话感知", false, false, "开始与他人讲话时降低媒体音量并减少背景噪声。"),
)
private val earToggle = Toggle(Aap.Ctl.EAR_DETECTION, "自动人耳检测", true, false)
private val tailToggles = listOf(
    Toggle(Aap.Ctl.SLEEP_DETECTION, "入睡时暂停媒体", false, true),
    Toggle(Aap.Ctl.IN_CASE_TONE, "启用充电盒声音", true, false),
)

@Composable
private fun AudioContent(state: UiState, onControl: (Int, Int, Int) -> Unit, onEq: () -> Unit) {
    val controls = state.aap.controls
    fun rows(toggles: List<Toggle>) = buildList<@Composable () -> Unit> {
        for (s in toggles) {
            if (s.onlyIfReported && s.id !in controls) continue
            add {
                val checked = controls[s.id]?.let { it == 1 } ?: s.default
                ToggleRow(s.title, checked, s.note) { onControl(s.id, if (it) 1 else 2, 0) }
            }
        }
    }
    // 分组跟 Mac 一样：每组一张卡片
    val groups = buildList {
        add(rows(volumeToggles) + listOfNotNull<@Composable () -> Unit>(
            state.aap.eq?.let { eq -> { LinkRow("均衡器", if (eq.flat) "推荐" else "自定义", onClick = onEq) } },
        ))
        add(rows(listOf(earToggle)))
        add(listOf<@Composable () -> Unit>({
            ChoiceRow(
                "麦克风",
                options = listOf(0 to "自动切换", 2 to "始终用左耳", 1 to "始终用右耳"),
                selected = controls[Aap.Ctl.MIC_MODE] ?: 0,
            ) { onControl(Aap.Ctl.MIC_MODE, it, 0) }
        }))
        tailToggles.forEach { add(rows(listOf(it))) }
    }.filter { it.isNotEmpty() }
    Caption("音频")
    groups.forEachIndexed { i, group ->
        Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = if (i == 0) 0.dp else Ds.s3)) { Rows(group) }
    }
}

// ───────────────────────── 音频与路径 / 控制与手势 / 查找 ─────────────────────────

@Composable
private fun DevicePanel(state: UiState, onFind: (Boolean) -> Boolean, onOpen: (Page) -> Unit) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    var confirm by remember { mutableStateOf(false) }
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s6)) {
        Rows(listOf(
            { LinkRow("音频与路径") { onOpen(Page.Audio) } },
            { LinkRow("控制与手势") { onOpen(Page.Gestures) } },
            {
                // 标题和按钮在同一行，说明放在下面占满整行
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { if (state.finding) onFind(false) else confirm = true }
                        .padding(horizontal = Ds.s5, vertical = Ds.s3),
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = Ds.s8), verticalAlignment = Alignment.CenterVertically) {
                        Text("查找耳机", style = Ds.Body, color = p.ink, modifier = Modifier.weight(1f))
                        // 黑色胶囊：这一行是个动作，不是进下一级
                        Box(
                            Modifier.height(Ds.s8).background(if (state.finding) p.danger else p.ink, Ds.FullShape).padding(horizontal = Ds.s4),
                            contentAlignment = Alignment.Center,
                        ) { Text(if (state.finding) "停止" else "播放声音", style = Ds.Label, color = if (state.finding) Color.White else p.onInk) }
                    }
                    Spacer(Modifier.height(Ds.s2))
                    Text(
                        "安卓不支持 Apple 的「查找」网络，无法在地图上定位，只能在耳机连着手机时让耳机响铃。",
                        style = Ds.Label.copy(fontWeight = FontWeight.Normal), color = p.ink2,
                    )
                }
            },
        ))
    }
    if (confirm) {
        PodsDialog(
            title = "播放声音？",
            confirm = "播放",
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                if (!onFind(true)) Toast.makeText(ctx, "耳机未连接音频，无法播放", Toast.LENGTH_SHORT).show()
            },
        ) { Text("声音会逐渐变大。如果正戴着耳机，请先取下。", style = Ds.Body) }
    }
}

/** 有新固件的标记：黑色小圆 + 向上的箭头 */
@Composable
private fun UpdateBadge() {
    val p = LocalPalette.current
    Box(Modifier.size(16.dp).background(p.ink, Ds.FullShape), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.ArrowUpward, "有新版本", Modifier.size(12.dp), tint = p.onInk)
    }
}

// ───────────────────────── 子页面的外壳 ─────────────────────────

@Composable
private fun SubPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(Modifier.fillMaxSize().padding(top = statusBar)) {
        // 返回按钮的可点区域是 48、圆是 40，所以左边距用 16，看起来仍然对齐 20 的页边距
        Box(Modifier.fillMaxWidth().padding(top = Ds.s2).height(Ds.Row).padding(horizontal = Ds.s4)) {
            RoundIcon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", solid = false, modifier = Modifier.align(Alignment.CenterStart), onClick = onBack)
            Text(title, style = Ds.Title, color = p.ink, modifier = Modifier.align(Alignment.Center))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = navBar + Ds.s8), content = content)
    }
}

// ───────────────────────── 控制与手势 ─────────────────────────

@Composable
private fun GesturesContent(state: UiState, onControl: (Int, Int, Int) -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val ctx = LocalContext.current
    val controls = state.aap.controls
    val controls2 = state.aap.controls2

    // 按住耳柄来回切换的模式；耳机没上报时按苹果的出厂默认（通透 + 降噪）显示
    val mask = controls[Aap.Ctl.LISTENING_MODE_CONFIGS]
        ?: (Aap.cycleBit(ListeningMode.TRANSPARENCY) or Aap.cycleBit(ListeningMode.ANC))
    Caption("按住来回切换")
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
                                Toast.makeText(ctx, "至少保留两种模式", Toast.LENGTH_SHORT).show()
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
                    Text(mode.label, style = Ds.Label, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = tint)
                }
            }
        }
    }
    Hint("按住耳柄，在所选模式间循环切换。至少选择两种。")

    // 通话控制：第二个字节 3 = 按一下静音、按两下挂断；2 = 反过来
    val muteOnce = (controls2[Aap.Ctl.CALL_MANAGEMENT] ?: 3) != 2
    Caption("通话控制")
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf(
            // 接听固定是按一下，不能改；跟 Mac 一样灰色显示
            { BaseRow("接听通话") { Text("按一下", style = Ds.Body, color = p.ink3) } },
            {
                ChoiceRow("静音与取消静音", listOf(1 to "按一下", 2 to "按两下"), if (muteOnce) 1 else 2) {
                    onControl(Aap.Ctl.CALL_MANAGEMENT, 0, if (it == 1) 3 else 2)
                }
            },
            {
                ChoiceRow("结束通话", listOf(2 to "按两下", 1 to "按一下"), if (muteOnce) 2 else 1) {
                    onControl(Aap.Ctl.CALL_MANAGEMENT, 0, if (it == 2) 3 else 2)
                }
            },
        ))
    }
}

// ───────────────────────── 关于设备 ─────────────────────────

@Composable
private fun AboutContent(state: UiState, onRename: ((String) -> Unit)?, onForget: () -> Boolean, onDone: () -> Unit) {
    val p = LocalPalette.current
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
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
                    Text("可更新至 ${state.latestFirmware}", style = Ds.Title, color = p.ink)
                    Spacer(Modifier.height(Ds.s1))
                    Text(
                        "安卓手机无法为 AirPods 更新固件。将耳机放入充电盒并接通电源，靠近已联网的 iPhone、iPad 或 Mac，稍后会自动更新。",
                        style = Ds.Body, color = p.ink2,
                    )
                }
            }
        }
    }
    if (info == null) {
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Text(
                if (c is AapConnection.Connected) "正在读取设备信息…" else "连接耳机后显示型号、固件版本和序列号。",
                modifier = Modifier.padding(Ds.s5),
                style = Ds.Body,
                color = p.ink2,
            )
        }
    } else {
        val rows = buildList<@Composable () -> Unit> {
            fun row(label: String, value: String?, secondary: String? = null) {
                if (!value.isNullOrBlank()) add { InfoRow(label, value, secondary) }
            }
            if (onRename != null) add { LinkRow("名称", info.name.orEmpty()) { renaming = true } }
            else row("名称", info.name)
            row("型号名称", AirPodsModels.nameOf(info.modelNumber))
            row("型号", info.modelNumber)
            row("序列号", info.serial)
            row("左耳序列号", info.leftSerial)
            row("右耳序列号", info.rightSerial)
            row("固件版本", info.firmware ?: info.firmwareInternal, info.firmwareInternal.takeIf { info.firmware != null })
            row("充电盒固件版本", info.caseFirmware, info.caseFirmwareInternal.takeIf { it != info.caseFirmware })
            if (c is AapConnection.Connected) row("蓝牙地址", c.address)
        }
        Panel(Modifier.padding(horizontal = Ds.Margin)) { Rows(rows) }
        Hint("轻点一行即可复制")
    }

    var forgetting by remember { mutableStateOf(false) }
    if (forgetting) {
        PodsDialog(
            title = "忽略此设备？",
            confirm = "忽略",
            danger = true,
            onDismiss = { forgetting = false },
            onConfirm = {
                forgetting = false
                if (onForget()) {
                    Toast.makeText(ctx, "已忽略这副耳机", Toast.LENGTH_SHORT).show()
                } else {
                    // 系统不让 App 直接取消配对：带用户去蓝牙设置里手动删
                    Toast.makeText(ctx, "请在蓝牙设置里删除这副耳机", Toast.LENGTH_LONG).show()
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                onDone()
            },
        ) {
            Text(
                "这副耳机会从手机的蓝牙里删除，之后不会再自动连接。想再用的话，需要让耳机进入配对状态后重新配对。",
                style = Ds.Body, color = p.ink2,
            )
        }
    }
    Spacer(Modifier.height(Ds.s6))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf { BaseRow("忽略此设备", onClick = { forgetting = true }, titleColor = p.danger) {} })
    }
}

// ───────────────────────── 调试日志 ─────────────────────────

@Composable
private fun LogsContent(flow: StateFlow<List<String>>, onClear: () -> Unit) {
    // 日志只在这一页读：别的页面不会因为多了一行日志而重画
    val logs by flow.collectAsStateWithLifecycle()
    val text = remember(logs) { logs.takeLast(150).joinToString("\n").ifEmpty { "（空）" } }
    val p = LocalPalette.current
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf(
            {
                BaseRow("复制全部", onClick = {
                    clipboard.setText(AnnotatedString(logs.joinToString("\n")))
                    Toast.makeText(ctx, "已复制日志", Toast.LENGTH_SHORT).show()
                }) {}
            },
            { BaseRow("清空", onClick = onClear, titleColor = p.danger) {} },
        ))
    }
    Hint("和耳机之间收发的数据包，只显示最近 150 条。在「其他」里连点五次「当前版本」可以关闭调试模式。")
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
    val p = LocalPalette.current
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable {
                clipboard.setText(AnnotatedString(value))
                Toast.makeText(ctx, "已复制$label", Toast.LENGTH_SHORT).show()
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
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", style = Ds.Body, color = p.ink2) } },
    )
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    // 耳机名称最多 32 字节左右，这里按字节数限制
    val valid = text.isNotBlank() && text.trim().toByteArray().size <= 32
    PodsDialog(
        title = "重命名耳机",
        confirm = "保存",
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
            supportingText = { Text("新名称会存入耳机，在其他设备上也会同步显示。", style = Ds.Foot) },
        )
    }
}
