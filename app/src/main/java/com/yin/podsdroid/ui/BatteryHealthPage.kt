package com.yin.podsdroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yin.podsdroid.FullChargeInfo
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.UsageSnapshot
import com.yin.podsdroid.aap.ListeningMode
import kotlinx.coroutines.flow.StateFlow

/** 「电池健康」页：展示左右耳各模式的满电预计续航，并提供主页「电量预估」开关 */
@Composable
fun ColumnScope.BatteryHealthContent(
    state: UiState,
    usageFlow: StateFlow<UsageSnapshot>,
    onBatteryTime: (Boolean) -> Unit,
) {
    val snapshot by usageFlow.collectAsStateWithLifecycle()
    val fullCharge = snapshot.fullCharge
    val p = LocalPalette.current

    Spacer(Modifier.height(Ds.s3))
    if (fullCharge == null || !fullCharge.hasLearned) {
        val unavailable = state.oldSystem || !state.settings.batteryTime
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .clip(Ds.SmallShape)
                    .background(p.ghost)
                    .padding(horizontal = 15.dp, vertical = 13.dp),
            ) {
                Text(stringResource(if (unavailable) R.string.time_full else R.string.usage_full_empty_title), style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
                Spacer(Modifier.height(3.dp))
                Text(stringResource(when {
                    state.oldSystem -> R.string.usage_full_unsupported
                    !state.settings.batteryTime -> R.string.usage_full_disabled
                    else -> R.string.usage_full_empty_body
                }), style = Ds.Foot.copy(fontSize = 12.5.sp, lineHeight = 18.sp), color = p.ink2)
            }
        }
    } else {
        if (fullCharge.rough) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = Ds.Margin + Ds.s3, end = Ds.Margin + Ds.s3, top = Ds.s2, bottom = Ds.s2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.usage_full_modes_title), Modifier.weight(1f), style = Ds.Label, color = p.ink2)
                Box(
                    Modifier
                        .clip(Ds.FullShape)
                        .background(p.ghost)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        stringResource(R.string.time_rough_badge),
                        style = Ds.Foot.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp),
                        color = p.ink2,
                    )
                }
            }
        }
        FullChargeTablePanel(fullCharge)
    }

    if (!state.oldSystem) {
        Spacer(Modifier.height(Ds.s3))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            ToggleRow(
                stringResource(R.string.battery_estimate),
                state.settings.batteryTime,
                note = stringResource(R.string.battery_estimate_note),
                onChange = onBatteryTime,
            )
        }
    }
    if (fullCharge?.hasLearned == true) {
        Hint(stringResource(R.string.battery_health_hint))
    }
}

@Composable
private fun FullChargeTablePanel(fullCharge: FullChargeInfo) {
    val p = LocalPalette.current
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

    val leftLabel = stringResource(R.string.left)
    val rightLabel = stringResource(R.string.right)
    val headerTitle = stringResource(R.string.usage_full_modes_title)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val valueStyleStrong = Ds.Detail.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val titleStyleStrong = Ds.Detail.copy(fontWeight = FontWeight.SemiBold)
    val headerStyle = Ds.Foot.copy(fontWeight = FontWeight.Medium)
    fun widest(texts: List<String>, style: TextStyle) =
        with(density) { texts.maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }.toDp() }

    val leftCol = maxOf(68.dp, widest(rows.mapNotNull { it.left } + leftLabel, valueStyleStrong) + 10.dp)
    val rightCol = maxOf(68.dp, widest(rows.mapNotNull { it.right } + rightLabel, valueStyleStrong) + 10.dp)
    val room = LocalConfiguration.current.screenWidthDp.dp - Ds.Margin * 2 - 36.dp - leftCol - rightCol
    val titleWidth = widest(rows.map { it.title }, titleStyleStrong)
    val showIcons = titleWidth + 26.dp <= room
    val stacked = titleWidth > room
    val headerFontSize = if (stacked || widest(listOf(headerTitle), headerStyle) <= room) headerStyle.fontSize else 11.sp

    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                headerTitle,
                Modifier.weight(1f),
                style = headerStyle.copy(fontSize = headerFontSize),
                color = p.ink2,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (!stacked) {
                Text(leftLabel, Modifier.width(leftCol), style = headerStyle, color = p.ink2, textAlign = TextAlign.End, maxLines = 1, softWrap = false)
                Text(rightLabel, Modifier.width(rightCol), style = headerStyle, color = p.ink2, textAlign = TextAlign.End, maxLines = 1, softWrap = false)
            }
        }
        Column(Modifier.padding(bottom = 6.dp)) {
            rows.forEachIndexed { idx, row ->
                if (idx > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(p.line))
                val textColor = if (row.strong) p.ink else p.ink2
                val weight = if (row.strong) FontWeight.SemiBold else FontWeight.Normal
                val valStyle = Ds.Detail.copy(fontSize = 13.5.sp, fontWeight = weight, fontFeatureSettings = "tnum")
                if (stacked) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                        Text(row.title, style = Ds.Detail.copy(fontWeight = weight), color = p.ink)
                        listOf(leftLabel to row.left, rightLabel to row.right).forEach { (ear, value) ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(ear, Modifier.weight(1f), style = Ds.Foot, color = p.ink2)
                                Text(value ?: "—", style = valStyle, color = if (value == null) p.ink3 else textColor, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    return@forEachIndexed
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 18.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showIcons && row.mode != null) {
                        ModeIcon(row.mode, textColor, Modifier.size(17.dp))
                        Spacer(Modifier.width(9.dp))
                    }
                    Text(row.title, Modifier.weight(1f), style = Ds.Detail.copy(fontWeight = weight), color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        row.left ?: "—",
                        Modifier.width(leftCol),
                        style = valStyle,
                        color = if (row.left == null) p.ink3 else textColor,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        row.right ?: "—",
                        Modifier.width(rightCol),
                        style = valStyle,
                        color = if (row.right == null) p.ink3 else textColor,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        softWrap = false,
                    )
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
