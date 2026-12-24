package com.yin.podsdroid.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.yin.podsdroid.KeepAlive
import com.yin.podsdroid.LastPlace
import com.yin.podsdroid.MapApp
import com.yin.podsdroid.Place
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.ble.CaseRing
import com.yin.podsdroid.ble.Nearness
import com.yin.podsdroid.ble.Trend

/** 「查找」：让耳机或充电盒响，看上次断开时在哪。寻找和响铃时整页只留要找的那一个，见 [FindArt] */
@Composable
fun FindPage(state: UiState, actions: PodsActions, onBack: () -> Unit) {
    val ring = state.caseRing
    val busy = state.finding || ring.active
    val ringing = ring as? CaseRing.Ringing
    val scene = FindScene(
        target = if (state.finding) FindTarget.BUDS else FindTarget.CASE,
        phase = when {
            state.finding || ringing != null -> FindPhase.RING
            ring == CaseRing.Searching || ring == CaseRing.Lost -> FindPhase.SEARCH
            else -> FindPhase.IDLE
        },
        closeness = ringing?.nearness?.closeness ?: 0f,
        beat = ringing?.beat ?: 0,
        beside = ringing?.nearness == Nearness.VERY_NEAR,
        lost = ring == CaseRing.Lost,
        budsLinked = state.budsLinked,
        hasCase = state.caseHasSpeaker,
        pro = AirPodsModels.isPro(state.aap.info?.modelNumber ?: state.knownCase?.model),
    )
    // 停下后也重新准备，再点一次一样快
    LifecycleResumeEffect(state.bluetoothOn, state.caseHasSpeaker, state.knownCase, busy) {
        if (state.caseHasSpeaker && !busy) actions.prepareCase(true)
        onPauseOrDispose { actions.prepareCase(false) }
    }
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val top = statusBar + Ds.s2 + Ds.Row
        // 横屏或小屏时文字往上让，不和停止按钮叠在一起
        // 没有信号时停止按钮上面还有一张上次位置的卡片，先把地方留好，免得到时候画面跳动
        val place = shownPlace(state)
        val card = if (place != null && state.caseHasSpeaker) Ds.s3 + with(density) { 72.sp.toDp() } else 0.dp
        val words = minOf(maxHeight * 0.7f, maxHeight - navBar - Ds.s5 - Ds.Row - card - with(density) { 96.sp.toDp() })
        // 设计稿宽 393，画面区高 500；更小的屏幕等比缩小
        val unit = minOf(maxWidth / 393.dp, (words - top) / 500.dp).coerceIn(0.1f, 1.2f)
        var cardsTop by remember { mutableFloatStateOf(0f) }
        FindArt(scene, layout = {
            with(density) {
                val bar = top.toPx()
                FindLayout(
                    top = bar, bottom = words.toPx() - 16 * unit * density.density,
                    idleY = lerp(bar, cardsTop, 0.44f), busyY = lerp(bar, words.toPx(), 0.47f), unit = unit * density.density,
                )
            }
        }, Modifier.fillMaxSize())

        Column(
            Modifier.fillMaxSize().padding(top = top).verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight - top).padding(bottom = navBar + Ds.s5),
            // 屏幕多出来的高度，三成多给图案，其余留在卡片下面
            verticalArrangement = Arrangement.aligned(BiasAlignment.Vertical(-0.3f)),
        ) {
            Spacer(Modifier.height(230.dp * unit))
            AnimatedVisibility(
                !busy, Modifier.onGloballyPositioned { cardsTop = it.positionInRoot().y },
                enter = fadeIn(tween(260, 120)) + slideInVertically(tween(380, 60, FastOutSlowInEasing)) { it / 4 },
                exit = fadeOut(tween(140)) + slideOutVertically(tween(260)) { it / 4 },
            ) {
                Column {
                    Panel(Modifier.padding(horizontal = Ds.Margin)) {
                        Rows(buildList {
                            add { BudsRow(state, actions.find) }
                            // 充电盒没有扬声器的型号，整行都不出现
                            if (state.caseHasSpeaker) add { CaseRow(ring, actions.ringCase) }
                        })
                    }
                    Caption(stringResource(R.string.place_caption))
                    PlacePanel(state, actions)
                }
            }
        }

        AnimatedVisibility(
            busy, Modifier.fillMaxWidth().padding(top = words), enter = fadeIn(tween(260, 160)), exit = fadeOut(tween(120)),
        ) { Words(state) }
        AnimatedVisibility(
            busy, Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(220, 120)) + slideInVertically(tween(320, 80, FastOutSlowInEasing)) { it / 2 },
            exit = fadeOut(tween(120)),
        ) {
            Column {
                AnimatedVisibility(ring == CaseRing.Lost && place != null, enter = fadeIn(tween(260)), exit = fadeOut(tween(120))) {
                    Panel(Modifier.padding(horizontal = Ds.Margin)) { place?.let { PlaceRow(it, actions) } }
                }
                StopButton(navBar) { if (state.finding) actions.find(false) else actions.ringCase(false) }
            }
        }
        SubPageBar(stringResource(R.string.find_title), onBack, Modifier.padding(top = statusBar))
    }
}

private val UiState.budsLinked get() = linked == true || aap.connection is AapConnection.Connected

/** 图案下面的一句话：现在怎样、接下来做什么 */
@Composable
private fun Words(state: UiState) {
    val p = LocalPalette.current
    val now = when {
        state.finding -> R.string.find_ringing to R.string.find_ringing_note
        else -> {
            val ring = state.caseRing as? CaseRing.Ringing
            when {
                state.caseRing == CaseRing.Lost -> R.string.find_lost to R.string.find_lost_note
                ring == null -> R.string.find_searching to R.string.find_searching_note
                // 已经很近了，靠声音找更快，不再管走近走远
                ring.nearness == Nearness.VERY_NEAR -> R.string.find_very_near to R.string.find_very_near_note
                ring.nearness == Nearness.NEAR -> R.string.find_near to R.string.find_near_note
                // 走动时先说走对没有；远近看图案的大小就知道
                ring.trend == Trend.CLOSER -> R.string.find_closer to R.string.find_closer_note
                ring.trend == Trend.AWAY -> R.string.find_away to R.string.find_away_note
                ring.nearness == Nearness.AROUND -> R.string.find_around to R.string.find_around_note
                else -> R.string.find_far to R.string.find_far_note
            }
        }
    }
    // 停下后文字淡出的这段时间里，内容保持不变
    val busy = state.finding || state.caseRing.active
    var shown by remember { mutableStateOf(now) }
    if (busy) shown = now
    AnimatedContent(shown, transitionSpec = { fadeIn(tween(200, 90)) togetherWith fadeOut(tween(90)) }, label = "words") { (title, note) ->
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Ds.s8).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(title), style = Ds.Num, color = p.ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Ds.s1))
            Text(stringResource(note), style = Ds.Body, color = p.ink2, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun StopButton(navBar: Dp, onClick: () -> Unit) {
    val p = LocalPalette.current
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s3, bottom = navBar + Ds.s5)) {
        Box(Modifier.fillMaxWidth().height(Ds.Row).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.stop), style = Ds.Title, color = p.ink)
        }
    }
}

@Composable
private fun BudsRow(state: UiState, onFind: (Boolean) -> Boolean) {
    val ctx = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    RingRow(
        stringResource(R.string.find_buds),
        stringResource(if (state.budsLinked) R.string.connected else R.string.not_connected),
        enabled = state.budsLinked,
    ) { confirm = true }
    if (confirm) {
        PodsDialog(
            title = stringResource(R.string.find_buds_q),
            confirm = stringResource(R.string.find_ring),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                if (!onFind(true)) Toast.makeText(ctx, R.string.find_no_audio, Toast.LENGTH_SHORT).show()
            },
        ) { Text(stringResource(R.string.find_warning), style = Ds.Body) }
    }
}

@Composable
private fun CaseRow(ring: CaseRing, onRing: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    // 扫描要这两项权限；首次引导时没给的话，点响铃时再问一次
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onRing(true) }
    RingRow(
        stringResource(R.string.find_case),
        // 平时不写说明，没响成时才说原因
        when ((ring as? CaseRing.Ended)?.reason) {
            CaseRing.Reason.NOT_FOUND -> R.string.find_case_not_found
            CaseRing.Reason.NEAR_OWNER -> R.string.find_case_near_owner
            CaseRing.Reason.BLUETOOTH_OFF -> R.string.find_bt_off
            CaseRing.Reason.NO_PERMISSION -> R.string.find_no_permission
            CaseRing.Reason.LOCATION_OFF -> R.string.find_location_off
            CaseRing.Reason.FAILED -> R.string.find_case_failed
            CaseRing.Reason.UNKNOWN -> R.string.find_case_unknown
            null -> null
        }?.let { stringResource(it) },
        enabled = true,
    ) {
        if (LastPlace.hasForeground(ctx) && granted(ctx, Manifest.permission.BLUETOOTH_SCAN)) onRing(true)
        else ask.launch(arrayOf(
            Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
        ))
    }
}

/** 左边标题和说明（可以没有），右边一个「响铃」按钮；不能用时整行变灰 */
@Composable
private fun RingRow(title: String, note: String?, enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    BaseRow(title, onClick = onClick.takeIf { enabled }, titleColor = if (enabled) p.ink else p.ink3, note = note) {
        Box(
            Modifier.height(36.dp).background(if (enabled) p.ink else p.track, Ds.FullShape).padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.find_ring), style = Ds.Label, color = if (enabled) p.onInk else p.ink2) }
    }
}

/** 可以给用户看的上次位置：开关关了，或者权限被收回，就不显示 */
@Composable
private fun shownPlace(state: UiState): Place? {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(LastPlace.canRecord(ctx)) }
    // 权限可能刚在系统设置里改过，回来时重新读
    LifecycleResumeEffect(Unit) { allowed = LastPlace.canRecord(ctx); onPauseOrDispose {} }
    return state.place?.takeIf { state.settings.recordPlace && allowed }
}

/** 上次位置：地名和时间，点一下在地图里打开。装了几个地图时让用户选 */
@Composable
private fun PlaceRow(place: Place, actions: PodsActions) {
    val ctx = LocalContext.current
    val label = stringResource(R.string.place_marker)
    var choices by remember { mutableStateOf(emptyList<MapApp>()) }
    fun open(app: MapApp?) {
        if (!MapApp.open(ctx, app, place, label)) Toast.makeText(ctx, R.string.place_no_map, Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(place) { if (place.name == null) actions.resolvePlaceName() }
    BaseRow(
        place.name ?: place.coordinates(), note = stringResource(R.string.place_time, placeTime(ctx, place.at)),
        onClick = {
            val maps = MapApp.installed(ctx)
            if (maps.size > 1) choices = maps else open(maps.firstOrNull())
        },
    ) { Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = LocalPalette.current.ink3) }
    if (choices.isNotEmpty()) MapDialog(choices, { choices = emptyList() }) { choices = emptyList(); open(it) }
}

private val MAP_ICON = 36.dp

@Composable
private fun MapDialog(maps: List<MapApp>, onDismiss: () -> Unit, onPick: (MapApp) -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { MAP_ICON.roundToPx() }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ds.CardShape,
        containerColor = p.surface,
        title = { Text(stringResource(R.string.map_choose), style = Ds.Title) },
        text = {
            Column {
                maps.forEach { map ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Ds.Row).clip(Ds.SmallShape).clickable(role = Role.Button) { onPick(map) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 用手机上装的那个 App 自己的图标，和桌面上的一样
                        val icon = remember(map) {
                            runCatching { ctx.packageManager.getApplicationIcon(map.pkg).toBitmap(px, px).asImageBitmap() }.getOrNull()
                        }
                        if (icon != null) Image(icon, null, Modifier.size(MAP_ICON))
                        Spacer(Modifier.width(Ds.s3))
                        Text(stringResource(map.label), style = Ds.Body, color = p.ink)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), style = Ds.Body, color = p.ink2) } },
    )
}

@Composable
private fun PlacePanel(state: UiState, actions: PodsActions) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    // 权限可能刚在系统设置里改过，回来时重新读
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val allowed = remember(tick) { LastPlace.canRecord(ctx) }
    val on = state.settings.recordPlace && allowed
    val alwaysOption = remember { ctx.packageManager.backgroundPermissionOptionLabel.toString() }
    val activity = LocalActivity.current
    var explain by remember { mutableStateOf(false) }
    // 拒绝过两次后系统不再弹窗，申请会直接失败；这时只能请用户自己去系统设置里开
    var blocked by remember { mutableStateOf(false) }
    var couldAsk by remember { mutableStateOf(false) }
    val askAlways = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
        if (LastPlace.canRecord(ctx)) actions.recordPlace(true)
        else blocked = !couldAsk && !canAskAgain(activity, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }
    val askWhileUsing = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick++
        // 「始终允许」只能在有了「使用时允许」之后单独申请
        if (LastPlace.canRecord(ctx)) actions.recordPlace(true)
        else if (LastPlace.hasForeground(ctx)) explain = true
        else blocked = !couldAsk && !canAskAgain(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    val place = state.place

    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(buildList<@Composable () -> Unit> {
            if (on && place != null) add { PlaceRow(place, actions) }
            if (on && place == null) add {
                BaseRow(stringResource(R.string.place_empty), titleColor = p.ink2, note = stringResource(R.string.place_empty_note)) {}
            }
            add {
                // 系统设置页里那个选项的叫法各家不同，用系统给的
                val note = if (allowed) null else stringResource(R.string.place_need_permission, alwaysOption)
                ToggleRow(stringResource(R.string.place_record), on, note) { want ->
                    when {
                        !want -> actions.recordPlace(false)
                        LastPlace.canRecord(ctx) -> actions.recordPlace(true)
                        LastPlace.hasForeground(ctx) -> explain = true
                        else -> {
                            couldAsk = canAskAgain(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
                            askWhileUsing.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }
                    }
                }
            }
        })
    }
    if (explain) {
        PodsDialog(
            title = stringResource(R.string.place_always_q),
            confirm = stringResource(R.string.go_settings),
            onDismiss = { explain = false },
            onConfirm = {
                explain = false
                couldAsk = canAskAgain(activity, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                askAlways.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            },
        ) { Text(stringResource(R.string.place_always_body, alwaysOption), style = Ds.Body) }
    }
    if (blocked) {
        PodsDialog(
            title = stringResource(R.string.place_blocked_q),
            confirm = stringResource(R.string.go_settings),
            onDismiss = { blocked = false },
            onConfirm = { blocked = false; KeepAlive.openAppDetails(ctx) },
        ) { Text(stringResource(R.string.place_blocked_body, alwaysOption), style = Ds.Body) }
    }
}

private fun canAskAgain(activity: Activity?, permission: String) =
    activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)

private fun granted(ctx: Context, permission: String) =
    ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

/** 今天 18:32、昨天 09:05、12月20日 14:00 */
internal fun placeTime(ctx: Context, at: Long): String {
    val day = DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS)
    return "$day ${DateUtils.formatDateTime(ctx, at, DateUtils.FORMAT_SHOW_TIME)}"
}
