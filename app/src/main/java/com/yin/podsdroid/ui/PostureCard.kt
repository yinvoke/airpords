package com.yin.podsdroid.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yin.podsdroid.KeepAlive
import com.yin.podsdroid.PeriodSummary
import com.yin.podsdroid.PostureSupport
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.notify.Notifications
import com.yin.podsdroid.postureSupport
import com.yin.podsdroid.react.PostureDetector
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.worn
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun PostureCard(
    summary: PeriodSummary,
    state: UiState,
    posture: StateFlow<PostureLive>,
    onMonitor: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    val connected = state.aap.connection is AapConnection.Connected
    val notice = when {
        state.limited -> R.string.posture_limited
        !connected -> null
        else -> when (state.aap.postureSupport) {
            PostureSupport.PENDING -> R.string.posture_unconfirmed
            PostureSupport.UNSUPPORTED -> R.string.posture_unsupported
            PostureSupport.SUPPORTED -> null
        }
    }
    if (notice != null) {
        Caption(stringResource(R.string.posture_caption))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Ds.s5, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Ds.s3),
            ) {
                PostureEmblem(down = false, dimmed = true)
                Text(
                    stringResource(notice),
                    Modifier.weight(1f),
                    style = Ds.Foot.copy(fontSize = 13.sp, lineHeight = 19.sp),
                    color = p.ink2,
                )
            }
        }
        return
    }

    val stats = summary.posture
    val live by posture.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val unavailable = when {
        !connected -> R.string.posture_connect
        !worn(state.aap.ear) -> R.string.posture_not_worn_note
        else -> null
    }
    val showStats = live.phase == PosturePhase.TRACKING && unavailable == null
    var notify by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        notify = Notifications.canRemindPosture(context)
        onPauseOrDispose {}
    }

    // 分区标题行：开启监测时右侧显示柔和运行指示与累计时长
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Ds.Margin + Ds.s3)
            .padding(top = Ds.s6, bottom = Ds.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.posture_caption), Modifier.weight(1f), style = Ds.Label, color = p.ink2)
        if (showStats) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(6.dp).background(p.on, Ds.FullShape))
                Text(
                    if (stats.trackedSec > 0) stringResource(R.string.posture_total, formatDurationPrecise(stats.trackedSec))
                    else stringResource(R.string.posture_status_active),
                    style = Ds.Foot.copy(fontFeatureSettings = "tnum"),
                    color = p.ink2,
                )
            }
        }
    }

    val title = stringResource(R.string.posture_monitor)
    if (!showStats) {
        // 关闭 / 未连接 / 未佩戴：精致双段卡片（功能概览头 + 清晰开关行）
        val statusTag = when {
            !connected -> stringResource(R.string.posture_status_disconnected)
            !worn(state.aap.ear) -> stringResource(R.string.posture_status_not_worn)
            live.phase == PosturePhase.CHECKING -> stringResource(R.string.checking)
            live.preparing -> null
            else -> stringResource(R.string.usage_off)
        }
        val introBody = when {
            !connected -> stringResource(R.string.posture_connect)
            !worn(state.aap.ear) -> stringResource(R.string.posture_wear_body)
            else -> stringResource(R.string.posture_off_body)
        }
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Ds.s5, vertical = 16.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                PostureEmblem(down = true, dimmed = unavailable != null)
                Column(Modifier.weight(1f)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.posture_off_title),
                            Modifier.weight(1f),
                            style = Ds.Detail.copy(fontWeight = FontWeight.SemiBold),
                            color = p.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (statusTag != null) PosturePill(statusTag, p.ink2, p.ghost)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        introBody,
                        style = Ds.Foot.copy(fontSize = 12.5.sp, lineHeight = 18.5.sp),
                        color = p.ink2,
                    )
                }
            }
            RowLine()
            if (unavailable != null && !live.active) {
                BaseRow(title, note = stringResource(unavailable)) {
                    DisabledSwitchIndicator()
                }
            } else {
                val note = postureStatusNote(live)
                ToggleRow(title, live.active, note, onChange = onMonitor)
            }
        }
        return
    }

    // 已开启监测：1. 顶部实时状态与开关卡  2. 1×2 独立指标双卡  3. 独立趋势卡片
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        ToggleRow(title, live.active, postureStatusNote(live), onChange = onMonitor)
        if (!notify) {
            RowLine()
            LinkRow(stringResource(R.string.posture_muted), stringResource(R.string.go_settings)) {
                KeepAlive.openNotificationSettings(context)
            }
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Ds.Margin)
            .padding(top = Ds.s3)
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Ds.s3),
    ) {
        PostureKpiCard(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            down = true,
            measured = stats.trackedSec > 0,
            seconds = stats.downSec,
            count = stats.longDown,
        )
        PostureKpiCard(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            down = false,
            measured = stats.trackedSec > 0,
            seconds = stats.tiltSec,
            count = stats.longTilt,
        )
    }

    if (stats.trackedSec > 0) {
        Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s3)) {
            PostureTrends(summary)
        }
    }
}

@Composable
private fun postureStatusNote(live: PostureLive): String = when (live.phase) {
    PosturePhase.OFF -> stringResource(R.string.posture_note)
    PosturePhase.CHECKING -> stringResource(R.string.posture_checking)
    PosturePhase.READY -> stringResource(R.string.posture_calibrate)
    PosturePhase.LEVEL -> stringResource(R.string.posture_calibrate)
    PosturePhase.BOW -> stringResource(R.string.posture_bow)
    PosturePhase.LEFT -> stringResource(R.string.posture_left_title)
    PosturePhase.TRACKING -> when {
        live.sampling -> stringResource(R.string.posture_sampling)
        live.hasReading -> stringResource(R.string.posture_angles, live.downDegrees, tiltLabel(live.tiltDegrees))
        else -> stringResource(R.string.posture_waiting)
    }
    PosturePhase.NO_DATA -> stringResource(R.string.posture_no_data)
    PosturePhase.RETRY -> stringResource(R.string.posture_retry)
}

@Composable
private fun PostureEmblem(down: Boolean, dimmed: Boolean = false) {
    val p = LocalPalette.current
    Box(
        Modifier
            .size(42.dp)
            .clip(Ds.FullShape)
            .background(p.ghost)
            .alpha(if (dimmed) 0.52f else 1f),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(32.dp)) {
            drawFigure(p, center, size.width / 224f, if (down) 24f else 0f, if (down) 26f else 0f, 0f)
        }
    }
}

@Composable
private fun PosturePill(text: String, fg: Color, bg: Color) {
    Box(
        Modifier
            .clip(Ds.FullShape)
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text,
            style = Ds.Foot.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun DisabledSwitchIndicator() {
    val p = LocalPalette.current
    Box(
        Modifier
            .width(50.dp)
            .height(30.dp)
            .clip(Ds.FullShape)
            .background(p.track.copy(alpha = 0.55f))
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .size(24.dp)
                .clip(Ds.FullShape)
                .background(p.surface.copy(alpha = 0.75f)),
        )
    }
}

@Composable
private fun PostureKpiCard(
    modifier: Modifier = Modifier,
    down: Boolean,
    measured: Boolean,
    seconds: Int,
    count: Int,
) {
    val p = LocalPalette.current
    Column(
        modifier
            .heightIn(min = 114.dp)
            .shadow(
                if (p.dark) 0.dp else 20.dp, Ds.InnerShape, clip = false,
                ambientColor = Color(0x66000000), spotColor = Color(0x66000000),
            )
            .clip(Ds.InnerShape)
            .background(p.surface)
            .padding(horizontal = Ds.s4, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(Ds.FullShape).background(p.ghost),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(28.dp)) {
                    drawFigure(p, center, size.width / 224f, if (down) 35f else 0f, if (down) 36f else 0f, if (down) 0f else 26f)
                }
            }
            Spacer(Modifier.width(9.dp))
            Column {
                Text(stringResource(if (down) R.string.posture_down else R.string.posture_tilt), style = Ds.Label, color = p.ink)
                val degrees = if (down) PostureDetector.DOWN else PostureDetector.TILT
                Text(stringResource(R.string.posture_threshold, degrees), style = Ds.Foot.copy(fontSize = 11.sp, fontFeatureSettings = "tnum"), color = p.ink2)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (measured) DurationKpiValue(seconds)
        else Text(stringResource(R.string.posture_empty), style = Ds.Num.copy(fontSize = 25.sp), color = p.ink3)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.posture_count, PostureDetector.MINUTES, count),
            style = Ds.Foot.copy(fontWeight = if (count > 0) FontWeight.Medium else FontWeight.Normal, fontFeatureSettings = "tnum"),
            color = if (count > 0) p.warn else p.ink2,
        )
    }
}
