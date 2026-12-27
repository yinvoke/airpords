package com.yin.podsdroid.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.FrameLayout
import android.view.MotionEvent
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.widget.widgetPairs
import com.yin.podsdroid.widget.selectedPair
import com.yin.podsdroid.widget.WidgetContent
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import com.yin.podsdroid.KeepAlive
import com.yin.podsdroid.Prefs
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.widget.BatteryWidget
import com.yin.podsdroid.widget.WidgetPinnedReceiver

/**
 * 「桌面小组件」：最上面是样式；下面「耳机电量」「降噪模式」两块，每块垫一张壁纸，摆着这一类每个小组件的实时预览，
 * 下面标尺寸，点哪个就请桌面添加哪个（桌面支持时）；最后是手动添加的步骤。
 */
@Composable
fun ColumnScope.WidgetsContent(state: UiState) {
    val ctx = LocalContext.current
    val mgr = remember { AppWidgetManager.getInstance(ctx) }
    // 桌面不支持时 requestPinAppWidget 什么都不会做，预览点了也没反应，只能按步骤手动添加
    val canPin = remember { mgr.isRequestPinAppWidgetSupported }
    // 从系统权限页回来后重新读一遍
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose {}
    }
    // 小米要先开「桌面快捷方式」权限，否则添加确认页一闪就没了。其他系统是 null，当作已允许
    val shortcutOk = remember(tick) { KeepAlive.isShortcutAllowed(ctx) != false }
    // 预览跟着耳机状态走：state 变了就重画
    val content = remember(state) { BatteryWidget.currentContent(ctx) }
    val prefs = remember { Prefs(ctx) }
    var glass by remember { mutableStateOf(prefs.widgetGlass()) }
    val style = if (glass) BatteryWidget.Style.GLASS else BatteryWidget.Style.SOLID

    fun pin(size: BatteryWidget.Size) {
        if (!shortcutOk) {
            Toast.makeText(ctx, R.string.widget_shortcut_toast, Toast.LENGTH_LONG).show()
            KeepAlive.openAppPermissions(ctx)
            return
        }
        val ok = runCatching { mgr.requestPinAppWidget(ComponentName(ctx, size.provider), null, WidgetPinnedReceiver.callback(ctx)) }.getOrDefault(false)
        if (!ok) Toast.makeText(ctx, R.string.widget_add_failed, Toast.LENGTH_LONG).show()
    }

    val onTap: ((BatteryWidget.Size) -> Unit)? = if (canPin) ::pin else null

    Spacer(Modifier.height(Ds.s4))
    // 样式对两种小组件、对桌面上已经放好的都生效；放在最上面，改了能马上看到下面的预览跟着变
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        ChoiceRow(
            stringResource(R.string.widget_style),
            listOf(0 to stringResource(R.string.widget_style_solid), 1 to stringResource(R.string.widget_style_glass)),
            selected = if (glass) 1 else 0,
        ) {
            glass = it == 1
            prefs.setWidgetGlass(glass)
            BatteryWidget.refreshAll(ctx)
        }
    }

    val address = (state.aap.connection as? AapConnection.Connected)?.address
    val pairs = state.widgetPairs()
    if (address != null && pairs.size > 1) {
        var saved by remember(address, tick) { mutableIntStateOf(prefs.widgetPair(address)) }
        Caption(stringResource(R.string.widget_pair_title), note = stringResource(R.string.widget_pair_note))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            ChoiceRow(
                stringResource(R.string.widget_pair),
                pairs.map { it.code to "${stringResource(it.first.labelRes)} ↔ ${stringResource(it.second.labelRes)}" },
                selected = checkNotNull(pairs.selectedPair(saved)).code,
            ) {
                prefs.setWidgetPair(address, it)
                saved = it
                BatteryWidget.refreshAll(ctx)
            }
        }
    }

    // 电量：左上 2×2，右上 2×1，下面 4×2，和桌面上的格子对齐
    Caption(stringResource(R.string.widget_label), note = if (canPin) stringResource(R.string.widget_tap_to_add) else null)
    WidgetBoard { scale ->
        Row(horizontalArrangement = Arrangement.spacedBy(GRID_WIDTH * scale - BatteryWidget.Size.SMALL.previewWidth * scale * 2)) {
            WidgetTile(BatteryWidget.Size.SMALL, content, style, scale, onTap)
            WidgetTile(BatteryWidget.Size.MINI, content, style, scale, onTap)
        }
        WidgetTile(BatteryWidget.Size.WIDE, content, style, scale, onTap)
    }

    // 控制通道打不开的机型切不了模式，没有模式小组件
    if (!state.oldSystem) {
        Caption(stringResource(R.string.widget_mode_label))
        WidgetBoard { scale ->
            WidgetTile(BatteryWidget.Size.MODE, content, style, scale, onTap)
            WidgetTile(BatteryWidget.Size.MODE_WIDE, content, style, scale, onTap)
        }
    }

    Caption(stringResource(R.string.widget_manual))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        val app = remember { ctx.applicationInfo.loadLabel(ctx.packageManager).toString() }
        // 各家桌面打开小组件列表的路径不一样（小米还藏在「安卓小部件」里），只写通用的两步
        val steps = listOf(stringResource(R.string.widget_step_hold), stringResource(R.string.widget_step_find, app))
        Column(Modifier.padding(horizontal = Ds.s5, vertical = Ds.s4), verticalArrangement = Arrangement.spacedBy(Ds.s3)) {
            steps.forEachIndexed { i, step -> Step(i + 1, step) }
        }
    }
    Hint(stringResource(R.string.widget_hint))
}

/** 桌面上 4 列的宽度（2×2 和 2×1 并排正好占满），按小米 14 量的 */
private val GRID_WIDTH = 350.dp

/**
 * 一块垫着壁纸的「桌面」，小组件按桌面的格子左对齐摆。壁纸是一张抽象图（几团彩色光），亮处暗处都有：
 * 纯色的小组件看得出边，玻璃的看得出半透明。读不到用户自己的壁纸：Android 13 起要特殊权限
 * @param content 参数是缩放比例：按小米 14 上的格子大小排，整体缩到放得下
 */
@Composable
private fun WidgetBoard(content: @Composable ColumnScope.(scale: Float) -> Unit) {
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        BoxWithConstraints(
            Modifier
                .padding(Ds.s2)
                .fillMaxWidth()
                .clip(Ds.InnerShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.widget_preview_wallpaper), null,
                Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            )
            val scale = ((maxWidth - Ds.s3 * 2) / GRID_WIDTH).coerceAtMost(1f)
            Column(
                Modifier.padding(Ds.s3).width(GRID_WIDTH * scale),
                verticalArrangement = Arrangement.spacedBy(Ds.s3),
            ) { content(scale) }
        }
    }
}

/**
 * 一个小组件：实时预览，下面标尺寸。@param onTap 点了请桌面添加它；null 时（桌面不支持）点了没反应。
 * 预览上盖一层接住点击：里面的模式按钮、打开 App 都是桌面上的动作，在这里点不能切模式
 */
@Composable
private fun WidgetTile(
    size: BatteryWidget.Size, content: WidgetContent, style: BatteryWidget.Style, scale: Float,
    onTap: ((BatteryWidget.Size) -> Unit)?,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 1f else 0f, label = "press")
    val shape = RoundedCornerShape(dimensionResource(android.R.dimen.system_app_widget_background_radius) * scale)
    val title = stringResource(size.title)
    Column(verticalArrangement = Arrangement.spacedBy(Ds.s1 + 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.graphicsLayer {
                scaleX = 1f - 0.04f * press
                scaleY = 1f - 0.04f * press
            },
        ) {
            WidgetPreview(size, content, style, scale)
            Box(
                Modifier
                    .matchParentSize()
                    .clip(shape)
                    .background(Color.Black.copy(alpha = 0.08f * press))
                    .then(
                        if (onTap == null) Modifier
                        else Modifier.clickable(
                            interaction, indication = null,
                            onClickLabel = stringResource(R.string.widget_add_title),
                            role = Role.Button,
                        ) { onTap(size) },
                    )
                    .semantics { contentDescription = title },
            )
        }
        Text(title, style = Ds.Foot.copy(fontWeight = FontWeight.Medium, shadow = LabelShadow), color = Color.White)
    }
}

/** 尺寸标在壁纸上，和桌面上图标下面的名字一样加一点阴影，亮处也看得清 */
private val LabelShadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 2f), blurRadius = 6f)

/** 一个小组件的实时预览：用和桌面上一样的 RemoteViews 画，按原尺寸排版后整体缩放 */
@Composable
private fun WidgetPreview(size: BatteryWidget.Size, content: WidgetContent, style: BatteryWidget.Style, scale: Float) {
    val ctx = LocalContext.current
    AndroidView(
        // 里面的按钮只是样子：不接触摸，读屏也跳过，由上面盖的那层代替
        factory = {
            object : FrameLayout(it) {
                override fun onInterceptTouchEvent(ev: MotionEvent) = true
            }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        },
        update = { frame ->
            frame.removeAllViews()
            frame.addView(BatteryWidget.render(ctx, size, content, style).apply(ctx, frame))
        },
        modifier = Modifier.layout { m, _ ->
            val w = size.previewWidth.roundToPx()
            val h = size.previewHeight.roundToPx()
            val placeable = m.measure(Constraints.fixed(w, h))
            layout((w * scale).roundToInt(), (h * scale).roundToInt()) {
                placeable.placeWithLayer(0, 0) {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                }
            }
        },
    )
}

/** 带圆圈序号的一步 */
@Composable
private fun Step(n: Int, text: String) {
    val p = LocalPalette.current
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp).size(20.dp).background(p.ghost, Ds.FullShape), contentAlignment = Alignment.Center) {
            Text("$n", style = Ds.Foot, color = p.ink2, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.width(Ds.s3))
        Text(text, style = Ds.Detail, color = p.ink)
    }
}

private val BatteryWidget.Size.title: Int
    get() = when (this) {
        BatteryWidget.Size.MINI -> R.string.widget_mini
        BatteryWidget.Size.SMALL -> R.string.widget_small
        BatteryWidget.Size.WIDE -> R.string.widget_wide
        BatteryWidget.Size.MODE -> R.string.widget_mini
        BatteryWidget.Size.MODE_WIDE -> R.string.widget_bar
    }

/** 小米 14 桌面上量到的实际大小。3×1 没有量，按 2×1 和 4×2 推算：格子 68dp、间距 26dp */
private val BatteryWidget.Size.previewWidth: Dp
    get() = when (this) {
        BatteryWidget.Size.WIDE -> 350.dp
        BatteryWidget.Size.MODE_WIDE -> 256.dp
        else -> 162.dp
    }

private val BatteryWidget.Size.previewHeight: Dp
    get() = when (this) {
        BatteryWidget.Size.MINI, BatteryWidget.Size.MODE, BatteryWidget.Size.MODE_WIDE -> 80.dp
        BatteryWidget.Size.SMALL -> 187.dp
        BatteryWidget.Size.WIDE -> 186.dp
    }
