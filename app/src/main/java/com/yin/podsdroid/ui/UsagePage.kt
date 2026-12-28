package com.yin.podsdroid.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yin.podsdroid.FullChargeInfo
import com.yin.podsdroid.HealthAdvice
import com.yin.podsdroid.PeriodSummary
import com.yin.podsdroid.R
import com.yin.podsdroid.UsageBar
import com.yin.podsdroid.UsagePeriod
import com.yin.podsdroid.UsageSnapshot
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.summarizeUsage
import kotlinx.coroutines.flow.StateFlow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle as JavaTextStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

private enum class UsageChartTab { DURATION, VOLUME }

/** 「使用分析」页：听力健康（时长与音量）+ 独立电池健康（满电续航）+ 本地存储说明 */
@Composable
fun ColumnScope.UsageContent(
    usageFlow: StateFlow<UsageSnapshot>,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onClearUsage: () -> Unit,
) {
    val snapshot by usageFlow.collectAsStateWithLifecycle()
    var period by rememberSaveable { mutableStateOf(UsagePeriod.WEEK) }
    var chartTab by rememberSaveable { mutableStateOf(UsageChartTab.DURATION) }
    var selectedBar by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDisable by remember { mutableStateOf(false) }

    val currentHour = remember(snapshot.today) { LocalTime.now().hour }
    val summary = remember(snapshot, period, currentHour) { summarizeUsage(snapshot, period, currentHour) }
    val safeSelected = selectedBar?.takeIf { it in summary.bars.indices }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.usage_clear_title)) },
            text = { Text(stringResource(R.string.usage_clear_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    selectedBar = null
                    onClearUsage()
                }) {
                    Text(stringResource(R.string.usage_clear_confirm), color = LocalPalette.current.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (confirmDisable) {
        AlertDialog(
            onDismissRequest = { confirmDisable = false },
            title = { Text(stringResource(R.string.usage_disable_title)) },
            text = { Text(stringResource(R.string.usage_disable_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDisable = false
                    selectedBar = null
                    onClearUsage()
                    onToggleEnabled(false)
                }) {
                    Text(stringResource(R.string.usage_disable_confirm), color = LocalPalette.current.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisable = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    Spacer(Modifier.height(Ds.s2))
    if (!enabled) {
        UsagePausedBanner { onToggleEnabled(true) }
        Spacer(Modifier.height(Ds.s3))
    }
    PeriodSwitcher(period) {
        period = it
        selectedBar = null
    }

    // 1. 听力健康：1×2 核心指标 + 统一「时长 / 音量」交互图卡 + 内嵌护耳建议
    Caption(stringResource(R.string.usage_health_caption))
    HealthKpiRow(summary)
    HealthChartCard(
        summary = summary,
        tab = chartTab,
        selectedBar = safeSelected,
        onTab = {
            chartTab = it
            selectedBar = null
        },
        onSelectBar = { idx -> selectedBar = if (selectedBar == idx) null else idx },
    )

    // 2. 电池健康 · 满电续航（独立区块，只保留紧凑四模式满电表）
    BatteryHealthSection(snapshot.fullCharge)

    // 3. 本地存储告知与管理操作
    LocalStorageNotice(
        recordedDays = snapshot.recordedDays,
        enabled = enabled,
        onClear = { confirmClear = true },
        onToggle = { if (enabled) confirmDisable = true else onToggleEnabled(true) },
    )
}

@Composable
private fun UsagePausedBanner(onEnable: () -> Unit) {
    val p = LocalPalette.current
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Ds.s5, vertical = Ds.s4),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Ds.s3),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.usage_paused_title), style = Ds.FieldTitle, color = p.ink)
                Spacer(Modifier.height(2.dp))
                Text(stringResource(R.string.usage_paused_body), style = Ds.Foot.copy(lineHeight = 17.sp), color = p.ink2)
            }
            Box(
                Modifier
                    .clip(Ds.FullShape)
                    .background(p.ink)
                    .clickable(onClick = onEnable)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(stringResource(R.string.usage_enable_action), style = Ds.Foot.copy(fontWeight = FontWeight.SemiBold), color = p.onInk, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PeriodSwitcher(selected: UsagePeriod, onSelect: (UsagePeriod) -> Unit) {
    val p = LocalPalette.current
    val view = LocalView.current
    val items = listOf(
        UsagePeriod.DAY to R.string.usage_period_day,
        UsagePeriod.WEEK to R.string.usage_period_week,
        UsagePeriod.MONTH to R.string.usage_period_month,
    )
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Row(Modifier.fillMaxWidth().padding(Ds.s1), horizontalArrangement = Arrangement.spacedBy(Ds.s1)) {
            items.forEach { (period, labelRes) ->
                val active = period == selected
                val bg by animateColorAsState(if (active) p.ink else Color.Transparent, label = "periodBg")
                val fg by animateColorAsState(if (active) p.onInk else p.ink2, label = "periodFg")
                Box(
                    Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(Ds.InnerShape)
                        .background(bg)
                        .clickable {
                            if (!active) {
                                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                onSelect(period)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(labelRes),
                        style = Ds.Detail.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
                        color = fg,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun HealthKpiRow(summary: PeriodSummary) {
    val p = LocalPalette.current
    val totalMin = (summary.totalWearSec / 60.0).roundToInt()
    val highMin = (summary.highVolSec / 60.0).roundToInt()
    val loudWarn = summary.highVolSec >= 10 * 60
    val delta = summary.deltaPercent
    val vsLabel = when (summary.period) {
        UsagePeriod.DAY -> stringResource(R.string.usage_vs_yesterday)
        UsagePeriod.WEEK -> stringResource(R.string.usage_vs_prev_week)
        UsagePeriod.MONTH -> ""
    }

    val useSub = if (summary.period == UsagePeriod.DAY) {
        if (summary.sessions > 0) {
            val base = stringResource(R.string.usage_sessions_count, summary.sessions)
            if (delta != null) "$base · $vsLabel ${signedPercent(delta)}" else base
        } else {
            stringResource(R.string.usage_empty_short)
        }
    } else {
        if (summary.totalWearSec > 0) {
            val base = stringResource(R.string.usage_daily_avg_inline, formatDurationPrecise(summary.dailyAvgSec))
            if (delta != null) "$base · ${signedPercent(delta)}" else base
        } else {
            stringResource(R.string.usage_empty_short)
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Ds.Margin)
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Ds.s3),
    ) {
        // 左：使用时长
        KpiTile(Modifier.weight(1f).fillMaxHeight()) {
            Text(stringResource(R.string.usage_card_time), style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = p.ink2)
            Spacer(Modifier.height(6.dp))
            DurationKpiValue(summary.totalWearSec)
            Spacer(Modifier.height(4.dp))
            Text(useSub, style = Ds.Foot.copy(fontFeatureSettings = "tnum"), color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // 右：平均音量
        KpiTile(Modifier.weight(1f).fillMaxHeight()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.usage_card_volume), Modifier.weight(1f), style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = p.ink2, maxLines = 1)
                summary.avgVolume?.let { vol -> VolumeBadge(vol) }
            }
            Spacer(Modifier.height(6.dp))
            if (summary.avgVolume != null) {
                Text(
                    buildAnnotatedString {
                        append("${summary.avgVolume}")
                        withStyle(SpanStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = p.ink2)) { append("%") }
                    },
                    style = Ds.Num.copy(fontSize = 22.sp, letterSpacing = (-0.5).sp),
                    color = p.ink,
                    maxLines = 1,
                )
            } else {
                Text("—", style = Ds.Num.copy(fontSize = 22.sp), color = p.ink3)
            }
            Spacer(Modifier.height(4.dp))
            if (summary.avgVolume != null && summary.peakVolume != null) {
                val highText = stringResource(R.string.usage_high_vol_inline, formatDurationCompact(highMin))
                Text(
                    buildAnnotatedString {
                        append(stringResource(R.string.usage_peak_inline, summary.peakVolume))
                        append(" · ")
                        withStyle(
                            SpanStyle(
                                color = if (loudWarn) p.warn else p.ink2,
                                fontWeight = if (loudWarn) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                        ) {
                            append(highText)
                        }
                    },
                    style = Ds.Foot.copy(fontFeatureSettings = "tnum"),
                    color = p.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(stringResource(R.string.usage_vol_empty_short), style = Ds.Foot, color = p.ink2, maxLines = 1)
            }
        }
    }
}

@Composable
private fun KpiTile(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(
        modifier
            .shadow(
                if (p.dark) 0.dp else 20.dp, Ds.InnerShape, clip = false,
                ambientColor = Color(0x66000000), spotColor = Color(0x66000000),
            )
            .clip(Ds.InnerShape)
            .background(p.surface)
            .padding(horizontal = Ds.s4, vertical = 14.dp),
        content = content,
    )
}

@Composable
private fun VolumeBadge(volume: Int) {
    val p = LocalPalette.current
    val (label, fg, bg) = when {
        volume < 60 -> Triple(stringResource(R.string.usage_vol_safe), p.on, p.on.copy(alpha = if (p.dark) 0.16f else 0.12f))
        volume < 80 -> Triple(stringResource(R.string.usage_vol_mod), p.ink, p.ghost)
        else -> Triple(stringResource(R.string.usage_vol_loud), p.warn, p.warn.copy(alpha = if (p.dark) 0.18f else 0.14f))
    }
    StatusPill(label, fg, bg)
}

@Composable
private fun StatusPill(text: String, fg: Color, bg: Color) {
    Box(
        Modifier
            .clip(Ds.FullShape)
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text, style = Ds.Foot.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp), color = fg, maxLines = 1)
    }
}

@Composable
private fun HealthChartCard(
    summary: PeriodSummary,
    tab: UsageChartTab,
    selectedBar: Int?,
    onTab: (UsageChartTab) -> Unit,
    onSelectBar: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val activeBar = selectedBar?.let { summary.bars.getOrNull(it) }

    val defaultTitle = when (tab) {
        UsageChartTab.DURATION -> when (summary.period) {
            UsagePeriod.DAY -> stringResource(R.string.usage_trend_day)
            UsagePeriod.WEEK -> stringResource(R.string.usage_trend_week)
            UsagePeriod.MONTH -> stringResource(R.string.usage_trend_month)
        }
        UsageChartTab.VOLUME -> when (summary.period) {
            UsagePeriod.DAY -> stringResource(R.string.usage_vol_day)
            UsagePeriod.WEEK -> stringResource(R.string.usage_vol_week)
            UsagePeriod.MONTH -> stringResource(R.string.usage_vol_month)
        }
    }

    val title = if (activeBar != null) barSlotTitle(activeBar, summary.period) else defaultTitle
    val subtitle = when (tab) {
        UsageChartTab.DURATION -> when {
            activeBar != null -> {
                val dur = formatDurationPrecise(activeBar.wearSec)
                if (activeBar.avgVolume != null) "$dur · ${stringResource(R.string.usage_vol_avg_short, activeBar.avgVolume)}" else dur
            }
            summary.totalWearSec > 0 -> stringResource(if (summary.period == UsagePeriod.MONTH) R.string.usage_tap_curve_hint else R.string.usage_tap_bar_hint)
            else -> ""
        }
        UsageChartTab.VOLUME -> when {
            activeBar != null -> activeBar.avgVolume?.let { v ->
                val tier = when {
                    v < 60 -> stringResource(R.string.usage_vol_safe)
                    v < 80 -> stringResource(R.string.usage_vol_mod)
                    else -> stringResource(R.string.usage_vol_loud)
                }
                "${stringResource(R.string.usage_vol_avg_short, v)} · $tier"
            } ?: stringResource(R.string.usage_vol_empty_short)
            summary.avgVolume != null -> stringResource(if (summary.period == UsagePeriod.MONTH) R.string.usage_tap_curve_hint else R.string.usage_tap_bar_hint)
            else -> ""
        }
    }

    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s3)) {
        // 顶部标题 + 右上角「时长 / 音量」切换
        Row(
            Modifier.fillMaxWidth().padding(start = Ds.s5, end = 18.dp, top = 16.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(Ds.s2),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(subtitle, style = Ds.Foot.copy(fontFeatureSettings = "tnum"), color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(
                Modifier
                    .clip(Ds.FullShape)
                    .background(p.ghost)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                listOf(
                    UsageChartTab.DURATION to R.string.usage_tab_time,
                    UsageChartTab.VOLUME to R.string.usage_tab_volume,
                ).forEach { (t, res) ->
                    val on = tab == t
                    Box(
                        Modifier
                            .clip(Ds.FullShape)
                            .background(if (on) p.surface else Color.Transparent)
                            .clickable {
                                if (!on) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    onTab(t)
                                }
                            }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    ) {
                        Text(
                            stringResource(res),
                            style = Ds.Foot.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
                            color = if (on) p.ink else p.ink2,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // 统一时间轴交互柱状图
        UsageBarChart(
            summary = summary,
            tab = tab,
            selectedBar = selectedBar,
            onSelect = { idx ->
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onSelectBar(idx)
            },
        )

        // 空状态或音量三档对应块
        if (tab == UsageChartTab.DURATION && summary.totalWearSec == 0) {
            EmptyNoteBlock(stringResource(R.string.usage_empty_title), stringResource(R.string.usage_empty_body))
        } else if (tab == UsageChartTab.VOLUME) {
            if (summary.avgVolume == null) {
                EmptyNoteBlock(stringResource(R.string.usage_vol_empty_title), stringResource(R.string.usage_vol_empty_body))
            } else {
                RowLine()
                VolumeTiersRow(summary.volTierPercents)
            }
        }

        // 卡片底部内嵌「护耳建议」
        RowLine()
        HealthAdviceBlock(summary.advice)
    }
}

@Composable
private fun UsageBarChart(
    summary: PeriodSummary,
    tab: UsageChartTab,
    selectedBar: Int?,
    onSelect: (Int) -> Unit,
) {
    val p = LocalPalette.current
    val bars = summary.bars
    val maxDurationMin = remember(bars) {
        val raw = bars.maxOfOrNull { it.wearSec / 60f } ?: 0f
        when {
            raw <= 60f -> 60f
            raw <= 120f -> 120f
            raw <= 180f -> 180f
            else -> ceil(raw / 60f) * 60f
        }
    }
    val avgMin = if (summary.period != UsagePeriod.DAY && summary.dailyAvgSec > 0) summary.dailyAvgSec / 60f else 0f
    val maxScaleLabel = if (tab == UsageChartTab.VOLUME) {
        "100%"
    } else {
        val hrs = maxDurationMin / 60f
        if (hrs == hrs.roundToInt().toFloat()) "${hrs.roundToInt()}h" else String.format(Locale.US, "%.1fh", hrs)
    }
    val refLabel = when {
        tab == UsageChartTab.VOLUME -> stringResource(R.string.usage_vol_limit)
        avgMin > 0f -> stringResource(R.string.usage_avg_line, formatDurationPrecise(summary.dailyAvgSec))
        else -> null
    }
    val refRatio = when {
        tab == UsageChartTab.VOLUME -> 0.8f
        avgMin > 0f -> (avgMin / maxDurationMin).coerceIn(0.08f, 0.92f)
        else -> null
    }
    val refColor = if (tab == UsageChartTab.VOLUME) p.warn else p.ink2
    val dense = summary.period != UsagePeriod.WEEK

    Column(Modifier.fillMaxWidth().padding(start = Ds.s5, end = Ds.s5, top = 4.dp, bottom = 14.dp)) {
        Box(Modifier.fillMaxWidth().height(126.dp)) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(126.dp)
                    .pointerInput(bars, tab) {
                        detectTapGestures { offset ->
                            if (bars.isEmpty() || size.width <= 0) return@detectTapGestures
                            val idx = ((offset.x / size.width) * bars.size).toInt().coerceIn(0, bars.lastIndex)
                            onSelect(idx)
                        }
                    },
            ) {
                val topPad = 18.dp.toPx()
                val bottomY = size.height - 1.dp.toPx()
                val plotH = (bottomY - topPad).coerceAtLeast(1f)
                val gridLine = p.line

                // 顶线、中线、底线
                drawLine(gridLine, Offset(0f, topPad), Offset(size.width, topPad), 1.dp.toPx())
                drawLine(gridLine, Offset(0f, topPad + plotH * 0.5f), Offset(size.width, topPad + plotH * 0.5f), 1.dp.toPx())
                drawLine(gridLine, Offset(0f, bottomY), Offset(size.width, bottomY), 1.dp.toPx())

                // 参考虚线（80% 警戒线 / 日均线）
                if (refRatio != null) {
                    val y = bottomY - plotH * refRatio
                    drawLine(
                        color = if (tab == UsageChartTab.VOLUME) p.warn.copy(alpha = 0.72f) else p.ink3,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                    )
                }

                // 30 天用平滑曲线折线图；日/周用柱状图
                if (summary.period == UsagePeriod.MONTH) {
                    val count = bars.size.coerceAtLeast(2)
                    val padX = 6.dp.toPx()
                    val stepX = (size.width - padX * 2f) / (count - 1).coerceAtLeast(1)
                    val strokeW = 2.4.dp.toPx()

                    // 计算各点坐标（音量模式下无数据的天跳过形成自然断点；时长模式下无数据记为 0）
                    val points = bars.mapIndexed { idx, bar ->
                        val x = padX + idx * stepX
                        val ratio: Float? = if (tab == UsageChartTab.DURATION) {
                            (bar.wearSec / 60f / maxDurationMin).coerceIn(0f, 1f)
                        } else {
                            bar.avgVolume?.let { (it / 100f).coerceIn(0f, 1f) }
                        }
                        ratio?.let { r -> Offset(x, bottomY - plotH * r) }
                    }
                    val hasLineData = if (tab == UsageChartTab.DURATION) summary.totalWearSec > 0 else summary.avgVolume != null
                    val lineColor = if (tab == UsageChartTab.VOLUME) {
                        val avg = summary.avgVolume ?: 0
                        when {
                            avg >= 80 -> p.warn
                            avg < 60 -> p.on
                            else -> p.ink
                        }
                    } else {
                        p.ink
                    }

                    if (hasLineData) {
                        // 把连续非空点分组画平滑曲线 + 柔和渐变底面积
                        val runs = mutableListOf<List<Offset>>()
                        var cur = mutableListOf<Offset>()
                        for (pt in points) {
                            if (pt != null) cur.add(pt)
                            else if (cur.isNotEmpty()) { runs.add(cur); cur = mutableListOf() }
                        }
                        if (cur.isNotEmpty()) runs.add(cur)

                        for (run in runs) {
                            if (run.size == 1) {
                                drawCircle(lineColor, 3.5.dp.toPx(), run[0])
                                continue
                            }
                            val linePath = Path().apply {
                                moveTo(run.first().x, run.first().y)
                                for (i in 0 until run.lastIndex) {
                                    val p0 = run[i]
                                    val p1 = run[i + 1]
                                    val midX = (p0.x + p1.x) / 2f
                                    cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                                }
                            }
                            val fillPath = Path().apply {
                                addPath(linePath)
                                lineTo(run.last().x, bottomY)
                                lineTo(run.first().x, bottomY)
                                close()
                            }
                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    0f to lineColor.copy(alpha = if (p.dark) 0.22f else 0.14f),
                                    1f to Color.Transparent,
                                    startY = topPad,
                                    endY = bottomY,
                                ),
                            )
                            drawPath(
                                path = linePath,
                                color = lineColor,
                                style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }

                        // 音量曲线中高于 80% 的点用橙色圆点标出
                        if (tab == UsageChartTab.VOLUME) {
                            bars.forEachIndexed { idx, bar ->
                                val pt = points[idx] ?: return@forEachIndexed
                                if ((bar.avgVolume ?: 0) >= 80) {
                                    drawCircle(p.surface, 4.dp.toPx(), pt)
                                    drawCircle(p.warn, 2.8.dp.toPx(), pt)
                                }
                            }
                        }
                    }

                    // 选中某一天时画纵向参考线与高亮点
                    selectedBar?.let { selIdx ->
                        val x = padX + selIdx * stepX
                        drawLine(p.ink3, Offset(x, topPad), Offset(x, bottomY), 1.dp.toPx())
                        points.getOrNull(selIdx)?.let { pt ->
                            val dotColor = if (tab == UsageChartTab.VOLUME) {
                                val v = bars[selIdx].avgVolume ?: 0
                                when {
                                    v < 60 -> p.on
                                    v < 80 -> p.ink
                                    else -> p.warn
                                }
                            } else {
                                p.ink
                            }
                            drawCircle(p.surface, 5.5.dp.toPx(), pt)
                            drawCircle(dotColor, 3.8.dp.toPx(), pt)
                        }
                    }
                } else {
                    // 柱状图（日 24h / 周 7d）
                    val count = bars.size.coerceAtLeast(1)
                    val slotW = size.width / count
                    val gap = (if (dense) 2.5.dp else 8.dp).toPx()
                    val maxBarW = (if (dense) 8.dp else 24.dp).toPx()
                    val barW = (slotW - gap).coerceIn(2.dp.toPx(), maxBarW)
                    val radius = CornerRadius(minOf(barW / 2f, 6.dp.toPx()))
                    val stubH = 3.dp.toPx()

                    bars.forEachIndexed { idx, bar ->
                        val x = idx * slotW + (slotW - barW) / 2f
                        val isSel = selectedBar == idx
                        val dim = selectedBar != null && !isSel
                        val ratio: Float? = if (tab == UsageChartTab.DURATION) {
                            if (bar.wearSec > 0) (bar.wearSec / 60f / maxDurationMin).coerceIn(0.05f, 1f) else null
                        } else {
                            bar.avgVolume?.let { (it / 100f).coerceIn(0.05f, 1f) }
                        }
                        if (ratio == null) {
                            drawRoundRect(
                                color = p.track.copy(alpha = if (dim) 0.32f else 0.7f),
                                topLeft = Offset(x, bottomY - stubH),
                                size = Size(barW, stubH),
                                cornerRadius = CornerRadius(stubH / 2f),
                            )
                        } else {
                            val h = max(stubH * 1.5f, plotH * ratio)
                            val baseColor = if (tab == UsageChartTab.DURATION) {
                                p.ink
                            } else {
                                val v = bar.avgVolume ?: 0
                                when {
                                    v < 60 -> p.on
                                    v < 80 -> p.ink
                                    else -> p.warn
                                }
                            }
                            val alpha = when {
                                isSel -> 1f
                                dim -> 0.22f
                                tab == UsageChartTab.VOLUME -> 0.88f
                                bar.isCurrent -> 1f
                                else -> 0.76f
                            }
                            drawRoundRect(
                                color = baseColor.copy(alpha = alpha),
                                topLeft = Offset(x, bottomY - h),
                                size = Size(barW, h),
                                cornerRadius = radius,
                            )
                        }
                    }
                }
            }

            // 顶部右侧刻度文字
            Text(
                maxScaleLabel,
                Modifier.align(Alignment.TopEnd).padding(top = 1.dp),
                style = Ds.Foot.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                color = p.ink3,
            )
            // 参考线标签（贴在右上侧稍下方，避免与顶刻度重叠）
            if (refLabel != null && refRatio != null) {
                val topOffset = (18f + (126f - 19f) * (1f - refRatio) - 16f).coerceIn(14f, 96f)
                Text(
                    refLabel,
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = topOffset.dp)
                        .background(p.surface)
                        .padding(start = 4.dp),
                    style = Ds.Foot.copy(
                        fontSize = 10.5.sp,
                        fontWeight = if (tab == UsageChartTab.VOLUME) FontWeight.SemiBold else FontWeight.Normal,
                        fontFeatureSettings = "tnum",
                    ),
                    color = refColor,
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        ChartXAxis(summary, selectedBar)
    }
}

@Composable
private fun ChartXAxis(summary: PeriodSummary, selectedBar: Int?) {
    val p = LocalPalette.current
    val todayText = stringResource(R.string.usage_today_short)
    when (summary.period) {
        UsagePeriod.DAY -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00", "06", "12", "18", "24").forEach { tick ->
                    Text(tick, style = Ds.Foot.copy(fontSize = 11.sp, fontFeatureSettings = "tnum"), color = p.ink2)
                }
            }
        }
        UsagePeriod.WEEK -> {
            Row(Modifier.fillMaxWidth()) {
                summary.bars.forEachIndexed { i, bar ->
                    val highlight = selectedBar == i || (selectedBar == null && bar.isCurrent)
                    val label = if (bar.isCurrent) todayText else bar.date?.let { shortWeekday(it.dayOfWeek) }.orEmpty()
                    Text(
                        label,
                        Modifier.weight(1f),
                        style = Ds.Foot.copy(fontSize = 11.sp, fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal),
                        color = if (highlight) p.ink else p.ink2,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
        UsagePeriod.MONTH -> {
            val bars = summary.bars
            val indices = listOf(0, 7, 14, 21, bars.lastIndex).distinct().filter { it in bars.indices }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                indices.forEach { idx ->
                    val bar = bars[idx]
                    val isLast = idx == bars.lastIndex
                    val label = if (isLast) todayText else bar.date?.let { "${it.monthValue}/${it.dayOfMonth}" }.orEmpty()
                    Text(
                        label,
                        style = Ds.Foot.copy(
                            fontSize = 11.sp,
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (isLast) p.ink else p.ink2,
                    )
                }
            }
        }
    }
}

@Composable
private fun VolumeTiersRow(percents: List<Int>) {
    val p = LocalPalette.current
    val tiers = listOf(
        Triple(stringResource(R.string.usage_vol_safe), "<60%", p.on to (percents.getOrElse(0) { 0 })),
        Triple(stringResource(R.string.usage_vol_mod), "60–79%", p.ink to (percents.getOrElse(1) { 0 })),
        Triple(stringResource(R.string.usage_vol_loud), "≥80%", p.warn to (percents.getOrElse(2) { 0 })),
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Ds.s5, vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(Ds.s2),
    ) {
        tiers.forEachIndexed { idx, (label, range, pair) ->
            val (dotColor, pct) = pair
            val warnText = idx == 2 && pct >= 20
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(p.ghost)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(dotColor, Ds.FullShape))
                    Spacer(Modifier.width(5.dp))
                    Text(label, style = Ds.Foot.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = p.ink2, maxLines = 1)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "$pct%",
                    style = Ds.Body.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = if (warnText) p.warn else p.ink,
                    maxLines = 1,
                )
                Text(range, style = Ds.Foot.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"), color = p.ink2, maxLines = 1)
            }
        }
    }
}

@Composable
private fun HealthAdviceBlock(advice: HealthAdvice) {
    val p = LocalPalette.current
    val (dot, tagRes, fg, bg, bodyRes) = when (advice) {
        HealthAdvice.PENDING -> AdviceUi(p.ink3, R.string.usage_advice_pending_tag, p.ink2, p.ghost, R.string.usage_advice_pending)
        HealthAdvice.GOOD -> AdviceUi(p.on, R.string.usage_advice_good_tag, p.on, p.on.copy(alpha = if (p.dark) 0.16f else 0.12f), R.string.usage_advice_good)
        HealthAdvice.LONG -> AdviceUi(p.warn, R.string.usage_advice_mild_tag, p.warn, p.warn.copy(alpha = if (p.dark) 0.18f else 0.14f), R.string.usage_advice_long)
        HealthAdvice.LOUD -> AdviceUi(p.warn, R.string.usage_advice_warn_tag, p.warn, p.warn.copy(alpha = if (p.dark) 0.18f else 0.14f), R.string.usage_advice_loud)
        HealthAdvice.BOTH -> AdviceUi(p.warn, R.string.usage_advice_warn_tag, p.warn, p.warn.copy(alpha = if (p.dark) 0.18f else 0.14f), R.string.usage_advice_both)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = Ds.s5, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(dot, Ds.FullShape))
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.usage_advice_title), Modifier.weight(1f), style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
            StatusPill(stringResource(tagRes), fg, bg)
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(bodyRes), style = Ds.Foot.copy(fontSize = 12.5.sp, lineHeight = 19.sp), color = p.ink2)
    }
}

private data class AdviceUi(val dot: Color, val tagRes: Int, val fg: Color, val bg: Color, val bodyRes: Int)

@Composable
private fun EmptyNoteBlock(title: String, body: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 16.dp)
            .clip(Ds.SmallShape)
            .background(p.ghost)
            .padding(horizontal = 15.dp, vertical = 13.dp),
    ) {
        Text(title, style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
        Spacer(Modifier.height(3.dp))
        Text(body, style = Ds.Foot.copy(fontSize = 12.5.sp, lineHeight = 18.sp), color = p.ink2)
    }
}

@Composable
private fun BatteryHealthSection(fullCharge: FullChargeInfo?) {
    val p = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Ds.Margin + Ds.s3, end = Ds.Margin + Ds.s3, top = Ds.s6, bottom = Ds.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.usage_battery_caption), Modifier.weight(1f), style = Ds.Label, color = p.ink2)
        if (fullCharge?.hasLearned == true && fullCharge.rough) {
            StatusPill(stringResource(R.string.time_rough_badge), p.ink2, p.ghost)
        }
    }

    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        if (fullCharge == null || !fullCharge.hasLearned) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .clip(Ds.SmallShape)
                    .background(p.ghost)
                    .padding(horizontal = 15.dp, vertical = 13.dp),
            ) {
                Text(stringResource(R.string.usage_full_empty_title), style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
                Spacer(Modifier.height(3.dp))
                Text(stringResource(R.string.usage_full_empty_body), style = Ds.Foot.copy(fontSize = 12.5.sp, lineHeight = 18.sp), color = p.ink2)
            }
        } else {
            val rows = if (fullCharge.supportsAnc) {
                modeOrder.map { mode ->
                    FullModeRow(
                        title = stringResource(mode.labelRes),
                        left = fullCharge.leftByMode?.getOrNull(mode.ordinal)?.let { minutesText(it) },
                        right = fullCharge.rightByMode?.getOrNull(mode.ordinal)?.let { minutesText(it) },
                        mode = mode,
                        strong = mode == ListeningMode.ANC,
                    )
                }
            } else {
                listOf(
                    FullModeRow(
                        title = stringResource(R.string.time_full),
                        left = fullCharge.leftAncMin?.let { minutesText(it) },
                        right = fullCharge.rightAncMin?.let { minutesText(it) },
                        mode = null,
                        strong = true,
                    ),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.usage_full_modes_title), Modifier.weight(1f), style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = p.ink2)
                Text(stringResource(R.string.left), Modifier.width(68.dp), style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = p.ink2, textAlign = TextAlign.End)
                Text(stringResource(R.string.right), Modifier.width(68.dp), style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = p.ink2, textAlign = TextAlign.End)
            }
            Column(Modifier.padding(bottom = 6.dp)) {
                rows.forEachIndexed { idx, row ->
                    if (idx > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(p.line))
                    val textColor = if (row.strong) p.ink else p.ink2
                    val weight = if (row.strong) FontWeight.SemiBold else FontWeight.Normal
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 18.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (row.mode != null) {
                            ModeIcon(row.mode, textColor, Modifier.size(17.dp))
                            Spacer(Modifier.width(9.dp))
                        }
                        Text(row.title, Modifier.weight(1f), style = Ds.Detail.copy(fontWeight = weight), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(row.left ?: "—", Modifier.width(68.dp), style = Ds.Detail.copy(fontSize = 13.5.sp, fontWeight = weight, fontFeatureSettings = "tnum"), color = if (row.left == null) p.ink3 else textColor, textAlign = TextAlign.End, maxLines = 1)
                        Text(row.right ?: "—", Modifier.width(68.dp), style = Ds.Detail.copy(fontSize = 13.5.sp, fontWeight = weight, fontFeatureSettings = "tnum"), color = if (row.right == null) p.ink3 else textColor, textAlign = TextAlign.End, maxLines = 1)
                    }
                }
            }
        }
    }
}

private data class FullModeRow(
    val title: String,
    val left: String?,
    val right: String?,
    val mode: ListeningMode?,
    val strong: Boolean,
)

@Composable
private fun LocalStorageNotice(
    recordedDays: Int,
    enabled: Boolean,
    onClear: () -> Unit,
    onToggle: () -> Unit,
) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Ds.Margin)
            .padding(top = 18.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(p.ghost)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Lock, null, Modifier.size(14.dp), tint = p.ink)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.usage_storage_title), style = Ds.Foot.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = p.ink)
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.usage_storage_body), style = Ds.Foot.copy(lineHeight = 18.sp), color = p.ink2)
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
        Spacer(Modifier.height(9.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.usage_clear_action),
                Modifier.clickable(enabled = recordedDays > 0, onClick = onClear).padding(vertical = 2.dp),
                style = Ds.Foot.copy(fontWeight = FontWeight.Medium),
                color = if (recordedDays > 0) p.ink2 else p.ink3,
            )
            Text(
                stringResource(if (enabled) R.string.usage_disable_action else R.string.usage_enable_action),
                Modifier.clickable(onClick = onToggle).padding(vertical = 2.dp),
                style = Ds.Foot.copy(fontWeight = FontWeight.Medium),
                color = if (enabled) p.ink2 else p.ink,
            )
        }
    }
}

@Composable
private fun DurationKpiValue(seconds: Int) {
    val p = LocalPalette.current
    val unitStyle = SpanStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = p.ink2)
    val text = when {
        seconds <= 0 -> buildAnnotatedString {
            append("0")
            withStyle(unitStyle) { append(" ${stringResource(R.string.usage_unit_min)}") }
        }
        seconds < 60 -> buildAnnotatedString {
            append("<1")
            withStyle(unitStyle) { append(" ${stringResource(R.string.usage_unit_min)}") }
        }
        else -> {
            val mins = (seconds / 60.0).roundToInt()
            val h = mins / 60
            val m = mins % 60
            when {
                h >= 10 -> buildAnnotatedString {
                    append(String.format(Locale.US, "%.1f", mins / 60.0))
                    withStyle(unitStyle) { append(" ${stringResource(R.string.usage_unit_hr)}") }
                }
                h > 0 && m > 0 -> buildAnnotatedString {
                    append("$h")
                    withStyle(unitStyle) { append("h ") }
                    append("$m")
                    withStyle(unitStyle) { append("m") }
                }
                h > 0 -> buildAnnotatedString {
                    append("$h")
                    withStyle(unitStyle) { append(" ${stringResource(R.string.usage_unit_hr)}") }
                }
                else -> buildAnnotatedString {
                    append("$m")
                    withStyle(unitStyle) { append(" ${stringResource(R.string.usage_unit_min)}") }
                }
            }
        }
    }
    Text(text, style = Ds.Num.copy(fontSize = 22.sp, letterSpacing = (-0.5).sp), color = p.ink, maxLines = 1)
}

@Composable
private fun formatDurationCompact(mins: Int): String {
    if (mins <= 0) return stringResource(R.string.time_minutes, 0)
    val h = mins / 60
    val m = mins % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> stringResource(R.string.time_hours, h.toString())
        else -> stringResource(R.string.time_minutes, m)
    }
}

@Composable
private fun formatDurationPrecise(seconds: Int): String = when {
    seconds <= 0 -> stringResource(R.string.time_minutes, 0)
    seconds < 60 -> stringResource(R.string.usage_under_1_min)
    else -> formatDurationCompact((seconds / 60.0).roundToInt())
}

@Composable
private fun barSlotTitle(bar: UsageBar, period: UsagePeriod): String = when (period) {
    UsagePeriod.DAY -> {
        val h = bar.hour ?: 0
        stringResource(R.string.usage_hour_slot, h, (h + 1) % 24)
    }
    else -> {
        val d = bar.date
        if (d == null) "" else {
            val dayLabel = if (bar.isCurrent) stringResource(R.string.usage_today_short) else shortWeekday(d.dayOfWeek)
            "${d.monthValue}/${d.dayOfMonth} · $dayLabel"
        }
    }
}

@Composable
private fun shortWeekday(day: DayOfWeek): String {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    return day.getDisplayName(JavaTextStyle.SHORT, locale)
}

private fun signedPercent(v: Int) = if (v >= 0) "+$v%" else "$v%"
