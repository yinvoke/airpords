package com.yin.podsdroid.ui

import com.yin.podsdroid.R
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 白色卡片：圆角 32，唯一带阴影的东西 */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier
            .fillMaxWidth()
            .shadow(
                if (p.dark) 0.dp else 20.dp, Ds.CardShape, clip = false,
                ambientColor = Color(0x66000000), spotColor = Color(0x66000000),
            )
            .clip(Ds.CardShape)
            .background(p.surface),
        content = content,
    )
}

/** 小卡片：整张都能点，圆角比 [Panel] 小一级。几张并排时外面的 Row 用 IntrinsicSize.Min，这里撑满，就一样高 */
@Composable
fun Tile(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier
            .shadow(
                if (p.dark) 0.dp else 14.dp, Ds.InnerShape, clip = false,
                ambientColor = Color(0x55000000), spotColor = Color(0x55000000),
            )
            .clip(Ds.InnerShape)
            .background(p.surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.CenterStart,
        content = content,
    )
}

/** 纵排功能小卡：左上浅灰圆形图标托、右上淡箭头（可选异常提示）、左下标题 */
@Composable
fun IconTile(
    @DrawableRes icon: Int,
    title: String,
    modifier: Modifier = Modifier,
    note: String? = null,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    Tile(onClick, modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .heightIn(min = 88.dp)
                .padding(start = Ds.s4, end = 14.dp, top = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.size(34.dp).background(p.ghost, Ds.FullShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(icon), null, Modifier.size(19.dp), tint = p.ink)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (note != null) {
                        Text(note, style = Ds.Foot, color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(2.dp))
                    }
                    Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = p.ink3)
                }
            }
            Spacer(Modifier.height(Ds.s3))
            Text(title, style = Ds.FieldTitle.copy(hyphens = Hyphens.Auto), color = p.ink)
        }
    }
}

/** 卡片上方的小标题。note 是标题下面一行小字说明，比标题小一号、不加粗，和标题分得开 */
@Composable
fun Caption(text: String, note: String? = null) {
    Column(Modifier.padding(start = Ds.Margin + Ds.s3, end = Ds.Margin + Ds.s3, top = Ds.s6, bottom = Ds.s2)) {
        Text(text, style = Ds.Label, color = LocalPalette.current.ink2)
        if (note != null) Text(note, Modifier.padding(top = 2.dp), style = Ds.Foot, color = LocalPalette.current.ink2)
    }
}

/** 卡片下方居中的说明 */
@Composable
fun Hint(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Ds.Margin + Ds.s3).padding(top = Ds.s3),
        style = Ds.Label,
        color = LocalPalette.current.ink2,
        textAlign = TextAlign.Center,
    )
}

/** 卡片里的一组行，行与行之间有分隔线 */
@Composable
fun Rows(rows: List<@Composable () -> Unit>) {
    Column {
        rows.forEachIndexed { i, row ->
            if (i > 0) RowLine()
            row()
        }
    }
}

/** 行与行之间的分隔线 */
@Composable
fun RowLine() {
    Box(Modifier.fillMaxWidth().padding(horizontal = Ds.s5).height(1.dp).background(LocalPalette.current.line))
}

/** 一行的基本样式：左图标（可选）与标题，右边放任意内容 */
@Composable
fun BaseRow(
    title: String,
    onClick: (() -> Unit)? = null,
    titleColor: Color = LocalPalette.current.ink,
    /** 标题下面的一段说明；有说明时行会变高，说明自动换行 */
    note: String? = null,
    /** 标题旁的小胶囊标签（如「实验性」） */
    badge: String? = null,
    @DrawableRes icon: Int? = null,
    trailing: @Composable RowScope.() -> Unit,
) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = Ds.Row)
            .padding(horizontal = Ds.s5),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = titleColor)
            Spacer(Modifier.width(Ds.s3))
        }
        if (note != null) {
            Column(Modifier.weight(1f).padding(vertical = Ds.s3)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = Ds.Body, color = titleColor)
                    if (badge != null) {
                        Box(Modifier.clip(Ds.FullShape).background(p.ghost).padding(horizontal = 7.dp, vertical = 1.5.dp)) {
                            Text(badge, style = Ds.Foot.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = p.ink2)
                        }
                    }
                }
                Spacer(Modifier.height(Ds.s1))
                Text(note, style = Ds.Label.copy(fontWeight = FontWeight.Normal), color = p.ink2)
            }
            Spacer(Modifier.width(Ds.s4))
            trailing()
        } else {
            // 标题不参与压缩：右边的值太长时由值自己省略
            Text(title, style = Ds.Body, color = titleColor, maxLines = 1)
            if (badge != null) {
                Spacer(Modifier.width(6.dp))
                Box(Modifier.clip(Ds.FullShape).background(p.ghost).padding(horizontal = 7.dp, vertical = 1.5.dp)) {
                    Text(badge, style = Ds.Foot.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = p.ink2)
                }
            }
            Spacer(Modifier.width(Ds.s3))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { trailing() }
        }
    }
}

@Composable
fun ToggleRow(
    title: String,
    checked: Boolean,
    note: String? = null,
    badge: String? = null,
    @DrawableRes icon: Int? = null,
    onChange: (Boolean) -> Unit,
) {
    val view = LocalView.current
    BaseRow(title, note = note, badge = badge, icon = icon, onClick = {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        onChange(!checked)
    }) { Switch(checked) }
}

/** 开关：48 × 28，打开 = 黑色轨道 */
@Composable
fun Switch(checked: Boolean) {
    val p = LocalPalette.current
    val track by animateColorAsState(if (checked) p.ink else p.track, label = "track")
    val thumb by animateColorAsState(if (checked) p.onInk else Color.White, label = "thumb")
    val x by animateDpAsState(if (checked) 22.dp else 2.dp, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium), label = "x")
    Box(Modifier.size(48.dp, 28.dp).clip(Ds.FullShape).background(track)) {
        Box(Modifier.offset(x = x, y = 2.dp).size(24.dp).shadow(Ds.Knob, Ds.FullShape).background(thumb, Ds.FullShape))
    }
}

/** 右边显示当前值，点一下弹出选项菜单 */
@Composable
fun ChoiceRow(title: String, options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    BaseRow(title, onClick = { open = true }) {
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(options.firstOrNull { it.first == selected }?.second ?: stringResource(R.string.unknown), style = Ds.Body, color = p.ink2, maxLines = 1)
                Spacer(Modifier.width(Ds.s1))
                Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = p.ink3)
            }
            DropdownMenu(open, onDismissRequest = { open = false }, shape = Ds.SmallShape, containerColor = p.surface) {
                options.forEach { (value, label) ->
                    DropdownMenuItem(
                        text = { Text(label, style = Ds.Body) },
                        trailingIcon = {
                            if (value == selected) Icon(Icons.Rounded.Check, stringResource(R.string.selected), Modifier.size(20.dp), tint = p.ink)
                            else Spacer(Modifier.size(20.dp))
                        },
                        onClick = { open = false; if (value != selected) onSelect(value) },
                    )
                }
            }
        }
    }
}

/** 右边显示值和箭头，点了进下一级或弹对话框。[lines] 是值最多占几行 */
@Composable
fun LinkRow(
    title: String,
    value: String? = null,
    lines: Int = 1,
    @DrawableRes icon: Int? = null,
    onClick: () -> Unit,
) {
    val p = LocalPalette.current
    BaseRow(title, icon = icon, onClick = onClick) {
        if (value != null) {
            Text(
                value, style = Ds.Body, color = p.ink2, maxLines = lines, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End, modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.width(Ds.s1))
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = p.ink3)
    }
}

/** 圆形图标按钮，40 × 40。solid = 黑底白图标，否则浅灰底 */
@Composable
fun RoundIcon(icon: ImageVector, desc: String?, solid: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val circle = @Composable {
        Box(
            Modifier.size(40.dp).background(if (solid) p.ink else p.ghost, Ds.FullShape),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, desc, Modifier.size(20.dp), tint = if (solid) p.onInk else p.ink) }
    }
    if (onClick == null) Box(modifier) { circle() }
    // 能点的时候：圆还是 40，可点区域补到 48
    else Box(modifier.size(Ds.Touch).clip(Ds.FullShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { circle() }
}

/** 滑块：细轨道 + 白色圆钮 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PodsSlider(value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, onFinished: () -> Unit) {
    val p = LocalPalette.current
    Slider(
        value = value,
        onValueChange = onChange,
        onValueChangeFinished = onFinished,
        valueRange = range,
        thumb = { Box(Modifier.size(24.dp).shadow(Ds.Knob, Ds.FullShape).background(Color.White, Ds.FullShape)) },
        track = { s ->
            val fraction = ((s.value - s.valueRange.start) / (s.valueRange.endInclusive - s.valueRange.start)).coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(p.track, size = size, cornerRadius = r)
                drawRoundRect(p.ink, size = Size(size.width * fraction, size.height), cornerRadius = r)
            }
        },
    )
}
