package com.yin.podsdroid.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yin.podsdroid.PeriodSummary
import com.yin.podsdroid.PostureStats
import com.yin.podsdroid.PostureTrend
import com.yin.podsdroid.R
import com.yin.podsdroid.UsagePeriod
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun tiltLabel(angle: Int) = when {
    angle > 0 -> stringResource(R.string.posture_left_angle, angle)
    angle < 0 -> stringResource(R.string.posture_right_angle, -angle)
    else -> stringResource(R.string.posture_center)
}

@Composable
internal fun PostureTrends(summary: PeriodSummary) {
    val p = LocalPalette.current
    val view = LocalView.current
    val daily = summary.period != UsagePeriod.DAY
    var selected by rememberSaveable(summary.period, summary.endDate) { mutableStateOf<Int?>(null) }
    val bar = selected?.let { summary.bars.getOrNull(it) }
    val stats = if (bar == null) summary.posture else bar.posture ?: PostureStats()
    val angles = stats.angles
    val rightTone = p.ink.copy(alpha = if (p.dark) 0.42f else 0.34f)
    val title = when (summary.period) {
        UsagePeriod.DAY -> R.string.posture_today
        UsagePeriod.WEEK -> R.string.posture_week
        UsagePeriod.MONTH -> R.string.posture_month
    }
    Column(Modifier.padding(horizontal = Ds.s5, vertical = 16.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(
                    if (bar != null) Modifier.clickable {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        selected = null
                    } else Modifier,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (bar == null) stringResource(title) else barSlotTitle(bar, summary.period),
                Modifier.weight(1f), style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold), color = p.ink,
            )
            if (bar != null) {
                Box(
                    Modifier
                        .clip(Ds.FullShape)
                        .background(p.ghost)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        stringResource(R.string.usage_back_overview),
                        style = Ds.Foot.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                        color = p.ink2,
                    )
                }
                Spacer(Modifier.width(Ds.s2))
            }
            Text(
                stringResource(if (bar != null && bar.posture == null) R.string.posture_missing else R.string.posture_share),
                style = Ds.Foot.copy(fontFeatureSettings = "tnum"), color = p.ink2,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShareLabel(p.ink, R.string.posture_down, stats.downShare)
            Spacer(Modifier.weight(1f))
            angles.meanDown?.let {
                Text(stringResource(R.string.posture_mean_down, it), style = Ds.Foot.copy(fontFeatureSettings = "tnum"), color = p.ink2)
            }
        }
        val select: (Int?) -> Unit = { idx ->
            if (idx != selected) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            selected = idx
        }
        if (daily) ShareBars(summary, selected, false, rightTone, select)
        if (summary.posture.angles.seconds > 0) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Ds.s3)) {
                ShareLabel(p.ink, R.string.posture_left, angles.leftShare)
                ShareLabel(rightTone, R.string.posture_right, angles.rightShare)
                Spacer(Modifier.weight(1f))
                angles.meanTilt?.let {
                    Text(stringResource(R.string.posture_mean_tilt, tiltLabel(it)), style = Ds.Foot.copy(fontFeatureSettings = "tnum"), color = p.ink2)
                }
            }
            if (daily) ShareBars(summary, selected, true, rightTone, select)
        }
        if (daily) {
            Spacer(Modifier.height(6.dp))
            ChartXAxis(summary, selected)
            val trend = remember(summary.bars) { PostureTrend(summary.bars) }
            val summaryText = buildPostureSummary(summary, trend)
            if (summaryText != null) {
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.ghost)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                ) {
                    Text(
                        summaryText,
                        style = Ds.Foot.copy(fontSize = 12.5.sp, lineHeight = 19.5.sp),
                        color = p.ink,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShareLabel(color: Color, label: Int, share: Float?) {
    val value = if (share == null) stringResource(R.string.posture_empty)
    else stringResource(R.string.posture_percent, (share * 100).roundToInt())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Ds.s1)) {
        Box(Modifier.size(7.dp).background(color, Ds.FullShape))
        Text(stringResource(label), style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = LocalPalette.current.ink2)
        Text(value, style = Ds.Foot.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = LocalPalette.current.ink)
    }
}

/** 每天同一满刻度 100%。无监测留空，监测到 0% 在底部留短线。两张图点选同一天。 */
@Composable
private fun ShareBars(
    summary: PeriodSummary,
    selected: Int?,
    tilt: Boolean,
    rightTone: Color,
    select: (Int?) -> Unit,
) {
    val p = LocalPalette.current
    val label = stringResource(if (tilt) R.string.posture_tilt else R.string.posture_down)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).inspectChart(summary, label, selected, select)) {
        summary.bars.forEachIndexed { index, bar ->
            val first = if (tilt) bar.posture?.angles?.leftShare else bar.posture?.downShare
            val second = if (tilt) bar.posture?.angles?.rightShare else null
            val muted = selected != null && selected != index
            Canvas(Modifier.weight(1f).height(52.dp)) {
                if (selected == index) drawRect(p.ghost)
                drawLine(p.line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
                drawLine(p.track, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                if (first == null) return@Canvas
                val width = minOf(18.dp.toPx(), size.width * if (tilt) 0.36f else 0.62f)
                fun column(share: Float, x: Float, color: Color) {
                    val height = (share * size.height).coerceAtLeast(2.dp.toPx())
                    val radius = minOf(3.dp.toPx(), width / 2)
                    drawRoundRect(
                        color, Offset(x - width / 2, size.height - height), Size(width, height),
                        CornerRadius(radius), alpha = if (muted) 0.25f else 1f,
                    )
                }
                if (second == null) column(first, center.x, p.ink)
                else {
                    column(first, center.x - width * 0.6f, p.ink)
                    column(second, center.x + width * 0.6f, rightTone)
                }
            }
        }
    }
}

/** 将前 30 天姿态变化、低头习惯与左右偏头倾向合并成结论型一句话；一直居中不提及，由偏转正时给予正向反馈 */
@Composable
private fun buildPostureSummary(summary: PeriodSummary, trend: PostureTrend): String? {
    val compareClause = if (summary.period == UsagePeriod.MONTH) {
        val now = summary.posture.downShare
        val prior = summary.previousPosture.downShare
        if (now != null && prior != null) {
            val diff = ((now - prior) * 100).roundToInt()
            when {
                diff <= -3 -> stringResource(R.string.posture_month_improved)
                diff >= 3 -> stringResource(R.string.posture_month_worse)
                else -> stringResource(R.string.posture_month_same)
            }
        } else null
    } else null

    val habitClauses = buildList {
        if (trend.downDays >= PostureTrend.MIN_DAYS) {
            add(
                when {
                    trend.mostlyDown == 0 -> stringResource(R.string.posture_down_rare)
                    trend.mostlyDown * 2 >= trend.downDays -> stringResource(R.string.posture_down_often)
                    else -> stringResource(R.string.posture_down_sometimes)
                },
            )
        }
        if (trend.tiltedDays >= PostureTrend.MIN_DAYS) {
            val prevTilted = summary.period == UsagePeriod.MONTH &&
                (summary.previousPosture.angles.meanTilt?.let { abs(it) >= PostureTrend.LEAN } == true)
            val tiltClause = when {
                trend.left == 0 && trend.right == 0 ->
                    if (prevTilted) stringResource(R.string.posture_tilt_straightened) else null
                trend.left > trend.right -> stringResource(R.string.posture_tilt_left_more)
                trend.right > trend.left -> stringResource(R.string.posture_tilt_right_more)
                else -> stringResource(R.string.posture_tilt_even)
            }
            if (tiltClause != null) add(tiltClause)
        }
    }

    if (compareClause == null && habitClauses.isEmpty()) return null
    val minorSep = stringResource(R.string.posture_summary_sep_minor)
    val majorSep = stringResource(R.string.posture_summary_sep_major)
    val endMark = stringResource(R.string.posture_summary_end)
    val habitPart = habitClauses.joinToString(minorSep)
    val combined = when {
        compareClause != null && habitPart.isNotEmpty() -> "$compareClause$majorSep$habitPart"
        compareClause != null -> compareClause
        else -> habitPart
    }
    return combined.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() } + endMark
}
