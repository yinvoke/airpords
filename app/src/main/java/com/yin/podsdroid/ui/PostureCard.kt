package com.yin.podsdroid.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yin.podsdroid.KeepAlive
import com.yin.podsdroid.PeriodSummary
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.PostureSupport
import com.yin.podsdroid.notify.Notifications
import com.yin.podsdroid.react.POSTURE_WINDOW_SEC
import com.yin.podsdroid.react.PostureDetector
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.postureSupport
import com.yin.podsdroid.worn
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun PostureCard(
    summary: PeriodSummary,
    state: UiState,
    posture: StateFlow<PostureLive>,
    onMonitor: (Boolean) -> Unit,
) {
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
        Caption(stringResource(R.string.posture_caption), note = stringResource(notice))
        return
    }
    val stats = summary.posture
    val live by posture.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val p = LocalPalette.current
    val unavailable = when {
        !connected -> R.string.posture_connect
        !worn(state.aap.ear) -> R.string.head_not_worn
        else -> null
    }
    val showStats = live.phase == PosturePhase.TRACKING && unavailable == null
    var notify by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        notify = Notifications.canRemindPosture(context)
        onPauseOrDispose {}
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Ds.Margin + Ds.s3).padding(top = Ds.s6, bottom = Ds.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.posture_caption), Modifier.weight(1f), style = Ds.Label, color = p.ink2)
        if (showStats && stats.trackedSec > 0) {
            Text(stringResource(R.string.posture_total, formatDurationPrecise(stats.trackedSec)), style = Ds.Foot, color = p.ink2)
        }
    }
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        if (showStats) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = Ds.s5)) {
                PostureMetric(true, stats.trackedSec > 0, stats.downSec, stats.longDown)
                Box(Modifier.width(1.dp).fillMaxHeight().background(p.line))
                PostureMetric(false, stats.trackedSec > 0, stats.tiltSec, stats.longTilt)
            }
            RowLine()
            if (stats.trackedSec > 0) {
                PostureTrends(summary)
                RowLine()
            }
        }
        val title = stringResource(R.string.posture_monitor)
        if (unavailable != null && !live.active) {
            BaseRow(title, note = stringResource(unavailable)) {}
        } else {
            val note = when (live.phase) {
                PosturePhase.OFF -> stringResource(R.string.posture_note, POSTURE_WINDOW_SEC, PostureDetector.MINUTES)
                PosturePhase.CHECKING -> stringResource(R.string.posture_checking)
                PosturePhase.READY -> stringResource(R.string.posture_calibrate)
                PosturePhase.LEVEL -> stringResource(R.string.posture_calibrate)
                PosturePhase.BOW -> stringResource(R.string.posture_bow)
                PosturePhase.LEFT -> stringResource(R.string.posture_left_title)
                PosturePhase.TRACKING -> when {
                    live.sampling -> stringResource(R.string.posture_sampling, POSTURE_WINDOW_SEC)
                    live.hasReading -> stringResource(R.string.posture_angles, live.downDegrees, tiltLabel(live.tiltDegrees))
                    else -> stringResource(R.string.posture_waiting, POSTURE_WINDOW_SEC)
                }
                PosturePhase.NO_DATA -> stringResource(R.string.posture_no_data)
                PosturePhase.RETRY -> stringResource(R.string.posture_retry)
            }
            ToggleRow(title, live.active, note, onChange = onMonitor)
            if (showStats && !notify) {
                RowLine()
                LinkRow(stringResource(R.string.posture_muted), stringResource(R.string.go_settings)) {
                    KeepAlive.openNotificationSettings(context)
                }
            }
        }
    }
}

@Composable
private fun RowScope.PostureMetric(down: Boolean, measured: Boolean, seconds: Int, count: Int) {
    val p = LocalPalette.current
    Column(Modifier.weight(1f).padding(horizontal = Ds.s5)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(36.dp)) {
                drawFigure(p, center, size.width / 224f, if (down) 35f else 0f, if (down) 36f else 0f, if (down) 0f else 26f)
            }
            Spacer(Modifier.width(Ds.s2))
            Column {
                Text(stringResource(if (down) R.string.posture_down else R.string.posture_tilt), style = Ds.Label, color = p.ink)
                val degrees = if (down) PostureDetector.DOWN else PostureDetector.TILT
                Text(stringResource(R.string.posture_threshold, degrees), style = Ds.Foot, color = p.ink2)
            }
        }
        Spacer(Modifier.height(Ds.s3))
        if (measured) DurationKpiValue(seconds)
        else Text(stringResource(R.string.posture_empty), style = Ds.Num, color = p.ink3)
        Spacer(Modifier.height(Ds.s1))
        Text(
            stringResource(R.string.posture_count, PostureDetector.MINUTES, count),
            style = Ds.Foot.copy(fontWeight = FontWeight.Medium), color = if (count > 0) p.warn else p.ink2,
        )
    }
}
