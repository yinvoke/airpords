package com.yin.podsdroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yin.podsdroid.BatteryTime
import com.yin.podsdroid.EarTime
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.ListeningMode

/** 「3.5 小时」「40 分钟」，算不出来时写原因；null 是刚连上、还没读到。要用一段时间才能预估的另外提示，见 [BatteryTime.needsUse] */
@Composable
internal fun earTimeText(time: EarTime?): String = when (time) {
    null, EarTime.Learning -> "—"
    EarTime.NotWorn -> stringResource(R.string.time_not_worn)
    EarTime.Charging -> stringResource(R.string.charging)
    is EarTime.Left -> minutesText(time.minutes)
}

/** 列表布局里那一行：「左 3.5 小时 · 右 4 小时」。字体放大到一行放不下时，只在两只耳机之间换行 */
@Composable
internal fun earTimesText(time: BatteryTime?): String =
    if (time?.needsUse == true) stringResource(R.string.time_needs_use)
    else stringResource(R.string.time_pair, earTimeText(time?.left?.time), earTimeText(time?.right?.time))
        .split(" · ").joinToString(" · ") { ear -> ear.replace(' ', '\u00a0').toList().joinToString("\u2060") }

/** [minutes] 是 [com.yin.podsdroid.shownMinutes] 取整过的 */
@Composable
private fun minutesText(minutes: Int): String = when {
    minutes == 0 -> stringResource(R.string.time_under_10)
    minutes < 60 -> stringResource(R.string.time_minutes, minutes)
    // 1 小时以上都是半小时的整数倍
    else -> stringResource(R.string.time_hours, if (minutes % 60 == 0) "${minutes / 60}" else "${minutes / 60}.5")
}

/** 主页左边的大卡片：左、右耳按现在的模式各还能用多久。标题和右边第一张小卡片对齐 */
@Composable
internal fun BatteryTimeTile(time: BatteryTime?, stacked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Tile(onClick, modifier) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            TileHead(R.drawable.ic_tile_time, stringResource(R.string.battery_time), stacked)
            if (time?.needsUse == true) {
                Text(
                    stringResource(R.string.time_needs_use), Modifier.padding(start = Ds.s4, end = Ds.s4, bottom = Ds.s4),
                    // 换行时两行差不多长，不留单个字
                    style = Ds.Label.copy(lineBreak = LineBreak.Heading), color = LocalPalette.current.ink2,
                )
            } else Column(Modifier.padding(start = Ds.s4, end = Ds.s4, bottom = Ds.s3)) {
                EarRow(stringResource(R.string.left), time?.left?.time)
                EarRow(stringResource(R.string.right), time?.right?.time)
            }
        }
    }
}

@Composable
private fun EarRow(ear: String, time: EarTime?) {
    // 换成「未佩戴」这类小字时行高不变
    Box(Modifier.fillMaxWidth().heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) {
        Row {
            Text(ear, Modifier.alignByBaseline(), style = Ds.Label, color = LocalPalette.current.ink2)
            Spacer(Modifier.weight(1f))
            EarTimeValue(time, 22.sp, Ds.Label, Modifier.alignByBaseline())
        }
    }
}

/** 数字放大，单位小一号、灰色；没有数字时用 [words] 写原因 */
@Composable
private fun EarTimeValue(time: EarTime?, size: TextUnit, words: TextStyle, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val text = earTimeText(time)
    if (time !is EarTime.Left) return Text(text, modifier, style = words, color = p.ink2)
    val unit = text.indexOfLast { it.isDigit() } + 1
    Text(
        buildAnnotatedString {
            append(text)
            addStyle(Ds.Label.toSpanStyle().copy(color = p.ink2, letterSpacing = 0.sp), unit, text.length)
        },
        modifier, style = Ds.Num.copy(fontSize = size), color = p.ink, maxLines = 1, softWrap = false,
    )
}

// ───────────────────────── 「预计可用」页 ─────────────────────────

/** 最上面是两只耳机现在还能用多久，下面左右并排对照：换成别的模式能用多久，和这副耳机的续航 */
@Composable
internal fun BatteryTimeContent(state: UiState) {
    val time = state.batteryTime
    val battery = state.aap.battery
    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Row(Modifier.height(IntrinsicSize.Min).padding(vertical = Ds.s5)) {
            EarNow(stringResource(R.string.left), time?.left?.time, battery?.left?.level, Modifier.weight(1f))
            Box(Modifier.fillMaxHeight().width(1.dp).background(LocalPalette.current.line))
            EarNow(stringResource(R.string.right), time?.right?.time, battery?.right?.level, Modifier.weight(1f))
        }
    }
    when {
        time == null -> {}
        time.needsUse -> Hint(stringResource(R.string.time_needs_use))
        // 已经有时间、但用得还少
        listOf(time.left, time.right).any { it.rough && it.time is EarTime.Left } -> Hint(stringResource(R.string.time_rough_hint))
    }

    val left = time?.left
    val right = time?.right
    val modes = if (!AirPodsModels.supportsAnc(state.aap.info?.modelNumber)) emptyList() else modeOrder.map { mode ->
        EarLine(
            stringResource(mode.labelRes), left?.byMode?.get(mode.ordinal)?.let { minutesText(it) }, right?.byMode?.get(mode.ordinal)?.let { minutesText(it) },
            mode, mode == state.aap.reportedMode,
        )
    }
    val life = listOf(
        EarLine(stringResource(R.string.time_full), left?.full?.let { minutesText(it) }, right?.full?.let { minutesText(it) }),
        EarLine(
            stringResource(R.string.time_per_ten),
            left?.perTen?.let { stringResource(R.string.time_minutes, it) }, right?.perTen?.let { stringResource(R.string.time_minutes, it) },
        ),
    )
    EarTables(listOf(stringResource(R.string.caption_by_mode) to modes, stringResource(R.string.caption_battery_life) to life))
}

@Composable
private fun EarNow(ear: String, time: EarTime?, level: Int?, modifier: Modifier) {
    val p = LocalPalette.current
    Column(modifier.padding(horizontal = Ds.s5)) {
        Text(ear, style = Ds.Label, color = p.ink2)
        Box(Modifier.padding(vertical = Ds.s1).heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
            EarTimeValue(time, Ds.Num.fontSize, Ds.Title)
        }
        Text(if (level == null) "—" else stringResource(R.string.battery_percent, level), style = Ds.Detail, color = p.ink2)
    }
}

/** @param now 正在用的模式，整行加粗 */
private class EarLine(val title: String, val left: String?, val right: String?, val mode: ListeningMode? = null, val now: Boolean = false)

/** 几张左右耳对照表，各张的列对齐。两只耳机都没有数字的行不显示，整张都没有就不显示这张 */
@Composable
private fun EarTables(tables: List<Pair<String, List<EarLine>>>) {
    val p = LocalPalette.current
    val shown = tables.map { (caption, lines) -> caption to lines.filter { it.left != null || it.right != null } }.filter { it.second.isNotEmpty() }
    val lines = shown.flatMap { it.second }
    if (lines.isEmpty()) return
    val ears = listOf(stringResource(R.string.left), stringResource(R.string.right))

    // 每列按自己最长的那个时间定宽；剩下的地方放得下名称才带图标
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    fun widest(texts: List<String>) = with(density) { texts.maxOf { measurer.measure(it, StrongBody).size.width }.toDp() }
    val columns = listOf(
        widest(lines.mapNotNull { it.left } + ears[0]) + Ds.s4,
        widest(lines.mapNotNull { it.right } + ears[1]) + Ds.s4,
    )
    val room = LocalConfiguration.current.screenWidthDp.dp - Ds.Margin * 2 - Ds.s5 * 2 - columns[0] - columns[1]
    val icons = widest(lines.map { it.title }) + TileIcon + Ds.s3 <= room

    shown.forEach { (caption, rows) ->
        Row(
            Modifier.padding(start = Ds.Margin + Ds.s3, end = Ds.Margin + Ds.s5, top = Ds.s6, bottom = Ds.s2),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(caption, Modifier.weight(1f), style = Ds.Label, color = p.ink2)
            ears.forEachIndexed { i, ear -> Text(ear, Modifier.width(columns[i]), style = Ds.Label, color = p.ink2, textAlign = TextAlign.End) }
        }
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Rows(rows.map { line ->
                {
                    val style = if (line.now) StrongBody else Ds.Body
                    val value = if (line.now) p.ink else p.ink2
                    Row(Modifier.heightIn(min = Ds.Row).padding(horizontal = Ds.s5, vertical = Ds.s2), verticalAlignment = Alignment.CenterVertically) {
                        if (icons && line.mode != null) {
                            ModeIcon(line.mode, value, Modifier.size(TileIcon))
                            Spacer(Modifier.width(Ds.s3))
                        }
                        Text(line.title, Modifier.weight(1f), style = style.copy(hyphens = Hyphens.Auto), color = p.ink)
                        listOf(line.left, line.right).forEachIndexed { i, time ->
                            Text(
                                time ?: "—", Modifier.width(columns[i]), style = if (time == null) Ds.Body else style,
                                color = if (time == null) p.ink3 else value, textAlign = TextAlign.End,
                            )
                        }
                    }
                }
            })
        }
    }
}

private val StrongBody = Ds.Body.copy(fontWeight = FontWeight.SemiBold)
