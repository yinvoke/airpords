package com.yin.podsdroid.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.react.POSTURE_WINDOW_SEC
import com.yin.podsdroid.react.HeadGesture
import com.yin.podsdroid.react.HeadLive
import com.yin.podsdroid.react.PostureDetector
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.supportsPosture
import com.yin.podsdroid.worn
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** 三个动作由传感器确认，用户只需在准备好时点一次开始。 */
@Composable
internal fun PostureGuide(
    state: UiState,
    posture: StateFlow<PostureLive>,
    onMonitor: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val live by posture.collectAsStateWithLifecycle()
    val view = LocalView.current
    val p = LocalPalette.current
    val ready = state.aap.connection is AapConnection.Connected && state.aap.supportsPosture && worn(state.aap.ear)
    val bow = live.phase == PosturePhase.BOW
    val left = live.phase == PosturePhase.LEFT
    val done = live.phase == PosturePhase.TRACKING
    val waiting = !live.active
    LifecycleResumeEffect(Unit) {
        // 用户切到后台时不能拿一个随意的姿势当平视基准。校准成功后才继续后台统计。
        onPauseOrDispose { if (posture.value.calibrating) onMonitor(false) }
    }
    LaunchedEffect(live.phase) {
        if (bow || left || done) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (done) {
            delay(2_000)
            onBack()
        }
    }
    SubPage(stringResource(R.string.posture_calibrate), onBack) {
        val scene = HeadScene(
            demo = if (bow) HeadGesture.NOD else null,
            found = done,
            holdBow = bow,
            leftTilt = live.tiltDegrees.takeIf { left },
            progress = live.progress.takeIf { live.calibrating },
        )
        val mirror = HeadLive(nod = if (bow) live.downDegrees.toFloat() else 0f, moving = bow && live.downDegrees >= 4)
        HeadArt(scene, { mirror }, Modifier.fillMaxWidth().padding(top = Ds.s3).height(HEAD_ART_HEIGHT.dp))
        val title = when {
            !ready -> R.string.head_not_worn
            done -> R.string.posture_done
            bow -> R.string.posture_bow
            left -> R.string.posture_left_title
            live.phase == PosturePhase.NO_DATA -> R.string.head_no_data
            live.phase == PosturePhase.RETRY -> R.string.posture_retry_title
            else -> R.string.posture_level
        }
        val note = when {
            !ready -> stringResource(R.string.posture_connect)
            done -> stringResource(R.string.posture_done_note)
            bow && live.tiltDegrees >= 12 && live.tiltDegrees >= live.downDegrees -> stringResource(R.string.posture_straight)
            (bow || left) && live.progress > 0 -> stringResource(R.string.posture_hold)
            bow -> stringResource(R.string.posture_bow_note)
            left -> stringResource(R.string.posture_left_note)
            live.phase == PosturePhase.LEVEL -> {
                val remaining = PostureDetector.LEVEL_SEC - live.progress * PostureDetector.LEVEL_SEC / 100
                stringResource(R.string.posture_countdown, remaining)
            }
            live.phase == PosturePhase.NO_DATA -> stringResource(R.string.head_no_data_note)
            live.phase == PosturePhase.RETRY -> stringResource(R.string.posture_retry)
            else -> stringResource(R.string.posture_prepare)
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Ds.s8).padding(top = Ds.s4).heightIn(min = 92.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AnimatedContent(title, transitionSpec = { fadeIn(tween(150, 90)) togetherWith fadeOut(tween(90)) },
                contentAlignment = Alignment.Center, label = "postureStep") {
                Text(stringResource(it), style = Ds.Num, color = p.ink, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(Ds.s1))
            Text(note, style = Ds.Body, color = p.ink2, textAlign = TextAlign.Center)
        }
        Row(
            Modifier.fillMaxWidth().height(Ds.Touch),
            horizontalArrangement = Arrangement.spacedBy(Ds.s2, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val completed = stringResource(R.string.feedback_done)
            LessonPill(stringResource(R.string.posture_level_step), ready && !bow && !left && !done, bow || left || done, completed)
            LessonPill(stringResource(R.string.posture_down), bow, left || done, completed)
            LessonPill(stringResource(R.string.posture_left), left, done, completed)
        }
        if (waiting && ready) {
            Spacer(Modifier.height(Ds.s8))
            PrimaryButton(
                stringResource(if (live.phase == PosturePhase.OFF) R.string.posture_start else R.string.retry),
                Modifier.padding(horizontal = Ds.Margin),
            ) { onMonitor(true) }
            Hint(stringResource(R.string.posture_calibration_note, POSTURE_WINDOW_SEC))
        }
    }
}
