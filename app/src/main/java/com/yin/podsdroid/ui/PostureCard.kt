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
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.worn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun PostureCard(
    summary: PeriodSummary,
    state: UiState,
    posture: StateFlow<PostureLive>,
    onMonitor: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    val connected = state.aap.connection is AapConnection.Connected
    // 前台只关心开关与校准步骤。后台每分钟的采样开始、结束无需刷新开关。
    val phase by remember(posture) { posture.map { it.phase }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = posture.value.phase)
    val live = PostureLive(phase)
    val enabled = state.settings.postureEnabled || phase == PosturePhase.TRACKING
    val notice = when {
        state.limited -> R.string.posture_limited
        !connected -> null
        else -> when (state.aap.postureSupport) {
            PostureSupport.PENDING -> if (state.settings.postureEnabled) null else R.string.posture_unconfirmed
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
    val context = LocalContext.current
    val unavailable = when {
        !connected -> R.string.posture_connect
        !worn(state.aap.ear) -> R.string.posture_not_worn_note
        else -> null
    }
    val canBrowse = state.settings.postureCalibrated || stats.trackedSec > 0
    var notify by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        notify = Notifications.canRemindPosture(context)
        onPauseOrDispose {}
    }

    Caption(stringResource(R.string.posture_caption))
    val title = stringResource(R.string.posture_monitor)
    if (!enabled) {
        val statusTag = when {
            !connected -> stringResource(R.string.posture_status_disconnected)
            !worn(state.aap.ear) -> stringResource(R.string.posture_status_not_worn)
            live.phase == PosturePhase.CHECKING -> stringResource(R.string.checking)
            live.preparing -> null
            else -> stringResource(R.string.usage_off)
        }
        val introBody = when {
            canBrowse -> stringResource(R.string.posture_off_body)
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
            if (unavailable != null && !canBrowse && !live.active) {
                BaseRow(title, note = stringResource(unavailable)) {
                    DisabledSwitchIndicator()
                }
            } else {
                val note = if (phase == PosturePhase.OFF && !canBrowse) stringResource(R.string.posture_note) else postureStatusNote(phase)
                ToggleRow(title, live.active, note, onChange = onMonitor)
            }
        }
        return
    }

    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        ToggleRow(title, true, postureStatusNote(phase), onChange = onMonitor)
        if (!live.active && unavailable == null && state.aap.postureSupport == PostureSupport.SUPPORTED) {
            RowLine()
            LinkRow(stringResource(R.string.posture_calibrate)) { onMonitor(true) }
        }
        if (!notify) {
            RowLine()
            LinkRow(stringResource(R.string.posture_muted), stringResource(R.string.go_settings)) {
                KeepAlive.openNotificationSettings(context)
            }
        }
    }

    if (stats.trackedSec > 0) {
        Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s3)) {
            PostureTrends(summary)
        }
    }
}

@Composable
private fun postureStatusNote(phase: PosturePhase): String? = when (phase) {
    PosturePhase.CHECKING -> stringResource(R.string.posture_checking)
    PosturePhase.NO_DATA -> stringResource(R.string.posture_no_data)
    PosturePhase.RETRY -> stringResource(R.string.posture_retry)
    else -> null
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
