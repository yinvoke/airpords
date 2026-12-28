package com.yin.podsdroid.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yin.podsdroid.BatteryTime
import com.yin.podsdroid.EarBattery
import com.yin.podsdroid.EarTime
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.ListeningMode
import kotlinx.coroutines.delay
import java.util.Date
import kotlin.math.roundToInt

/** 「3.5 小时」「40 分钟」，算不出来时写原因；null 是刚连上、还没读到。要用一段时间才能预估的另外提示，见 [BatteryTime.needsUse] */
@Composable
internal fun earTimeText(time: EarTime?): String = when (time) {
    null -> "—"
    EarTime.Learning -> stringResource(R.string.time_estimating)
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

// ───────────────────────── 主页「预计可用」胶囊入口 ─────────────────────────

/** 紧贴三环电量下方的胶囊入口：左图标与标题，右侧带语义色的左右耳预估摘要 */
@Composable
internal fun BatteryTimeCapsule(state: UiState, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val time = state.batteryTime
    val battery = state.aap.battery
    val leftLevel = battery?.left?.level ?: state.ble?.left
    val rightLevel = battery?.right?.level ?: state.ble?.right

    Row(
        modifier
            .padding(horizontal = Ds.Margin)
            .fillMaxWidth()
            .heightIn(min = Ds.Touch)
            .shadow(
                if (p.dark) 0.dp else 20.dp, Ds.FullShape, clip = false,
                ambientColor = Color(0x66000000), spotColor = Color(0x66000000),
            )
            .clip(Ds.FullShape)
            .background(p.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = Ds.s4, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_tile_time), null, Modifier.size(18.dp), tint = p.ink)
        Spacer(Modifier.width(Ds.s2))
        Text(
            stringResource(R.string.battery_time),
            style = Ds.FieldTitle.copy(fontSize = 14.sp),
            color = p.ink,
            maxLines = 1,
        )
        Spacer(Modifier.width(Ds.s3))
        if (time?.needsUse == true) {
            Text(
                stringResource(R.string.time_needs_use),
                modifier = Modifier.weight(1f),
                style = Ds.Label,
                color = p.ink2,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                capsuleSummaryText(time?.left?.time, leftLevel, time?.right?.time, rightLevel),
                modifier = Modifier.weight(1f),
                style = Ds.Label.copy(fontSize = 13.5.sp, fontFeatureSettings = "tnum"),
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(Ds.s1))
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = p.ink3)
    }
}

@Composable
private fun capsuleSummaryText(
    left: EarTime?,
    leftLevel: Int?,
    right: EarTime?,
    rightLevel: Int?,
): AnnotatedString {
    val p = LocalPalette.current
    val lShort = stringResource(R.string.left_short)
    val rShort = stringResource(R.string.right_short)
    val lText = earTimeText(left)
    val rText = earTimeText(right)
    val lColor = capsuleValueColor(left, leftLevel)
    val rColor = capsuleValueColor(right, rightLevel)
    val lBold = left is EarTime.Left || left == EarTime.Charging
    val rBold = right is EarTime.Left || right == EarTime.Charging
    return buildAnnotatedString {
        withStyle(SpanStyle(color = p.ink2, fontWeight = FontWeight.Medium)) { append("$lShort\u00a0") }
        withStyle(SpanStyle(color = lColor, fontWeight = if (lBold) FontWeight.SemiBold else FontWeight.Medium)) {
            append(lText.replace(' ', '\u00a0'))
        }
        withStyle(SpanStyle(color = p.ink2, fontWeight = FontWeight.Medium)) { append(" · $rShort\u00a0") }
        withStyle(SpanStyle(color = rColor, fontWeight = if (rBold) FontWeight.SemiBold else FontWeight.Medium)) {
            append(rText.replace(' ', '\u00a0'))
        }
    }
}

@Composable
private fun capsuleValueColor(time: EarTime?, level: Int?): Color {
    val p = LocalPalette.current
    return when (time) {
        EarTime.Charging -> p.on
        is EarTime.Left -> levelColor(level, charging = false) ?: p.ink
        else -> p.ink2
    }
}

/** 数字放大，单位小一号、灰色；没有数字时用 [words] 写原因 */
@Composable
private fun EarTimeValue(
    time: EarTime?,
    size: TextUnit,
    words: TextStyle,
    modifier: Modifier = Modifier,
    valueColor: Color = LocalPalette.current.ink,
    wordsColor: Color = LocalPalette.current.ink2,
) {
    val p = LocalPalette.current
    val text = earTimeText(time)
    if (time !is EarTime.Left) return Text(text, modifier, style = words, color = wordsColor)
    val unit = text.indexOfLast { it.isDigit() } + 1
    Text(
        buildAnnotatedString {
            append(text)
            addStyle(Ds.Label.toSpanStyle().copy(color = p.ink2, letterSpacing = 0.sp), unit, text.length)
        },
        modifier, style = Ds.Num.copy(fontSize = size), color = valueColor, maxLines = 1, softWrap = false,
    )
}

// ───────────────────────── 「预计可用」二级页 ─────────────────────────

/** 顶部双耳剩余与分格耗尽条一体卡，下方依次展示「各模式可用」和「充满电预计续航」两张紧凑静态对照表 */
@Composable
internal fun BatteryTimeContent(state: UiState) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val time = state.batteryTime
    val battery = state.aap.battery
    val leftLevel = battery?.left?.level ?: state.ble?.left
    val rightLevel = battery?.right?.level ?: state.ble?.right
    val leftCharging = battery?.left?.charging ?: state.ble?.leftCharging ?: false
    val rightCharging = battery?.right?.charging ?: state.ble?.rightCharging ?: false
    val supportsAnc = AirPodsModels.supportsAnc(state.aap.info?.modelNumber)

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(time?.counting) {
        nowMs = System.currentTimeMillis()
        while (time?.counting == true) {
            delay(60_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val timeFormat = remember(ctx) { DateFormat.getTimeFormat(ctx) }
    fun clockUntil(minutes: Int) = timeFormat.format(Date(nowMs + minutes * 60_000L))

    val left = time?.left
    val right = time?.right
    val needsUse = time?.needsUse == true
    val hasActive = left?.time is EarTime.Left || right?.time is EarTime.Left
    val isRough = listOfNotNull(left, right).any { it.rough && it.time is EarTime.Left }
    val modeLabel = state.aap.reportedMode?.let { stringResource(it.labelRes) }

    Spacer(Modifier.height(Ds.s3))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Row(Modifier.height(IntrinsicSize.Min).padding(vertical = Ds.s5)) {
            EarHeroCell(
                ear = stringResource(R.string.left),
                time = left?.time,
                level = leftLevel,
                charging = leftCharging,
                clockUntil = ::clockUntil,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.fillMaxHeight().width(1.dp).background(p.line))
            EarHeroCell(
                ear = stringResource(R.string.right),
                time = right?.time,
                level = rightLevel,
                charging = rightCharging,
                clockUntil = ::clockUntil,
                modifier = Modifier.weight(1f),
            )
        }
        if (needsUse || hasActive) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
            Column(Modifier.padding(start = Ds.s5, end = Ds.s5, top = Ds.s4, bottom = Ds.s5)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.time_depletion), Modifier.weight(1f), style = Ds.Label, color = p.ink2)
                    if (isRough) {
                        Box(
                            Modifier
                                .clip(Ds.FullShape)
                                .background(p.ghost)
                                .padding(horizontal = Ds.s2, vertical = 2.dp),
                        ) {
                            Text(
                                stringResource(R.string.time_rough_badge),
                                style = Ds.Foot.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = p.ink2,
                            )
                        }
                        if (supportsAnc && modeLabel != null) Spacer(Modifier.width(6.dp))
                    }
                    if (supportsAnc && modeLabel != null) {
                        Text(modeLabel, style = Ds.Label.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
                    }
                }
                Spacer(Modifier.height(Ds.s3))
                if (needsUse) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (left?.time == EarTime.Learning) {
                            DepletionTrackRow(stringResource(R.string.left_short), filled = 0, activeColor = p.ink, endText = stringResource(R.string.time_estimating), endMuted = true)
                        }
                        if (right?.time == EarTime.Learning) {
                            DepletionTrackRow(stringResource(R.string.right_short), filled = 0, activeColor = p.ink, endText = stringResource(R.string.time_estimating), endMuted = true)
                        }
                    }
                    Spacer(Modifier.height(Ds.s3))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(Ds.SmallShape)
                            .background(p.ghost)
                            .padding(horizontal = 14.dp, vertical = Ds.s3),
                    ) {
                        Text(stringResource(R.string.time_needs_use), style = Ds.Label.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
                        Spacer(Modifier.height(2.dp))
                        Text(stringResource(R.string.time_learning_note), style = Ds.Label.copy(fontWeight = FontWeight.Normal), color = p.ink2)
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                        EarDepletionTrack(stringResource(R.string.left_short), left, leftLevel, ::clockUntil)
                        EarDepletionTrack(stringResource(R.string.right_short), right, rightLevel, ::clockUntil)
                    }
                }
            }
        }
    }

    val currentMode = state.aap.reportedMode
    val byModeRows = if (!supportsAnc || needsUse) emptyList() else modeOrder.map { mode ->
        EarLine(
            title = stringResource(mode.labelRes),
            left = left?.byMode?.get(mode.ordinal)?.let { minutesText(it) },
            right = right?.byMode?.get(mode.ordinal)?.let { minutesText(it) },
            mode = mode,
            now = mode == currentMode,
            showCurrentPill = mode == currentMode,
        )
    }
    val fullRows = if (needsUse) emptyList() else if (supportsAnc) {
        modeOrder.map { mode ->
            EarLine(
                title = stringResource(mode.labelRes),
                left = left?.fullByMode?.get(mode.ordinal)?.let { minutesText(it) },
                right = right?.fullByMode?.get(mode.ordinal)?.let { minutesText(it) },
                mode = mode,
                now = mode == currentMode,
                showCurrentPill = false,
            )
        }
    } else {
        listOf(
            EarLine(
                title = stringResource(R.string.time_full),
                left = left?.full?.let { minutesText(it) },
                right = right?.full?.let { minutesText(it) },
            ),
        )
    }

    EarTables(
        listOf(
            stringResource(R.string.caption_by_mode) to byModeRows,
            stringResource(R.string.caption_full_by_mode) to fullRows,
        ),
    )

    if (isRough) {
        Hint(stringResource(R.string.time_rough_hint))
    }
}

@Composable
private fun EarHeroCell(
    ear: String,
    time: EarTime?,
    level: Int?,
    charging: Boolean,
    clockUntil: (Int) -> String,
    modifier: Modifier,
) {
    val p = LocalPalette.current
    val lvlTone = levelColor(level, charging)
    val wordColor = if (time == EarTime.Charging) p.on else p.ink2
    val sub = when (time) {
        is EarTime.Left -> stringResource(R.string.time_until, clockUntil(time.minutes))
        EarTime.Learning -> stringResource(R.string.time_estimating_sub)
        else -> null
    }
    Column(modifier.padding(horizontal = Ds.s5)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(ear, style = Ds.Label, color = p.ink2)
            if (charging) {
                Image(
                    painterResource(R.drawable.ic_bolt), stringResource(R.string.charging),
                    Modifier.padding(start = 3.dp).size(12.dp), colorFilter = ColorFilter.tint(p.on),
                )
            }
            Spacer(Modifier.weight(1f))
            if (level != null) {
                Box(
                    Modifier
                        .clip(Ds.FullShape)
                        .background(p.ghost)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        "$level%",
                        style = Ds.Foot.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = lvlTone ?: p.ink,
                    )
                }
            }
        }
        Box(Modifier.padding(top = 6.dp).heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
            EarTimeValue(
                time = time,
                size = Ds.Num.fontSize,
                words = Ds.Title.copy(fontSize = 18.sp),
                valueColor = levelColor(level, charging = false) ?: p.ink,
                wordsColor = wordColor,
            )
        }
        if (sub != null) {
            Text(sub, Modifier.padding(top = Ds.s1), style = Ds.Foot.copy(fontFeatureSettings = "tnum"), color = p.ink2)
        }
    }
}

/** 充电中与未佩戴的耳机不展示在耗尽时间条中 */
@Composable
private fun EarDepletionTrack(
    shortLabel: String,
    ear: EarBattery?,
    level: Int?,
    clockUntil: (Int) -> String,
) {
    val p = LocalPalette.current
    when (val t = ear?.time) {
        EarTime.Learning -> DepletionTrackRow(
            shortLabel = shortLabel,
            filled = 0,
            activeColor = p.ink,
            endText = stringResource(R.string.time_estimating),
            endMuted = true,
        )
        is EarTime.Left -> {
            val filled = (((level ?: 0) / 100f) * SEGMENT_COUNT).roundToInt().coerceIn(1, SEGMENT_COUNT)
            val color = levelColor(level, charging = false) ?: if (ear.rough) p.ink.copy(alpha = 0.48f) else p.ink
            DepletionTrackRow(
                shortLabel = shortLabel,
                filled = filled,
                activeColor = color,
                endText = clockUntil(t.minutes),
                endMuted = false,
            )
        }
        else -> {}
    }
}

@Composable
private fun DepletionTrackRow(
    shortLabel: String,
    filled: Int,
    activeColor: Color,
    endText: String,
    endMuted: Boolean,
) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(shortLabel, Modifier.width(20.dp), style = Ds.Label.copy(fontWeight = FontWeight.SemiBold), color = p.ink2)
        Spacer(Modifier.width(10.dp))
        SegmentedCapsuleBar(filled, activeColor, Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Text(
            endText,
            Modifier.widthIn(min = 52.dp),
            style = Ds.Foot.copy(
                fontWeight = if (endMuted) FontWeight.Medium else FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = if (endMuted) p.ink2 else p.ink,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

/** 22 格等距分格胶囊进度条：外层胶囊裁切出两端圆弧，内里为清晰分格 */
@Composable
private fun SegmentedCapsuleBar(filled: Int, activeColor: Color, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val trackColor = p.track.copy(alpha = 0.72f)
    Canvas(modifier.height(10.dp).clip(Ds.FullShape)) {
        val gap = 3.dp.toPx()
        val segW = (size.width - gap * (SEGMENT_COUNT - 1)) / SEGMENT_COUNT
        if (segW <= 0f) return@Canvas
        val corner = CornerRadius(1.5.dp.toPx())
        for (i in 0 until SEGMENT_COUNT) {
            drawRoundRect(
                color = if (i < filled) activeColor else trackColor,
                topLeft = Offset(i * (segW + gap), 0f),
                size = Size(segW, size.height),
                cornerRadius = corner,
            )
        }
    }
}

/** @param now 正在用的模式，整行加粗；[showCurrentPill] 仅在「各模式可用」中显示黑底「当前」徽标 */
private class EarLine(
    val title: String,
    val left: String?,
    val right: String?,
    val mode: ListeningMode? = null,
    val now: Boolean = false,
    val showCurrentPill: Boolean = false,
)

/** 几张左右耳紧凑对照表，各张的列宽统一对齐；纯静态不可点击 */
@Composable
private fun EarTables(tables: List<Pair<String, List<EarLine>>>) {
    val p = LocalPalette.current
    val shown = tables.map { (caption, lines) -> caption to lines.filter { it.left != null || it.right != null } }.filter { it.second.isNotEmpty() }
    val lines = shown.flatMap { it.second }
    if (lines.isEmpty()) return
    val ears = listOf(stringResource(R.string.left), stringResource(R.string.right))
    val currentBadge = stringResource(R.string.time_current_badge)

    // 每列按自己最长的那个时间定宽；剩下的地方放得下名称（含「当前」徽标）才带图标
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    fun widest(texts: List<String>, style: TextStyle = CompactValueStrong) =
        with(density) { texts.maxOf { measurer.measure(it, style).size.width }.toDp() }
    val columns = listOf(
        widest(lines.mapNotNull { it.left } + ears[0]) + Ds.s3,
        widest(lines.mapNotNull { it.right } + ears[1]) + Ds.s3,
    )
    val badgeRoom = if (lines.any { it.showCurrentPill }) widest(listOf(currentBadge), CurrentPillStyle) + 18.dp else 0.dp
    val room = LocalConfiguration.current.screenWidthDp.dp - Ds.Margin * 2 - 36.dp - columns[0] - columns[1] - badgeRoom
    val icons = widest(lines.map { it.title }, CompactTitleStrong) + CompactIcon + 9.dp <= room

    shown.forEach { (caption, rows) ->
        Row(
            Modifier.padding(start = Ds.Margin + Ds.s3, end = Ds.Margin + 18.dp, top = Ds.s4, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(caption, Modifier.weight(1f), style = Ds.Foot.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = p.ink2)
            ears.forEachIndexed { i, ear ->
                Text(
                    ear,
                    Modifier.width(columns[i]),
                    style = Ds.Foot.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    color = p.ink2,
                    textAlign = TextAlign.End,
                )
            }
        }
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Column(Modifier.padding(vertical = Ds.s1)) {
                rows.forEachIndexed { idx, line ->
                    if (idx > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(p.line))
                    val titleStyle = if (line.now) CompactTitleStrong else CompactTitle
                    val valStyle = if (line.now) CompactValueStrong else CompactValue
                    val valueColor = if (line.now) p.ink else p.ink2
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 18.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (icons && line.mode != null) {
                            ModeIcon(line.mode, valueColor, Modifier.size(CompactIcon))
                            Spacer(Modifier.width(9.dp))
                        }
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                line.title,
                                Modifier.weight(1f, fill = false),
                                style = titleStyle.copy(hyphens = Hyphens.Auto),
                                color = p.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (line.showCurrentPill) {
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    Modifier
                                        .clip(Ds.FullShape)
                                        .background(p.ink)
                                        .padding(horizontal = 6.dp, vertical = 1.5.dp),
                                ) {
                                    Text(currentBadge, style = CurrentPillStyle, color = p.onInk, maxLines = 1)
                                }
                            }
                        }
                        listOf(line.left, line.right).forEachIndexed { i, text ->
                            Text(
                                text ?: "—",
                                Modifier.width(columns[i]),
                                style = if (text == null) CompactValue else valStyle,
                                color = if (text == null) p.ink3 else valueColor,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val SEGMENT_COUNT = 22
private val CompactIcon = 17.dp
private val CompactTitle = Ds.Detail
private val CompactTitleStrong = Ds.Detail.copy(fontWeight = FontWeight.SemiBold)
private val CompactValue = Ds.Detail.copy(fontSize = 13.5.sp, fontFeatureSettings = "tnum")
private val CompactValueStrong = CompactValue.copy(fontWeight = FontWeight.SemiBold)
private val CurrentPillStyle = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, lineHeight = 13.sp)
