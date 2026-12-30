package com.yin.podsdroid.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.yin.podsdroid.HealthAdvice
import com.yin.podsdroid.PeriodSummary
import com.yin.podsdroid.R
import com.yin.podsdroid.UsageBar
import com.yin.podsdroid.UsagePeriod
import com.yin.podsdroid.UsageSnapshot
import com.yin.podsdroid.UsageTracker
import com.yin.podsdroid.summarizeUsage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle as JavaTextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

private enum class UsageChartTab { DURATION, VOLUME }

/** 「使用分析」页：聆听概览、趋势图表、独立使用小结、头部姿态与本地存储说明 */
@Composable
fun ColumnScope.UsageContent(
    usageFlow: StateFlow<UsageSnapshot>,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onClearUsage: () -> Unit,
    posture: @Composable (PeriodSummary) -> Unit = {},
) {
    val snapshot by usageFlow.collectAsStateWithLifecycle()
    var period by rememberSaveable { mutableStateOf(UsagePeriod.WEEK) }
    var monthsBack by rememberSaveable { mutableStateOf(0) }
    var chartTab by rememberSaveable { mutableStateOf(UsageChartTab.DURATION) }
    var selectedBar by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDisable by remember { mutableStateOf(false) }

    var currentHour by remember { mutableStateOf(LocalTime.now().hour) }
    LaunchedEffect(snapshot.today) {
        selectedBar = null
        while (true) {
            val now = LocalTime.now()
            currentHour = now.hour
            delay((60 - now.second) * 1000L)
        }
    }
    val summary = remember(snapshot, period, currentHour, monthsBack) { summarizeUsage(snapshot, period, currentHour, monthsBack) }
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
        UsageDisabledView { onToggleEnabled(true) }
        return
    }
    PeriodSwitcher(period) {
        period = it
        monthsBack = 0
        selectedBar = null
    }
    if (period == UsagePeriod.MONTH) {
        MonthRange(summary, monthsBack) {
            monthsBack = it
            selectedBar = null
        }
    }

    // 1. 聆听概览：1×2 核心指标（可点选联动下方图表）+ 纯净趋势图卡
    Caption(stringResource(R.string.usage_health_caption))
    UsageKpiRow(
        summary = summary,
        activeTab = chartTab,
        onSelectTab = {
            if (chartTab != it) {
                chartTab = it
                selectedBar = null
            }
        },
    )
    UsageTrendCard(
        summary = summary,
        tab = chartTab,
        selectedBar = safeSelected,
        onTab = {
            chartTab = it
            selectedBar = null
        },
        onSelectBar = { selectedBar = it },
    )

    // 2. 独立「使用小结」卡片：与图表分离，基于佩戴时长与个人音量基线变化
    UsageSummaryCard(summary)

    // 3. 头部姿态
    posture(summary)

    // 4. 本地存储说明与关闭入口
    LocalStorageNotice(
        recordedDays = snapshot.recordedDays,
        onClear = { confirmClear = true },
    )

    UsageToggleButton(
        enabled = enabled,
        onClick = { if (enabled) confirmDisable = true else onToggleEnabled(true) },
    )
}

@Composable
private fun UsageDisabledView(onEnable: () -> Unit) {
    val p = LocalPalette.current
    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Ds.s6, vertical = Ds.s8),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(56.dp).clip(Ds.FullShape).background(p.ghost),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.BarChart, null, Modifier.size(26.dp), tint = p.ink2)
            }
            Spacer(Modifier.height(Ds.s4))
            Text(
                stringResource(R.string.usage_paused_title),
                style = Ds.Title.copy(fontSize = 18.sp),
                color = p.ink,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(Ds.s2))
            Text(
                stringResource(R.string.usage_paused_body),
                style = Ds.Detail.copy(lineHeight = 21.sp),
                color = p.ink2,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(Ds.s5))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Ds.SmallShape)
                    .background(p.ghost)
                    .padding(horizontal = Ds.s4, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    R.string.usage_disabled_point_1,
                    R.string.usage_disabled_point_2,
                    R.string.usage_disabled_point_3,
                ).forEach { res ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 6.dp).size(5.dp).background(p.ink2, Ds.FullShape))
                        Spacer(Modifier.width(9.dp))
                        Text(stringResource(res), style = Ds.Foot.copy(fontSize = 12.5.sp, lineHeight = 18.sp), color = p.ink2)
                    }
                }
            }
            Spacer(Modifier.height(Ds.s6))
            PrimaryButton(stringResource(R.string.usage_enable_action), onClick = onEnable)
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
private fun UsageKpiRow(
    summary: PeriodSummary,
    activeTab: UsageChartTab,
    onSelectTab: (UsageChartTab) -> Unit,
) {
    val p = LocalPalette.current
    val view = LocalView.current
    val delta = summary.deltaPercent
    val vsLabel = when (summary.period) {
        UsagePeriod.DAY -> stringResource(R.string.usage_vs_yesterday)
        UsagePeriod.WEEK -> stringResource(R.string.usage_vs_prev_week)
        UsagePeriod.MONTH -> stringResource(R.string.usage_vs_prev_month)
    }

    val useSub = if (summary.period == UsagePeriod.DAY) {
        if (summary.sessions > 0 || summary.totalWearSec > 0) {
            val base = if (summary.sessions > 0) stringResource(R.string.usage_sessions_count, summary.sessions) else formatDurationPrecise(summary.totalWearSec)
            if (delta != null) "$base\n$vsLabel ${signedPercent(delta)}" else base
        } else {
            stringResource(R.string.usage_empty_short)
        }
    } else {
        if (summary.totalWearSec > 0) {
            val base = stringResource(R.string.usage_daily_avg_inline, formatDurationPrecise(summary.dailyAvgSec))
            if (delta != null) "$base\n$vsLabel ${signedPercent(delta)}" else base
        } else {
            stringResource(R.string.usage_empty_short)
        }
    }

    val volSub = if (summary.avgVolume != null && summary.peakVolume != null) {
        val peak = stringResource(R.string.usage_peak_inline, summary.peakVolume)
        val volDelta = summary.volumeDeltaFromPrevious
        val secondLine = when {
            volDelta != null -> stringResource(R.string.usage_volume_period_delta, vsLabel, signedPercent(volDelta))
            summary.baselineVolume != null -> stringResource(R.string.usage_vol_baseline_inline, summary.baselineVolume)
            else -> null
        }
        if (secondLine != null) "$peak\n$secondLine" else peak
    } else {
        stringResource(R.string.usage_vol_empty_short)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Ds.Margin)
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Ds.s3),
    ) {
        // 左：使用时长（轻点切换至时长趋势）
        KpiTile(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            active = activeTab == UsageChartTab.DURATION,
            onClick = {
                if (activeTab != UsageChartTab.DURATION) {
                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onSelectTab(UsageChartTab.DURATION)
                }
            },
        ) {
            Text(stringResource(R.string.usage_card_time), Modifier.heightIn(min = 18.dp), style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = p.ink2)
            Spacer(Modifier.height(10.dp))
            DurationKpiValue(summary.totalWearSec)
            Spacer(Modifier.height(8.dp))
            Text(useSub, style = Ds.Foot.copy(fontFeatureSettings = "tnum", lineHeight = 17.sp), color = p.ink2)
        }
        // 右：平均音量（轻点切换至音量趋势，仅展示相对变化，不作医学定性）
        KpiTile(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            active = activeTab == UsageChartTab.VOLUME,
            onClick = {
                if (activeTab != UsageChartTab.VOLUME) {
                    view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onSelectTab(UsageChartTab.VOLUME)
                }
            },
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.usage_card_volume), Modifier.weight(1f), style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                summary.volumeVsBaseline?.let { diff -> VolumeTrendBadge(diff) }
            }
            Spacer(Modifier.height(10.dp))
            if (summary.avgVolume != null) {
                Text(
                    buildAnnotatedString {
                        append("${summary.avgVolume}")
                        withStyle(SpanStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = p.ink2)) { append("%") }
                    },
                    style = Ds.Num.copy(fontSize = 25.sp, letterSpacing = (-0.6).sp),
                    color = p.ink,
                    maxLines = 1,
                )
            } else {
                Text("—", style = Ds.Num.copy(fontSize = 25.sp), color = p.ink3)
            }
            Spacer(Modifier.height(8.dp))
            Text(volSub, style = Ds.Foot.copy(fontFeatureSettings = "tnum", lineHeight = 17.sp), color = p.ink2)
        }
    }
}

@Composable
private fun KpiTile(
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    val borderColor by animateColorAsState(
        if (active) p.ink.copy(alpha = if (p.dark) 0.28f else 0.16f) else Color.Transparent,
        label = "kpiBorder",
    )
    Column(
        modifier
            .heightIn(min = 114.dp)
            .shadow(
                if (p.dark) 0.dp else 20.dp, Ds.InnerShape, clip = false,
                ambientColor = Color(0x66000000), spotColor = Color(0x66000000),
            )
            .clip(Ds.InnerShape)
            .background(p.surface)
            .border(1.dp, borderColor, Ds.InnerShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Ds.s4, vertical = 18.dp),
        content = content,
    )
}

/** 仅相对个人历史基线展示中性趋势，不用红绿灯医学判定 */
@Composable
private fun VolumeTrendBadge(diff: Int) {
    val p = LocalPalette.current
    val label = if (abs(diff) < 3) {
        stringResource(R.string.usage_vol_trend_steady)
    } else {
        stringResource(R.string.usage_vol_trend_delta, signedPercent(diff))
    }
    StatusPill(label, p.ink2, p.ghost)
}

@Composable
private fun StatusPill(text: String, fg: Color, bg: Color) {
    Box(
        Modifier
            .clip(Ds.FullShape)
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text,
            style = Ds.Foot.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp, fontFeatureSettings = "tnum"),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun UsageTrendCard(
    summary: PeriodSummary,
    tab: UsageChartTab,
    selectedBar: Int?,
    onTab: (UsageChartTab) -> Unit,
    onSelectBar: (Int?) -> Unit,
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
                val base = stringResource(R.string.usage_vol_avg_short, v)
                val baseline = summary.baselineVolume
                if (baseline != null) {
                    val diff = v - baseline
                    val cmp = if (abs(diff) < 3) stringResource(R.string.usage_vol_trend_steady)
                    else stringResource(R.string.usage_vol_trend_delta, signedPercent(diff))
                    "$base · $cmp"
                } else {
                    base
                }
            } ?: stringResource(R.string.usage_vol_empty_short)
            summary.avgVolume != null -> stringResource(if (summary.period == UsagePeriod.MONTH) R.string.usage_tap_curve_hint else R.string.usage_tap_bar_hint)
            else -> ""
        }
    }

    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s3)) {
        // 顶部标题 + 选中时可一键回总览 + 右上角「时长 / 音量」切换
        Row(
            Modifier.fillMaxWidth().padding(start = Ds.s5, end = 18.dp, top = 16.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(Ds.s2),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .then(
                        if (activeBar != null) Modifier.clickable {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            onSelectBar(null)
                        } else Modifier,
                    ),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        title,
                        Modifier.weight(1f, fill = false),
                        style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold),
                        color = p.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (activeBar != null) {
                        StatusPill(stringResource(R.string.usage_back_overview), p.ink2, p.ghost)
                    }
                }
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

        // 统一时间轴交互趋势图（时长/音量均只呈现趋势，不画强医学警戒线）
        UsageBarChart(
            summary = summary,
            tab = tab,
            selectedBar = selectedBar,
            onSelect = { idx ->
                if (idx != selectedBar) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onSelectBar(idx)
            },
        )

        if (summary.period == UsagePeriod.MONTH) {
            val previous = if (tab == UsageChartTab.DURATION) {
                val seconds = if (activeBar == null) summary.previousWearSec else activeBar.previousWearSec
                seconds?.let { formatDurationPrecise(it) }
            } else {
                val volume = if (activeBar == null) summary.previousVolume else activeBar.previousVolume
                volume?.let { stringResource(R.string.posture_percent, it) }
            }
            val comparable = if (tab == UsageChartTab.DURATION) summary.previousWearSec != null else summary.previousVolume != null
            if (comparable) {
                Row(Modifier.padding(horizontal = Ds.s5).padding(bottom = Ds.s4), verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.width(24.dp).height(2.dp)) {
                        drawLine(
                            p.ink2, Offset.Zero, Offset(size.width, 0f), 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                        )
                    }
                    Spacer(Modifier.width(Ds.s2))
                    val label = if (activeBar == null) R.string.usage_previous_total else R.string.usage_previous_day
                    Text(stringResource(label, previous ?: stringResource(R.string.posture_empty)), style = Ds.Foot.copy(fontFeatureSettings = "tnum"), color = p.ink2)
                }
            }
        }

        // 空状态说明
        if (tab == UsageChartTab.DURATION && summary.totalWearSec == 0) {
            EmptyNoteBlock(stringResource(R.string.usage_empty_title), stringResource(R.string.usage_empty_body))
        } else if (tab == UsageChartTab.VOLUME && summary.avgVolume == null) {
            EmptyNoteBlock(stringResource(R.string.usage_vol_empty_title), stringResource(R.string.usage_vol_empty_body))
        }
    }
}

@Composable
private fun UsageBarChart(
    summary: PeriodSummary,
    tab: UsageChartTab,
    selectedBar: Int?,
    onSelect: (Int?) -> Unit,
) {
    val p = LocalPalette.current
    val bars = summary.bars
    val maxDurationMin = remember(bars, summary.period) {
        val raw = bars.maxOfOrNull {
            val previous = if (summary.period == UsagePeriod.MONTH) it.previousWearSec ?: 0 else 0
            maxOf(previous, it.wearSec) / 60f
        } ?: 0f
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
        stringResource(R.string.time_hours, hrs.roundToInt().toString())
    }
    val volRef = summary.baselineVolume ?: summary.avgVolume
    val refLabel = when {
        tab == UsageChartTab.VOLUME && summary.baselineVolume != null -> stringResource(R.string.usage_vol_baseline_line, summary.baselineVolume)
        tab == UsageChartTab.VOLUME && summary.avgVolume != null -> stringResource(R.string.usage_vol_avg_line, summary.avgVolume)
        tab == UsageChartTab.DURATION && avgMin > 0f -> stringResource(R.string.usage_avg_line, formatDurationPrecise(summary.dailyAvgSec))
        else -> null
    }
    val refRatio = when {
        tab == UsageChartTab.VOLUME && volRef != null -> (volRef / 100f).coerceIn(0f, 1f)
        tab == UsageChartTab.DURATION && avgMin > 0f -> (avgMin / maxDurationMin).coerceIn(0f, 1f)
        else -> null
    }
    val dense = summary.period != UsagePeriod.WEEK

    Column(Modifier.fillMaxWidth().padding(start = Ds.s5, end = Ds.s5, top = 4.dp, bottom = 14.dp)) {
        Box(Modifier.fillMaxWidth().height(126.dp)) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(126.dp)
                    .inspectChart(
                        summary,
                        stringResource(if (tab == UsageChartTab.DURATION) R.string.usage_card_time else R.string.usage_card_volume),
                        selectedBar,
                        onSelect,
                    ),
            ) {
                val topPad = 18.dp.toPx()
                val bottomY = size.height - 1.dp.toPx()
                val plotH = (bottomY - topPad).coerceAtLeast(1f)
                val gridLine = p.line

                // 顶线、中线、底线
                drawLine(gridLine, Offset(0f, topPad), Offset(size.width, topPad), 1.dp.toPx())
                drawLine(gridLine, Offset(0f, topPad + plotH * 0.5f), Offset(size.width, topPad + plotH * 0.5f), 1.dp.toPx())
                drawLine(gridLine, Offset(0f, bottomY), Offset(size.width, bottomY), 1.dp.toPx())

                // 中性参考虚线（平时音量均值 / 日均时长）
                if (refRatio != null) {
                    val y = bottomY - plotH * refRatio
                    drawLine(
                        color = p.ink3,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                    )
                }

                // 30 天用平滑曲线折线图；日/周用柱状图
                if (summary.period == UsagePeriod.MONTH) {
                    val count = bars.size.coerceAtLeast(2)
                    val padX = size.width / (2f * count)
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
                    val lineColor = p.ink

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
                                    0f to lineColor.copy(alpha = if (p.dark) 0.22f else 0.12f),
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
                    }

                    // 上个 30 天周期使用同一纵轴。缺记录的天留空，不连到零。
                    var last: Offset? = null
                    val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
                    bars.forEachIndexed { index, bar ->
                        val ratio = if (tab == UsageChartTab.DURATION) bar.previousWearSec?.let { it / 60f / maxDurationMin }
                        else bar.previousVolume?.let { it / 100f }
                        val point = ratio?.let { Offset(padX + index * stepX, bottomY - plotH * it) }
                        if (point != null) {
                            last?.let { drawLine(p.ink2, it, point, 1.5.dp.toPx(), pathEffect = dash) }
                            drawCircle(p.ink2, if (selectedBar == index) 3.dp.toPx() else 1.dp.toPx(), point)
                        }
                        last = point
                    }

                    // 选中某一天时画纵向参考线与高亮点
                    selectedBar?.let { selIdx ->
                        val x = padX + selIdx * stepX
                        drawLine(p.ink3, Offset(x, topPad), Offset(x, bottomY), 1.dp.toPx())
                        points.getOrNull(selIdx)?.let { pt ->
                            drawCircle(p.surface, 5.5.dp.toPx(), pt)
                            drawCircle(p.ink, 3.8.dp.toPx(), pt)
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
                            val alpha = when {
                                isSel -> 1f
                                dim -> 0.22f
                                bar.isCurrent -> 1f
                                else -> 0.78f
                            }
                            drawRoundRect(
                                color = p.ink.copy(alpha = alpha),
                                topLeft = Offset(x, bottomY - h),
                                size = Size(barW, h),
                                cornerRadius = radius,
                            )
                        }
                    }
                }
            }

            // 顶部左侧参考虚线图例（永远不遮挡柱子与曲线）
            if (refLabel != null && refRatio != null) {
                Row(
                    Modifier.align(Alignment.TopStart).padding(top = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Canvas(Modifier.width(14.dp).height(2.dp)) {
                        drawLine(
                            p.ink3,
                            Offset(0f, size.height / 2f),
                            Offset(size.width, size.height / 2f),
                            1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())),
                        )
                    }
                    Text(
                        refLabel,
                        style = Ds.Foot.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                        color = p.ink2,
                        maxLines = 1,
                    )
                }
            }
            // 顶部右侧刻度文字
            Text(
                maxScaleLabel,
                Modifier.align(Alignment.TopEnd).padding(top = 1.dp),
                style = Ds.Foot.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                color = p.ink3,
            )
        }

        Spacer(Modifier.height(6.dp))
        ChartXAxis(summary, selectedBar)
    }
}

@Composable
internal fun ChartXAxis(summary: PeriodSummary, selectedBar: Int?) {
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
                    val label = if (bar.isCurrent) todayText else bar.date?.let { "${it.monthValue}/${it.dayOfMonth}" }.orEmpty()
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

/** 独立「使用小结」卡片（方案 A）：去掉免责套话，基于周期真实数据给出一两句自然洞察 */
@Composable
private fun UsageSummaryCard(summary: PeriodSummary) {
    val p = LocalPalette.current
    val rise = (summary.volumeVsBaseline ?: 0).coerceAtLeast(1)
    val periodName = when (summary.period) {
        UsagePeriod.DAY -> stringResource(R.string.usage_summary_day_name)
        UsagePeriod.WEEK -> stringResource(R.string.usage_summary_week_name)
        UsagePeriod.MONTH -> stringResource(R.string.usage_summary_month_name)
    }
    val prevName = when (summary.period) {
        UsagePeriod.DAY -> stringResource(R.string.usage_prev_day_name)
        UsagePeriod.WEEK -> stringResource(R.string.usage_prev_week_name)
        UsagePeriod.MONTH -> stringResource(R.string.usage_prev_month_name)
    }
    val peakWindow = summary.peakHourStart?.let { start ->
        stringResource(R.string.usage_peak_window, start, (start + 2) % 24)
    }
    val wearText = formatDurationPrecise(if (summary.period == UsagePeriod.DAY) summary.totalWearSec else summary.dailyAvgSec)
    val delta = summary.deltaPercent
    val avgVol = summary.avgVolume

    val (dot, tagRes, fg, bg, body) = when (summary.advice) {
        HealthAdvice.PENDING -> SummaryUi(
            dot = p.ink3,
            tagRes = R.string.usage_advice_pending_tag,
            fg = p.ink2,
            bg = p.ghost,
            body = stringResource(R.string.usage_advice_pending),
        )
        HealthAdvice.STEADY -> if (summary.baselineVolume == null) {
            val totalText = formatDurationPrecise(summary.totalWearSec)
            val text = if (avgVol != null) {
                stringResource(R.string.usage_advice_early_vol, periodName, totalText, avgVol, UsageTracker.BASELINE_MIN_DAYS)
            } else {
                stringResource(R.string.usage_advice_early_time, periodName, totalText, UsageTracker.BASELINE_MIN_DAYS)
            }
            SummaryUi(p.ink2, R.string.usage_advice_building_tag, p.ink, p.ghost, text)
        } else {
            val text = when {
                summary.period == UsagePeriod.DAY && peakWindow != null && avgVol != null ->
                    stringResource(R.string.usage_advice_steady_day_peak, wearText, peakWindow, avgVol)
                summary.period == UsagePeriod.DAY && avgVol != null ->
                    stringResource(R.string.usage_advice_steady_day, wearText, avgVol)
                summary.period != UsagePeriod.DAY && delta != null && avgVol != null ->
                    stringResource(R.string.usage_advice_steady_delta, periodName, wearText, prevName, signedPercent(delta), avgVol)
                summary.period != UsagePeriod.DAY && peakWindow != null && avgVol != null ->
                    stringResource(R.string.usage_advice_steady_peak, periodName, wearText, peakWindow, avgVol)
                summary.period != UsagePeriod.DAY && avgVol != null ->
                    stringResource(R.string.usage_advice_steady_period, periodName, wearText, avgVol)
                summary.period == UsagePeriod.DAY ->
                    stringResource(R.string.usage_advice_steady_day_only, wearText)
                else ->
                    stringResource(R.string.usage_advice_steady_period_only, periodName, wearText)
            }
            SummaryUi(p.ink2, R.string.usage_advice_steady_tag, p.ink, p.ghost, text)
        }
        HealthAdvice.LONG -> {
            val text = when {
                summary.period == UsagePeriod.DAY && avgVol != null ->
                    stringResource(R.string.usage_advice_long_day_vol, wearText, avgVol)
                summary.period != UsagePeriod.DAY && delta != null ->
                    stringResource(R.string.usage_advice_long_delta, periodName, wearText, prevName, signedPercent(delta))
                else ->
                    stringResource(R.string.usage_advice_long, periodName, wearText)
            }
            SummaryUi(p.warn, R.string.usage_advice_mild_tag, p.warn, p.warn.copy(alpha = if (p.dark) 0.16f else 0.12f), text)
        }
        HealthAdvice.HIGHER_VOLUME -> SummaryUi(
            dot = p.warn,
            tagRes = R.string.usage_advice_higher_vol_tag,
            fg = p.warn,
            bg = p.warn.copy(alpha = if (p.dark) 0.16f else 0.12f),
            body = stringResource(R.string.usage_advice_higher_vol, periodName, avgVol ?: 0, rise),
        )
        HealthAdvice.BOTH -> SummaryUi(
            dot = p.warn,
            tagRes = R.string.usage_advice_warn_tag,
            fg = p.warn,
            bg = p.warn.copy(alpha = if (p.dark) 0.16f else 0.12f),
            body = stringResource(R.string.usage_advice_both, periodName, wearText, rise),
        )
    }
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s3)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Ds.s5, vertical = 15.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).background(dot, Ds.FullShape))
                Spacer(Modifier.width(7.dp))
                Text(stringResource(R.string.usage_advice_title), Modifier.weight(1f), style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
                StatusPill(stringResource(tagRes), fg, bg)
            }
            Spacer(Modifier.height(7.dp))
            Text(
                highlightSummaryMetrics(body, p.ink),
                style = Ds.Foot.copy(fontSize = 12.8.sp, lineHeight = 19.5.sp, fontFeatureSettings = "tnum"),
                color = p.ink2,
            )
        }
    }
}

private val SUMMARY_METRIC_REGEX = Regex(
    """\d{2}:00–\d{2}:00|[+-]?\d+%|(?:<\s*)?\d+\s*小时(?:\s*\d+\s*分)?|(?:<\s*)?\d+\s*分钟|\d+h(?:\s*\d+m)?|\d+\s*(?:hr|min)\b|\d+\s*(?:天|days?|left|right)\b""",
)

/** 自动轻高亮小结中的关键时长、时段、天数与百分比数值，使扫描层次更清晰 */
internal fun highlightSummaryMetrics(text: String, accent: Color) = buildAnnotatedString {
    var cursor = 0
    for (match in SUMMARY_METRIC_REGEX.findAll(text)) {
        if (match.range.first > cursor) append(text.substring(cursor, match.range.first))
        withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) {
            append(match.value)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

private data class SummaryUi(val dot: Color, val tagRes: Int, val fg: Color, val bg: Color, val body: String)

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
private fun LocalStorageNotice(
    recordedDays: Int,
    onClear: () -> Unit,
) {
    val p = LocalPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Ds.Margin)
            .padding(top = Ds.s6)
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
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.usage_clear_action),
                Modifier.clickable(enabled = recordedDays > 0, onClick = onClear).padding(vertical = 5.dp),
                style = Ds.Foot.copy(fontWeight = FontWeight.Medium),
                color = if (recordedDays > 0) p.ink2 else p.ink3,
            )
        }
    }
}

@Composable
private fun UsageToggleButton(enabled: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Spacer(Modifier.height(Ds.s5))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf {
            BaseRow(
                stringResource(if (enabled) R.string.usage_disable_action else R.string.usage_enable_action),
                onClick = onClick,
                titleColor = if (enabled) p.danger else p.ink,
            ) {}
        })
    }
}

@Composable
internal fun DurationKpiValue(seconds: Int) {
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
                    withStyle(unitStyle) { append(stringResource(R.string.usage_short_hour) + " ") }
                    append("$m")
                    withStyle(unitStyle) { append(stringResource(R.string.usage_short_minute)) }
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
    Text(text, style = Ds.Num.copy(fontSize = 25.sp, letterSpacing = (-0.6).sp), color = p.ink, maxLines = 1)
}

@Composable
private fun formatDurationCompact(mins: Int): String {
    if (mins <= 0) return stringResource(R.string.time_minutes, 0)
    val h = mins / 60
    val m = mins % 60
    return when {
        h > 0 && m > 0 -> stringResource(R.string.usage_duration_hm, h, m)
        h > 0 -> stringResource(R.string.time_hours, h.toString())
        else -> stringResource(R.string.time_minutes, m)
    }
}

@Composable
internal fun formatDurationPrecise(seconds: Int): String = when {
    seconds <= 0 -> stringResource(R.string.time_minutes, 0)
    seconds < 60 -> stringResource(R.string.usage_under_1_min)
    else -> formatDurationCompact((seconds / 60.0).roundToInt())
}

@Composable
internal fun barSlotTitle(bar: UsageBar, period: UsagePeriod): String = when (period) {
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

private fun signedPercent(v: Int) = when {
    v > 0 -> "+$v%"
    else -> "$v%"
}
