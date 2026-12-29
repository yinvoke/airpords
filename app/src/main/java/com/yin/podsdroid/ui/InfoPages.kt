package com.yin.podsdroid.ui

import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.compose.ui.res.stringResource
import com.yin.podsdroid.HomeItem
import com.yin.podsdroid.HomeLayout
import com.yin.podsdroid.R
import com.yin.podsdroid.Settings
import com.yin.podsdroid.ThemeMode
import com.yin.podsdroid.UiState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Image
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.Toast
import android.view.HapticFeedbackConstants
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.yin.podsdroid.LastPlace
import com.yin.podsdroid.notify.ConnectPopup
import com.yin.podsdroid.update.AppUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** App 自己的版本号，如 0.4.0 */
@Composable
fun appVersion(): String {
    val ctx = LocalContext.current
    return remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
}

// ───────────────────────── 其他 ─────────────────────────

/** 「其他」：被移出首页的功能收纳块 + 支持作者、常见问题、问题反馈、自定义主页、语言、版本、更新与实验性功能 */
@Composable
fun ColumnScope.VersionContent(
    state: UiState,
    actions: PodsActions,
    onSupport: () -> Unit,
    onHomeCustom: () -> Unit,
    onOpenHomeItem: (HomeItem) -> Unit,
    onFeedback: () -> Unit,
    onFaq: () -> Unit,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val version = appVersion()
    val debug = state.settings.debug
    val result = state.appUpdate
    var taps by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableLongStateOf(0L) }
    var awaitingLatestToast by remember { mutableStateOf(false) }
    var checkSeen by remember { mutableStateOf(false) }
    LaunchedEffect(state.checkingUpdate, result) {
        if (state.checkingUpdate) {
            if (awaitingLatestToast) checkSeen = true
        } else if (awaitingLatestToast && checkSeen) {
            awaitingLatestToast = false
            checkSeen = false
            if (result is AppUpdate.Result.UpToDate) {
                Toast.makeText(ctx, R.string.already_latest_toast, Toast.LENGTH_SHORT).show()
            }
        }
    }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val overlay = remember(tick) { ConnectPopup.canShow(ctx) }
    val canRecordPlace = remember(tick) { LastPlace.canRecord(ctx) }
    val popupNote = stringResource(R.string.overlay_off).takeIf { state.settings.connectPopup && !overlay }
    val placeNote = stringResource(R.string.place_off).takeIf { state.settings.recordPlace && !canRecordPlace }

    fun open(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Toast.makeText(ctx, R.string.no_browser, Toast.LENGTH_SHORT).show() }
    }

    val featureBlockRows = buildList<@Composable () -> Unit> {
        val s = state.settings
        add {
            val layoutLabel = stringResource(
                when (s.homeLayout) {
                    HomeLayout.MIXED -> R.string.home_layout_mixed
                    HomeLayout.LIST -> R.string.home_layout_list
                    HomeLayout.CARDS -> R.string.home_layout_cards
                },
            )
            LinkRow(stringResource(R.string.page_home_custom), value = layoutLabel, icon = R.drawable.ic_tile_custom, onClick = onHomeCustom)
        }
        // 与首页互斥：未在首页显示的功能才收纳到「其他」里，两处不重复展示
        for (item in s.homeOrder) {
            if (s.showOnHome(item)) continue
            when (item) {
                HomeItem.POPUP -> add { LinkRow(stringResource(R.string.page_background), popupNote, icon = R.drawable.ic_tile_popup) { onOpenHomeItem(item) } }
                HomeItem.WIDGETS -> add { LinkRow(stringResource(R.string.page_widgets), icon = R.drawable.ic_tile_widgets) { onOpenHomeItem(item) } }
                HomeItem.FIND -> if (showFind(state)) add { LinkRow(stringResource(R.string.find_title), placeNote, icon = R.drawable.ic_tile_find) { onOpenHomeItem(item) } }
                HomeItem.USAGE -> add {
                    LinkRow(
                        stringResource(R.string.page_usage),
                        value = if (s.usageAnalysis) null else stringResource(R.string.usage_off),
                        icon = R.drawable.ic_tile_usage,
                    ) { onOpenHomeItem(item) }
                }
                HomeItem.BATTERY_HEALTH -> add { LinkRow(stringResource(R.string.page_battery_health), icon = R.drawable.ic_tile_battery) { onOpenHomeItem(item) } }
            }
        }
        // 控制通道打不开的机型才有：一直开着，不能关，只是告诉用户现在用的是兼容模式；点它时说明为什么关不了
        if (state.oldSystem) add {
            BaseRow(
                stringResource(R.string.compat_scan),
                note = stringResource(R.string.limited_body),
                badge = stringResource(R.string.experimental_badge),
                icon = R.drawable.ic_tile_power,
                onClick = { Toast.makeText(ctx, R.string.compat_scan_locked, Toast.LENGTH_SHORT).show() },
            ) { Switch(true) }
        }
        // 兼容模式的电量全靠一直扫广播，不提供省电的选项
        if (!state.oldSystem) add {
            ToggleRow(
                stringResource(R.string.smart_scan),
                s.smartScan,
                note = stringResource(R.string.smart_scan_note),
                badge = stringResource(R.string.experimental_badge),
                icon = R.drawable.ic_tile_power,
                onChange = actions.smartScan,
            )
        }
    }

    Spacer(Modifier.height(Ds.s4))
    SupportBanner(onSupport)
    Spacer(Modifier.height(Ds.s3))
    Panel(Modifier.padding(horizontal = Ds.Margin)) { Rows(featureBlockRows) }
    Spacer(Modifier.height(Ds.s3))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf(
            {
                // 当前版本与检查更新合并一行：默认与已是最新时显示原版本号，单击检查更新，快速五连击切换调试模式
                val updateText = when {
                    state.checkingUpdate -> stringResource(R.string.checking)
                    else -> when (result) {
                        is AppUpdate.Result.UpToDate, null -> version
                        is AppUpdate.Result.Available -> stringResource(R.string.found_version, result.version)
                        AppUpdate.Result.NoRelease -> stringResource(R.string.no_release)
                        is AppUpdate.Result.Failed -> stringResource(R.string.check_failed)
                    }
                }
                UpdateLinkRow(stringResource(R.string.check_update), value = updateText) {
                    val now = SystemClock.uptimeMillis()
                    taps = if (now - lastTap < 600) taps + 1 else 1
                    lastTap = now
                    if (taps >= 5) {
                        taps = 0
                        awaitingLatestToast = false
                        checkSeen = false
                        actions.debug(!debug)
                        Toast.makeText(ctx, if (debug) R.string.debug_off else R.string.debug_on, Toast.LENGTH_SHORT).show()
                    } else if (taps == 1) {
                        awaitingLatestToast = true
                        checkSeen = false
                        actions.checkUpdate()
                    }
                }
            },
            // 更新日志就是 GitHub 上各个 Release 的说明，不在 App 里另写一份
            { LinkRow(stringResource(R.string.changelog)) { open(AppUpdate.RELEASES_URL) } },
            { LinkRow(stringResource(R.string.homepage)) { open("https://github.com/${AppUpdate.REPO}") } },
        ))
    }
    UpdateSection(result, state.checkingUpdate, actions.checkUpdate, ::open)
    Spacer(Modifier.height(Ds.s3))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(buildList {
            // 应用内切换语言靠系统的「应用语言」接口，Android 13 才有
            if (Build.VERSION.SDK_INT >= 33) add { LanguageRow() }
            add {
                ChoiceRow(
                    stringResource(R.string.theme_mode),
                    options = listOf(
                        0 to stringResource(R.string.theme_system),
                        1 to stringResource(R.string.theme_light),
                        2 to stringResource(R.string.theme_dark),
                    ),
                    selected = when (state.settings.themeMode) {
                        ThemeMode.SYSTEM -> 0
                        ThemeMode.LIGHT -> 1
                        ThemeMode.DARK -> 2
                    },
                ) {
                    actions.themeMode(
                        when (it) {
                            1 -> ThemeMode.LIGHT
                            2 -> ThemeMode.DARK
                            else -> ThemeMode.SYSTEM
                        },
                    )
                }
            }
            add { LinkRow(stringResource(R.string.page_faq), onClick = onFaq) }
            add { LinkRow(stringResource(R.string.page_feedback), onClick = onFeedback) }
        })
    }
    ResetSection(actions.reset)
}

@Composable
private fun SupportBadge() {
    val badgeBg = remember { Brush.linearGradient(listOf(Color(0xFFFF6584), Color(0xFFFF8E53))) }
    Box(
        Modifier.size(42.dp).clip(Ds.FullShape).background(badgeBg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Favorite, null, Modifier.size(20.dp), tint = Color.White)
    }
}

@Composable
internal fun SupportInviteDialog(onDismiss: () -> Unit, onSupport: () -> Unit) {
    val p = LocalPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Ds.CardShape,
        containerColor = p.surface,
        icon = { SupportBadge() },
        title = { Text(stringResource(R.string.support_invite_title), style = Ds.Title, textAlign = TextAlign.Center) },
        text = { Text(stringResource(R.string.support_invite_body), style = Ds.Body, color = p.ink2) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.support_invite_close), style = Ds.Body, color = p.ink2)
            }
        },
        confirmButton = {
            TextButton(onClick = onSupport) {
                Text(stringResource(R.string.support_invite_action), style = Ds.Body, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

/** 「其他」页独立的彩色暖心「支持作者」卡片 */
@Composable
private fun SupportBanner(onClick: () -> Unit) {
    val p = LocalPalette.current
    val bg = remember(p.dark) {
        if (p.dark) Brush.horizontalGradient(listOf(Color(0xFF281C1E), Color(0xFF221A18)))
        else Brush.horizontalGradient(listOf(Color(0xFFFFF8F6), Color(0xFFFFEFEA)))
    }
    val borderColor = if (p.dark) Color(0xFF422B2F) else Color(0xFFFFDFD6)
    val subColor = if (p.dark) Color(0xFFC7A49E) else Color(0xFF7D5B56)
    val arrowColor = if (p.dark) Color(0xFFA0706B) else Color(0xFFD6897D)

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Ds.Margin)
            .shadow(
                if (p.dark) 0.dp else 16.dp, Ds.CardShape, clip = false,
                ambientColor = Color(0x38FF6B6B), spotColor = Color(0x38FF6B6B),
            )
            .clip(Ds.CardShape)
            .background(bg)
            .border(1.dp, borderColor, Ds.CardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = Ds.s5, vertical = Ds.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SupportBadge()
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.page_support), style = Ds.FieldTitle, color = p.ink)
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.support_card_subtitle),
                style = Ds.Label.copy(fontWeight = FontWeight.Normal),
                color = subColor,
            )
        }
        Spacer(Modifier.width(Ds.s2))
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = arrowColor)
    }
}

/** 「自定义主页」：顶部 3 种布局微缩示意图，下方按所选布局展示列表或 2 列卡片拖拽排序 */
@Composable
fun ColumnScope.HomeCustomContent(
    settings: Settings,
    onHomeLayout: (HomeLayout) -> Unit,
    onToggle: (HomeItem, Boolean) -> Unit,
    onMove: (HomeItem, Int) -> Unit,
    onReset: () -> Unit,
) {
    val view = LocalView.current

    Caption(stringResource(R.string.home_layout))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Ds.Margin),
        horizontalArrangement = Arrangement.spacedBy(Ds.s2),
    ) {
        listOf(
            HomeLayout.MIXED to R.string.home_layout_mixed,
            HomeLayout.LIST to R.string.home_layout_list,
            HomeLayout.CARDS to R.string.home_layout_cards,
        ).forEach { (layout, labelRes) ->
            HomeLayoutOption(
                label = stringResource(labelRes),
                layout = layout,
                selected = settings.homeLayout == layout,
                modifier = Modifier.weight(1f),
            ) {
                if (settings.homeLayout != layout) {
                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onHomeLayout(layout)
                }
            }
        }
    }

    Caption(stringResource(R.string.home_custom_entries), note = stringResource(if (settings.homeLayout == HomeLayout.CARDS) R.string.home_custom_cards_note else R.string.home_custom_entries_note))
    if (settings.homeLayout == HomeLayout.CARDS) {
        HomeCustomCardGrid(settings, onToggle, onMove)
    } else {
        HomeCustomList(settings, onToggle, onMove)
    }
    Hint(stringResource(R.string.home_custom_hint))
    if (!settings.isHomeCustomDefault) {
        Spacer(Modifier.height(Ds.s5))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            BaseRow(stringResource(R.string.home_custom_reset), onClick = onReset) {}
        }
    }
}

private fun homeItemTitleRes(item: HomeItem) = when (item) {
    HomeItem.POPUP -> R.string.page_background
    HomeItem.WIDGETS -> R.string.page_widgets
    HomeItem.FIND -> R.string.find_title
    HomeItem.USAGE -> R.string.page_usage
    HomeItem.BATTERY_HEALTH -> R.string.page_battery_health
}

private fun homeItemIconRes(item: HomeItem) = when (item) {
    HomeItem.POPUP -> R.drawable.ic_tile_popup
    HomeItem.WIDGETS -> R.drawable.ic_tile_widgets
    HomeItem.FIND -> R.drawable.ic_tile_find
    HomeItem.USAGE -> R.drawable.ic_tile_usage
    HomeItem.BATTERY_HEALTH -> R.drawable.ic_tile_battery
}

/** 列表拖拽排序（适用于「卡片+列表」与「列表」布局） */
@Composable
private fun HomeCustomList(
    settings: Settings,
    onToggle: (HomeItem, Boolean) -> Unit,
    onMove: (HomeItem, Int) -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val order = settings.homeOrder
    val latestOrder by rememberUpdatedState(order)
    val latestMove by rememberUpdatedState(onMove)
    var dragging by remember { mutableStateOf<HomeItem?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val defaultStepPx = with(LocalDensity.current) { (Ds.Row + 1.dp).toPx() }
    var stepPx by remember { mutableFloatStateOf(defaultStepPx) }

    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Column {
            order.forEachIndexed { index, item ->
                key(item) {
                    val title = stringResource(homeItemTitleRes(item))
                    val visible = settings.showOnHome(item)
                    val isDragging = dragging == item
                    val iconTint = if (visible) p.ink else p.ink3
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer {
                                if (isDragging) {
                                    translationY = dragY
                                    scaleX = 1.015f
                                    scaleY = 1.015f
                                }
                            }
                            .background(if (isDragging) p.ghost else Color.Transparent)
                            .onGloballyPositioned { coords ->
                                if (coords.size.height > 0) stepPx = coords.size.height.toFloat()
                            },
                    ) {
                        if (index > 0 && !isDragging) RowLine()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    onToggle(item, !visible)
                                }
                                .heightIn(min = Ds.Row)
                                .padding(start = Ds.s5, end = Ds.s4),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(homeItemIconRes(item)), null, Modifier.size(20.dp), tint = iconTint)
                            Spacer(Modifier.width(Ds.s3))
                            Text(title, Modifier.weight(1f), style = Ds.Body, color = if (visible) p.ink else p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(Ds.s2))
                            Switch(visible)
                            Spacer(Modifier.width(Ds.s1))
                            Box(
                                Modifier
                                    .size(width = 36.dp, height = 44.dp)
                                    .pointerInput(item) {
                                        detectDragGestures(
                                            onDragStart = {
                                                dragging = item
                                                dragY = 0f
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            },
                                            onDragEnd = { dragging = null; dragY = 0f },
                                            onDragCancel = { dragging = null; dragY = 0f },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragY += dragAmount.y
                                                val threshold = stepPx * 0.55f
                                                val cur = latestOrder
                                                val curIdx = cur.indexOf(item)
                                                if (dragY > threshold && curIdx in 0 until cur.lastIndex) {
                                                    latestMove(item, curIdx + 1)
                                                    dragY -= stepPx
                                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                } else if (dragY < -threshold && curIdx > 0) {
                                                    latestMove(item, curIdx - 1)
                                                    dragY += stepPx
                                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                }
                                            },
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.DragHandle,
                                    stringResource(R.string.home_custom_drag),
                                    Modifier.size(20.dp),
                                    tint = if (isDragging) p.ink else p.ink3,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 2 列卡片网格 2D 拖拽排序（适用于「卡片」布局，轻点开关显隐，拖动任意换位） */
@Composable
private fun HomeCustomCardGrid(
    settings: Settings,
    onToggle: (HomeItem, Boolean) -> Unit,
    onMove: (HomeItem, Int) -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val density = LocalDensity.current
    val order = settings.homeOrder
    val latestOrder by rememberUpdatedState(order)
    val latestMove by rememberUpdatedState(onMove)
    var dragging by remember { mutableStateOf<HomeItem?>(null) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    val gap = Ds.s3
    val cardHeight = with(density) { 72.dp + 44.sp.toDp() }
    val rowsCount = (order.size + 1) / 2
    val totalHeight = cardHeight * rowsCount + gap * (rowsCount - 1).coerceAtLeast(0)

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Ds.Margin)
            .height(totalHeight),
    ) {
        val cardWidth = (maxWidth - gap) / 2
        val stepXPx = with(density) { (cardWidth + gap).toPx() }
        val stepYPx = with(density) { (cardHeight + gap).toPx() }

        order.forEachIndexed { index, item ->
            key(item) {
                val visible = settings.showOnHome(item)
                val isDragging = dragging == item
                val col = index % 2
                val row = index / 2
                val targetOffset = IntOffset((col * stepXPx).roundToInt(), (row * stepYPx).roundToInt())
                val animOffset by animateIntOffsetAsState(targetOffset, label = "cardPos")
                val shownOffset = if (isDragging) {
                    IntOffset((targetOffset.x + dragX).roundToInt(), (targetOffset.y + dragY).roundToInt())
                } else animOffset

                Box(
                    Modifier
                        .offset { shownOffset }
                        .width(cardWidth)
                        .height(cardHeight)
                        .zIndex(if (isDragging) 2f else 0f)
                        .graphicsLayer {
                            if (isDragging) {
                                scaleX = 1.04f
                                scaleY = 1.04f
                            }
                        }
                        .shadow(
                            if (p.dark) 0.dp else if (isDragging) 22.dp else 14.dp, Ds.InnerShape, clip = false,
                            ambientColor = Color(0x55000000), spotColor = Color(0x55000000),
                        )
                        .clip(Ds.InnerShape)
                        .background(if (isDragging) p.surface else if (visible) p.surface else p.surface.copy(alpha = 0.72f))
                        .then(if (isDragging) Modifier.border(1.5.dp, p.ink, Ds.InnerShape) else Modifier)
                        .clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            onToggle(item, !visible)
                        }
                        .pointerInput(item) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    dragging = item
                                    dragX = 0f
                                    dragY = 0f
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                },
                                onDragEnd = { dragging = null; dragX = 0f; dragY = 0f },
                                onDragCancel = { dragging = null; dragX = 0f; dragY = 0f },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragX += dragAmount.x
                                    dragY += dragAmount.y
                                    val cur = latestOrder
                                    val curIdx = cur.indexOf(item)
                                    if (curIdx < 0) return@detectDragGesturesAfterLongPress
                                    val curCol = curIdx % 2
                                    val curRow = curIdx / 2
                                    val dCol = (dragX / stepXPx).roundToInt()
                                    val dRow = (dragY / stepYPx).roundToInt()
                                    if (dCol != 0 || dRow != 0) {
                                        val nextCol = (curCol + dCol).coerceIn(0, 1)
                                        val nextRow = (curRow + dRow).coerceIn(0, (cur.size - 1) / 2)
                                        val nextIdx = (nextRow * 2 + nextCol).coerceIn(0, cur.lastIndex)
                                        if (nextIdx != curIdx) {
                                            val actualDCol = (nextIdx % 2) - curCol
                                            val actualDRow = (nextIdx / 2) - curRow
                                            latestMove(item, nextIdx)
                                            dragX -= actualDCol * stepXPx
                                            dragY -= actualDRow * stepYPx
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        }
                                    }
                                },
                            )
                        }
                        .padding(start = Ds.s4, end = 12.dp, top = 12.dp, bottom = 12.dp),
                ) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.SpaceBetween) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Box(Modifier.size(32.dp).background(p.ghost, Ds.FullShape), contentAlignment = Alignment.Center) {
                                Icon(painterResource(homeItemIconRes(item)), null, Modifier.size(18.dp), tint = if (visible) p.ink else p.ink3)
                            }
                            Switch(visible)
                        }
                        Spacer(Modifier.height(Ds.s3))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(homeItemTitleRes(item)),
                                Modifier.weight(1f),
                                style = Ds.FieldTitle,
                                color = if (visible) p.ink else p.ink2,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(Ds.s1))
                            Icon(
                                Icons.Rounded.DragHandle,
                                stringResource(R.string.home_custom_drag),
                                Modifier.size(18.dp),
                                tint = if (isDragging) p.ink else p.ink3,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 卡片+列表 / 列表 / 纯卡片 三种微缩示意图选择卡 */
@Composable
private fun HomeLayoutOption(
    label: String,
    layout: HomeLayout,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    val cardShape = RoundedCornerShape(20.dp)
    val previewShape = RoundedCornerShape(12.dp)
    val miniShape = RoundedCornerShape(6.dp)
    val barColor = if (selected) p.ink.copy(alpha = 0.28f) else p.ink2.copy(alpha = 0.34f)
    val accentDot = if (selected) p.ink.copy(alpha = 0.55f) else p.ink2.copy(alpha = 0.48f)
    val miniBg = p.surface
    val miniBorder = if (p.dark) p.line else Color(0x12000000)
    Column(
        modifier
            .shadow(
                if (p.dark) 0.dp else 12.dp, cardShape, clip = false,
                ambientColor = Color(0x4D000000), spotColor = Color(0x4D000000),
            )
            .clip(cardShape)
            .background(p.surface)
            .border(if (selected) 1.8.dp else 1.dp, if (selected) p.ink else p.line, cardShape)
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(previewShape)
                .background(p.ghost)
                .padding(7.dp),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                when (layout) {
                    HomeLayout.MIXED -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            repeat(2) {
                                Column(
                                    Modifier.weight(1f).height(28.dp).clip(miniShape).background(miniBg).border(0.6.dp, miniBorder, miniShape).padding(5.dp),
                                    verticalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Box(Modifier.size(6.dp).background(accentDot, Ds.FullShape))
                                    Box(Modifier.fillMaxWidth(0.75f).height(3.dp).background(barColor, Ds.FullShape))
                                }
                            }
                        }
                        Column(
                            Modifier.fillMaxWidth().height(36.dp).clip(miniShape).background(miniBg).border(0.6.dp, miniBorder, miniShape).padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            listOf(0.65f, 0.48f, 0.56f).forEach { w ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(4.dp).background(barColor, Ds.FullShape))
                                    Spacer(Modifier.width(4.dp))
                                    Box(Modifier.fillMaxWidth(w).height(3.dp).background(barColor, Ds.FullShape))
                                }
                            }
                        }
                    }
                    HomeLayout.LIST -> {
                        Column(
                            Modifier.fillMaxWidth().height(28.dp).clip(miniShape).background(miniBg).border(0.6.dp, miniBorder, miniShape).padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            listOf(0.58f, 0.46f).forEach { w ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(4.5.dp).background(accentDot, Ds.FullShape))
                                    Spacer(Modifier.width(4.dp))
                                    Box(Modifier.fillMaxWidth(w).height(3.dp).background(barColor, Ds.FullShape))
                                }
                            }
                        }
                        Column(
                            Modifier.fillMaxWidth().height(36.dp).clip(miniShape).background(miniBg).border(0.6.dp, miniBorder, miniShape).padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            listOf(0.65f, 0.48f, 0.56f).forEach { w ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(4.dp).background(barColor, Ds.FullShape))
                                    Spacer(Modifier.width(4.dp))
                                    Box(Modifier.fillMaxWidth(w).height(3.dp).background(barColor, Ds.FullShape))
                                }
                            }
                        }
                    }
                    HomeLayout.CARDS -> {
                        repeat(2) { rowIdx ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                repeat(2) {
                                    Column(
                                        Modifier.weight(1f).height(32.dp).clip(miniShape).background(miniBg).border(0.6.dp, miniBorder, miniShape).padding(5.dp),
                                        verticalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Box(Modifier.size(7.dp).background(if (rowIdx == 0) accentDot else barColor, Ds.FullShape))
                                        Box(Modifier.fillMaxWidth(0.72f).height(3.dp).background(barColor, Ds.FullShape))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (selected) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp)
                        .background(p.ink, Ds.FullShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Check, stringResource(R.string.selected), Modifier.size(11.dp), tint = p.onInk)
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            label,
            style = Ds.Label.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) p.ink else p.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 语言：默认跟随系统，也可以单独指定。和系统设置里的「应用语言」是同一个开关，两边改了都算数 */
@RequiresApi(33)
@Composable
private fun LanguageRow() {
    val ctx = LocalContext.current
    val locales = remember { ctx.getSystemService(LocaleManager::class.java) }
    // 0 跟随系统，1 中文，2 英文
    var selected by remember {
        val current = locales.applicationLocales
        mutableIntStateOf(if (current.isEmpty) 0 else if (current[0].language == "zh") 1 else 2)
    }
    ChoiceRow(
        stringResource(R.string.language),
        // 语言名字用各自的写法，不跟着界面语言翻译
        options = listOf(0 to stringResource(R.string.language_system), 1 to "中文", 2 to "English"),
        selected = selected,
    ) {
        selected = it
        // 语言变了系统会重建界面；所在的页面记在 rememberSaveable 里，不会跳回主页
        locales.applicationLocales = when (it) {
            1 -> LocaleList.forLanguageTags("zh")
            2 -> LocaleList.forLanguageTags("en")
            else -> LocaleList.getEmptyLocaleList()
        }
    }
}

// 接在「其他」页最下面
@Composable
private fun ResetSection(onReset: () -> Unit) {
    val p = LocalPalette.current
    var asking by remember { mutableStateOf(false) }
    if (asking) {
        PodsDialog(
            title = stringResource(R.string.reset_q),
            confirm = stringResource(R.string.reset),
            danger = true,
            onDismiss = { asking = false },
            onConfirm = { asking = false; onReset() },
        ) {
            Text(
                stringResource(R.string.reset_body),
                style = Ds.Body, color = p.ink2,
            )
        }
    }
    Spacer(Modifier.height(Ds.s6))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf { BaseRow(stringResource(R.string.reset_row), onClick = { asking = true }, titleColor = p.danger) {} })
    }
}

// ───────────────────────── 常见问题 ─────────────────────────

private val faq = listOf(
    R.string.faq_group_control to listOf(
        R.string.faq_q1 to R.string.faq_a1,
        R.string.faq_q2 to R.string.faq_a2,
        R.string.faq_q3 to R.string.faq_a3,
        R.string.faq_q4 to R.string.faq_a4,
    ),
    R.string.faq_group_battery to listOf(
        R.string.faq_q5 to R.string.faq_a5,
        R.string.faq_q13 to R.string.faq_a13,
        R.string.faq_q14 to R.string.faq_a14,
        R.string.faq_q6 to R.string.faq_a6,
        R.string.faq_q7 to R.string.faq_a7,
        R.string.faq_q8 to R.string.faq_a8,
    ),
    R.string.faq_group_support to listOf(
        R.string.faq_q15 to R.string.faq_a15,
        R.string.faq_q9 to R.string.faq_a9,
        R.string.faq_q10 to R.string.faq_a10,
        R.string.faq_q11 to R.string.faq_a11,
        R.string.faq_q12 to R.string.faq_a12,
    ),
)

@Composable
fun ColumnScope.FaqContent() {
    val p = LocalPalette.current
    var expanded by rememberSaveable { mutableStateOf<Int?>(null) }
    faq.forEach { (group, items) ->
        Caption(stringResource(group))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Rows(items.map { (q, a) ->
                {
                    val open = expanded == q
                    val angle by animateFloatAsState(if (open) 180f else 0f, label = "faqArrow")
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { expanded = if (open) null else q }
                            .padding(horizontal = Ds.s5, vertical = Ds.s4),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(q), Modifier.weight(1f), style = Ds.FieldTitle, color = p.ink)
                            Spacer(Modifier.width(Ds.s3))
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                null,
                                Modifier.size(20.dp).graphicsLayer { rotationZ = angle },
                                tint = p.ink3,
                            )
                        }
                        AnimatedVisibility(open) {
                            Text(
                                stringResource(a),
                                modifier = Modifier.padding(top = Ds.s2),
                                style = Ds.Detail,
                                color = p.ink2,
                            )
                        }
                    }
                }
            })
        }
    }
}

// ───────────────────────── 支持作者 ─────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ColumnScope.SupportContent() {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val repoUrl = "https://github.com/${AppUpdate.REPO}"
    // 0 = 微信，1 = 支付宝
    var channel by rememberSaveable { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }

    fun saveCurrent() {
        if (saving) return
        val alipay = channel == 1
        val resId = if (alipay) R.drawable.reward_code_alipay else R.drawable.reward_code
        val fileName = if (alipay) "AirPords_Alipay.jpg" else "AirPords_WeChat.jpg"
        val okMsg = if (alipay) R.string.saved_to_gallery_alipay else R.string.saved_to_gallery_wechat
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { saveDrawableToGallery(ctx, resId, fileName) }
            saving = false
            Toast.makeText(ctx, if (ok) okMsg else R.string.save_failed, Toast.LENGTH_SHORT).show()
        }
    }

    Spacer(Modifier.height(Ds.s4))
    Text(
        stringResource(R.string.support_intro),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Ds.Margin + Ds.s3),
        style = Ds.Body, color = p.ink2, textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(Ds.s5))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf {
            LinkRow(stringResource(R.string.star_on_github), AppUpdate.REPO) {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Toast.makeText(ctx, R.string.no_browser, Toast.LENGTH_SHORT).show() }
            }
        })
    }
    Caption(stringResource(R.string.caption_tip))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Column(Modifier.padding(Ds.s2)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(Ds.FullShape)
                    .background(p.ghost)
                    .padding(3.dp),
            ) {
                listOf(
                    0 to R.string.tip_wechat,
                    1 to R.string.tip_alipay,
                ).forEach { (id, labelRes) ->
                    val on = channel == id
                    Box(
                        Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(Ds.FullShape)
                            .background(if (on) p.ink else Color.Transparent)
                            .clickable {
                                if (!on) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    channel = id
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(labelRes),
                            style = Ds.Detail.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
                            color = if (on) p.onInk else p.ink2,
                        )
                    }
                }
            }
            Spacer(Modifier.height(Ds.s2))
            AnimatedContent(
                targetState = channel,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                label = "tipChannel",
            ) { current ->
                // 两张赞赏码均为 800×800 白底方图，深色模式下也保持白底方便扫码，支持长按保存到相册
                val res = if (current == 1) R.drawable.reward_code_alipay else R.drawable.reward_code
                val desc = stringResource(if (current == 1) R.string.alipay_code else R.string.wechat_code)
                Image(
                    painterResource(res),
                    desc,
                    Modifier
                        .fillMaxWidth()
                        .clip(Ds.InnerShape)
                        .background(Color.White)
                        .aspectRatio(1f)
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                saveCurrent()
                            },
                        ),
                    contentScale = ContentScale.Fit,
                )
            }
            Spacer(Modifier.height(Ds.s2))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(Ds.InnerShape)
                    .background(p.ghost)
                    .clickable(enabled = !saving) {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        saveCurrent()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.save_to_gallery),
                    style = Ds.FieldTitle,
                    color = if (saving) p.ink2 else p.ink,
                )
            }
        }
    }
    Hint(stringResource(if (channel == 1) R.string.alipay_hint else R.string.wechat_hint))
}

/** 把资源里的赞赏码原图写入系统相册 Pictures/AirPords（Android 12+ 无需存储权限） */
// 两张赞赏码均为 drawable-nodpi 下的原始 JPEG，导出时必须保留原字节。
@android.annotation.SuppressLint("ResourceType")
private fun saveDrawableToGallery(ctx: Context, @DrawableRes resId: Int, fileName: String): Boolean = runCatching {
    val resolver = ctx.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AirPords")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    try {
        resolver.openOutputStream(uri)?.use { out ->
            ctx.resources.openRawResource(resId).use { input -> input.copyTo(out) }
        } ?: error("openOutputStream returned null")
        val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        resolver.update(uri, done, null, null)
        true
    } catch (t: Throwable) {
        resolver.delete(uri, null, null)
        throw t
    }
}.getOrDefault(false)
