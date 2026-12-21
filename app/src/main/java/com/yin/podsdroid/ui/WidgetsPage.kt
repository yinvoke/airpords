package com.yin.podsdroid.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.FrameLayout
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
 * 「桌面小组件」：一块台子上按桌面的样子摆着所有小组件的实时预览，下面是样式；
 * 再下面是「添加到桌面」（桌面支持时）和手动添加的步骤。小米桌面把普通安卓小组件放在「安卓小部件」里，步骤单独写。
 */
@Composable
fun ColumnScope.WidgetsContent(state: UiState) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val mgr = remember { AppWidgetManager.getInstance(ctx) }
    // 桌面不支持时 requestPinAppWidget 什么都不会做，按钮干脆不显示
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

    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        // 所有小组件按桌面上的样子摆在一块「桌面」上：左上 2×2，右边上下两个 2×1（电量、降噪模式），下面 4×2。
        // 底下垫一张抽象壁纸（几团彩色光），亮处暗处都有：纯色的小组件看得出边，玻璃的看得出半透明。
        // 读不到用户自己的壁纸：Android 13 起要特殊权限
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
            // 按小米 14 上量到的格子大小画，整体按比例缩到放得下，不改小组件自己的排版
            val scale = ((maxWidth - Ds.s3 * 2) / GRID_WIDTH).coerceAtMost(1f)
            Column(Modifier.padding(Ds.s3), verticalArrangement = Arrangement.spacedBy(GRID_GAP * scale)) {
                Row(horizontalArrangement = Arrangement.spacedBy(GRID_WIDTH * scale - BatteryWidget.Size.SMALL.previewWidth * scale * 2)) {
                    WidgetPreview(BatteryWidget.Size.SMALL, content, style, scale)
                    Column(verticalArrangement = Arrangement.spacedBy(GRID_GAP * scale)) {
                        WidgetPreview(BatteryWidget.Size.MINI, content, style, scale)
                        // 控制通道打不开的机型切不了模式，没有模式小组件
                        if (!state.oldSystem) WidgetPreview(BatteryWidget.Size.MODE, content, style, scale)
                    }
                }
                WidgetPreview(BatteryWidget.Size.WIDE, content, style, scale)
            }
        }
        // 样式对桌面上已经放好的小组件也生效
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

    // 「添加到桌面」单独一块，标题下面写一句怎么用，免得看不出这些按钮是添加用的
    if (canPin) {
        Caption(stringResource(R.string.widget_add_title), note = stringResource(R.string.widget_add_note))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Rows(buildList {
                if (!shortcutOk) add {
                    BaseRow(stringResource(R.string.widget_shortcut_title), note = stringResource(R.string.widget_shortcut_note)) {
                        SmallButton(stringResource(R.string.turn_on)) { KeepAlive.openAppPermissions(ctx) }
                    }
                }
                // 两种小组件各一行：都有 2×1，写在一行里分不清
                add {
                    BaseRow(stringResource(R.string.widget_label)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Ds.s2)) {
                            for (size in listOf(BatteryWidget.Size.MINI, BatteryWidget.Size.SMALL, BatteryWidget.Size.WIDE)) {
                                SmallButton(stringResource(size.title)) { pin(size) }
                            }
                        }
                    }
                }
                if (!state.oldSystem) add {
                    BaseRow(stringResource(R.string.widget_mode_label)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Ds.s2)) {
                            for (size in listOf(BatteryWidget.Size.MODE, BatteryWidget.Size.MODE_WIDE)) {
                                SmallButton(stringResource(size.title)) { pin(size) }
                            }
                        }
                    }
                }
            })
        }
    }

    Caption(stringResource(R.string.widget_manual))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        val app = remember { ctx.applicationInfo.loadLabel(ctx.packageManager).toString() }
        val steps = if (KeepAlive.isXiaomi) {
            listOf(R.string.widget_step_hold, R.string.widget_step_xiaomi_all, R.string.widget_step_xiaomi_android)
        } else {
            listOf(R.string.widget_step_hold, R.string.widget_step_widgets)
        }.map { stringResource(it) } + stringResource(R.string.widget_step_find, app)
        Column(Modifier.padding(horizontal = Ds.s5, vertical = Ds.s4), verticalArrangement = Arrangement.spacedBy(Ds.s3)) {
            steps.forEachIndexed { i, step -> Step(i + 1, step) }
        }
    }
    Hint(stringResource(R.string.widget_hint))
}

/** 桌面上 4 列的宽度（2×2 和 2×1 并排正好占满）和行间距，按小米 14 量的。两个 2×1 叠起来比 2×2 矮，放得下 */
private val GRID_WIDTH = 350.dp
private val GRID_GAP = 16.dp

/** 一个小组件的实时预览：用和桌面上一样的 RemoteViews 画，按原尺寸排版后整体缩放 */
@Composable
private fun WidgetPreview(size: BatteryWidget.Size, content: WidgetContent, style: BatteryWidget.Style, scale: Float) {
    val ctx = LocalContext.current
    AndroidView(
        factory = { FrameLayout(it) },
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

/** 行尾的小号胶囊按钮 */
@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        Modifier.heightIn(min = 32.dp).widthIn(min = 56.dp).clip(Ds.FullShape).background(p.ink).clickable(onClick = onClick)
            .padding(horizontal = Ds.s3),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Ds.Label, color = p.onInk) }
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
