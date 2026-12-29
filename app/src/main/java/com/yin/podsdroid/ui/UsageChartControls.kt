package com.yin.podsdroid.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import com.yin.podsdroid.MONTH_WINDOWS
import com.yin.podsdroid.PeriodSummary
import com.yin.podsdroid.R
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** 横拖只改变当前选中点，不抢竖向滚动。数据实时刷新时不要重启手势。 */
@Composable
internal fun Modifier.inspectChart(summary: PeriodSummary, label: String, selected: Int?, onSelect: (Int?) -> Unit): Modifier {
    val count = summary.bars.size
    val current by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    fun index(x: Float, width: Int) = (x * count / width.coerceAtLeast(1)).toInt().coerceIn(0, count - 1)
    val position = selected ?: summary.bars.indexOfLast { it.isCurrent }.takeIf { it >= 0 } ?: count - 1
    val date = barSlotTitle(summary.bars[position], summary.period)
    return semantics {
        contentDescription = label
        stateDescription = date
        progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), 0f..(count - 1).toFloat(), count - 2)
        setProgress { value ->
            select(value.roundToInt().coerceIn(0, count - 1))
            true
        }
    }.pointerInput(count, summary.endDate) {
        detectTapGestures {
            val next = index(it.x, size.width)
            select(next.takeUnless { it == current })
        }
    }.pointerInput(count, summary.endDate) {
        var last = -1
        detectHorizontalDragGestures(
            onDragStart = { last = -1 },
        ) { change, _ ->
            val next = index(change.position.x, size.width)
            if (next != last) {
                last = next
                select(next)
            }
        }
    }
}

@Composable
internal fun MonthRange(summary: PeriodSummary, monthsBack: Int, onChange: (Int) -> Unit) {
    val p = LocalPalette.current
    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(LocalConfiguration.current.locales[0])
    val older = monthsBack < MONTH_WINDOWS - 1
    val newer = monthsBack > 0
    Row(
        Modifier.fillMaxWidth().pointerInput(monthsBack) {
            var distance = 0f
            detectHorizontalDragGestures(
                onDragStart = { distance = 0f },
                onDragEnd = {
                    if (older && distance > 40.dp.toPx()) onChange(monthsBack + 1)
                    if (newer && distance < -40.dp.toPx()) onChange(monthsBack - 1)
                },
            ) { _, amount -> distance += amount }
        },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(enabled = older, onClick = { onChange(monthsBack + 1) }) {
            Icon(Icons.Rounded.ChevronLeft, stringResource(R.string.usage_older), tint = if (older) p.ink else p.ink3)
        }
        Text(
            stringResource(R.string.usage_range, format.format(summary.startDate), format.format(summary.endDate)),
            Modifier.weight(1f, fill = false), textAlign = TextAlign.Center, style = Ds.Label, color = p.ink,
        )
        IconButton(enabled = newer, onClick = { onChange(monthsBack - 1) }) {
            Icon(Icons.Rounded.ChevronRight, stringResource(R.string.usage_newer), tint = if (newer) p.ink else p.ink3)
        }
    }
}
