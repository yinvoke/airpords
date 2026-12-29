package com.yin.podsdroid.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yin.podsdroid.KeepAlive
import com.yin.podsdroid.PostureStats
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.notify.Notifications
import com.yin.podsdroid.react.PostureDetector
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.supportsPosture
import com.yin.podsdroid.worn
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun PostureCard(
    stats: PostureStats,
    state: UiState,
    posture: StateFlow<PostureLive>,
    onMonitor: (Boolean) -> Unit,
) {
    val live by posture.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val p = LocalPalette.current
    val unavailable = when {
        state.limited -> R.string.posture_unsupported
        state.aap.connection !is AapConnection.Connected -> R.string.posture_connect
        !state.aap.supportsPosture -> R.string.posture_unsupported
        !worn(state.aap.ear) -> R.string.head_not_worn
        else -> null
    }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var notify by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        notify = Notifications.canRemindPosture(context)
        onPauseOrDispose {}
    }
    LaunchedEffect(unavailable) { if (unavailable != null) confirm = false }
    if (confirm && unavailable == null) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.posture_calibrate)) },
            text = { Text(stringResource(R.string.posture_calibration_note)) },
            confirmButton = {
                TextButton(onClick = { confirm = false; onMonitor(true) }) {
                    Text(stringResource(R.string.posture_start))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = Ds.Margin + Ds.s3).padding(top = Ds.s6, bottom = Ds.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.posture_caption), Modifier.weight(1f), style = Ds.Label, color = p.ink2)
        if (stats.trackedSec > 0) {
            Text(stringResource(R.string.posture_total, formatDurationPrecise(stats.trackedSec)), style = Ds.Foot, color = p.ink2)
        }
    }
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = Ds.s5)) {
            PostureMetric(true, stats.trackedSec > 0, stats.downSec, stats.longDown)
            Box(Modifier.width(1.dp).fillMaxHeight().background(p.line))
            PostureMetric(false, stats.trackedSec > 0, stats.tiltSec, stats.longTilt)
        }
        RowLine()
        val title = stringResource(R.string.posture_monitor)
        if (unavailable != null && !live.active) {
            BaseRow(title, note = stringResource(unavailable)) {}
        } else {
            val note = when (live.phase) {
                PosturePhase.OFF -> stringResource(R.string.posture_note, PostureDetector.MINUTES)
                PosturePhase.LEVEL -> stringResource(R.string.posture_level)
                PosturePhase.BOW -> stringResource(R.string.posture_bow)
                PosturePhase.TRACKING -> stringResource(R.string.posture_angles, live.downDegrees, live.tiltDegrees)
                PosturePhase.NO_DATA -> stringResource(R.string.posture_no_data)
                PosturePhase.RETRY -> stringResource(R.string.posture_retry)
            }
            ToggleRow(title, live.active, note) { if (it) confirm = true else onMonitor(false) }
            if (!notify) {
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
                rotate(if (down) 0f else 26f) {
                    drawFigure(p, center, size.width / 224f, if (down) 35f else 0f, if (down) 36f else 0f)
                }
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
