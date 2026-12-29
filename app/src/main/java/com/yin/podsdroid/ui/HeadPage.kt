package com.yin.podsdroid.ui

import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import com.yin.podsdroid.Settings
import com.yin.podsdroid.aap.MotionFeed
import com.yin.podsdroid.react.CallControl
import com.yin.podsdroid.react.HeadGesture
import com.yin.podsdroid.react.HeadLive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/** 要学的两个动作，按顺序来 */
private val lessons = listOf(HeadGesture.NOD, HeadGesture.SHAKE)
/** 认出来以后停多久再到下一步，够看清楚那句话 */
private const val FOUND_MS = 2_200L

/**
 * 「头部姿势」页。人像一直在上面，跟着用户的头动；下面第一次进来是教点头和摇头的步骤，学会以后换成选项。
 * 以后点「头部姿势学习」再换回步骤，这时按返回是先回到选项。
 */
@Composable
internal fun HeadPage(settings: Settings, head: StateFlow<HeadLive>, actions: PodsActions, onBack: () -> Unit) {
    val view = LocalView.current
    val live = head.collectAsStateWithLifecycle()
    // 角度一秒变几十次，只有这几样变了才重组
    val worn by remember { derivedStateOf { live.value.worn } }
    val feed by remember { derivedStateOf { live.value.feed } }
    val count by remember { derivedStateOf { live.value.count } }

    var teaching by rememberSaveable { mutableStateOf(!settings.headLearned) }
    /** 学到第几个；等于 [lessons] 的个数就是学完了 */
    var step by rememberSaveable { mutableIntStateOf(0) }
    var found by remember { mutableStateOf(false) }
    /** 做成了另一个动作 */
    var wrong by remember { mutableStateOf(false) }
    /** 已经看过的次数：上一次练习留下的、不在学的时候做的都不算 */
    var seen by remember { mutableIntStateOf(count) }

    LifecycleResumeEffect(Unit) {
        actions.practiceHead(true)
        onPauseOrDispose { actions.practiceHead(false) }
    }
    LaunchedEffect(count) {
        val more = count > seen
        seen = count
        val target = lessons.getOrNull(step)
        if (!more || !teaching || found || target == null) return@LaunchedEffect
        if (live.value.gesture != target) {
            wrong = true
            return@LaunchedEffect
        }
        wrong = false
        found = true
        // 学会的那一刻就记下来，画面等「学会了」看清楚了再换
        if (step == lessons.lastIndex) actions.headLearned()
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }
    // 单独一个协程数时间：这期间又认出别的动作时不会被打断
    LaunchedEffect(found, step, teaching) {
        if (!teaching) return@LaunchedEffect
        if (found) {
            delay(FOUND_MS)
            found = false
            step++
        } else if (step == lessons.size) {
            delay(FOUND_MS)
            teaching = false
        }
    }

    val again = teaching && settings.headLearned
    val stopTeaching = { teaching = false; found = false }
    BackHandler(again) { stopTeaching() }
    SubPage(stringResource(R.string.page_head), { if (again) stopTeaching() else onBack() }) {
        val target = lessons.getOrNull(step)
        val ready = worn && feed != MotionFeed.NONE
        HeadArt(
            HeadScene(demo = target.takeIf { teaching && ready }, found = found), { live.value },
            Modifier.fillMaxWidth().padding(top = Ds.s3).height(HEAD_ART_HEIGHT.dp),
        )
        AnimatedContent(teaching, transitionSpec = { fadeIn(tween(220, 120)) togetherWith fadeOut(tween(120)) }, label = "lesson") { lesson ->
            if (lesson) Steps(step, found, wrong, worn, ready)
            else Column(Modifier.padding(top = Ds.s6)) {
                Panel(Modifier.padding(horizontal = Ds.Margin)) {
                    CallSwitch(settings.headGestures, actions.headGestures)
                    RowLine()
                    LinkRow(stringResource(R.string.head_lesson)) { step = 0; found = false; wrong = false; teaching = true }
                }
            }
        }
    }
}

/** 学习的步骤：现在该做什么、两个动作各学到哪了 */
@Composable
private fun Steps(step: Int, found: Boolean, wrong: Boolean, worn: Boolean, ready: Boolean) {
    val p = LocalPalette.current
    val target = lessons.getOrNull(step)
    val words = when {
        target == null -> R.string.head_done to R.string.head_done_note
        found -> R.string.head_found to if (target == HeadGesture.NOD) R.string.head_found_nod else R.string.head_found_shake
        !worn -> R.string.head_not_worn to R.string.head_not_worn_note
        !ready -> R.string.head_no_data to R.string.head_no_data_note
        target == HeadGesture.NOD -> R.string.head_nod to if (wrong) R.string.head_not_nod else R.string.head_nod_note
        else -> R.string.head_shake to if (wrong) R.string.head_not_shake else R.string.head_shake_note
    }
    Column {
        AnimatedContent(words, transitionSpec = { fadeIn(tween(200, 90)) togetherWith fadeOut(tween(90)) }, label = "words") { (title, note) ->
            Column(
                // 说明有时一行有时两行：高度留够，下面的步骤不跟着跳
                Modifier.fillMaxWidth().padding(horizontal = Ds.s8).padding(top = Ds.s4).heightIn(min = 86.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(title), style = Ds.Num, color = p.ink, textAlign = TextAlign.Center)
                Spacer(Modifier.height(Ds.s1))
                Text(stringResource(note), style = Ds.Body, color = p.ink2, textAlign = TextAlign.Center)
            }
        }
        Row(
            Modifier.fillMaxWidth().height(Ds.Touch),
            horizontalArrangement = Arrangement.spacedBy(Ds.s2, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
        ) {
            lessons.forEachIndexed { i, lesson ->
                LessonPill(
                    stringResource(if (lesson == HeadGesture.NOD) R.string.head_step_nod else R.string.head_step_shake),
                    active = i == step && ready, done = i < step || i == step && found,
                )
            }
        }
    }
}

/** 学到哪一步了：正在学的是黑底，学会的打勾 */
@Composable
internal fun LessonPill(text: String, active: Boolean, done: Boolean, doneLabel: String = stringResource(R.string.head_learned)) {
    val p = LocalPalette.current
    val bg by animateColorAsState(if (active) p.ink else p.track, label = "bg")
    val tint by animateColorAsState(if (active) p.onInk else p.ink2, label = "tint")
    Row(Modifier.height(32.dp).background(bg, Ds.FullShape).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (done) {
            Icon(Icons.Rounded.Check, doneLabel, Modifier.size(16.dp), tint = if (active) Color.White.takeIf { !p.dark } ?: p.onInk else p.on)
            Spacer(Modifier.width(Ds.s1))
        }
        Text(text, style = Ds.Label, color = tint)
    }
}

@Composable
private fun CallSwitch(enabled: Boolean, onEnable: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    // 权限可能刚在系统设置里改过，回来时重新读
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val allowed = remember(tick) { CallControl.hasPermission(ctx) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick++
        if (CallControl.hasPermission(ctx)) onEnable(true) else Toast.makeText(ctx, R.string.head_permission, Toast.LENGTH_LONG).show()
    }
    ToggleRow(stringResource(R.string.head_calls), enabled && allowed, stringResource(R.string.head_calls_note)) { want ->
        if (!want || CallControl.hasPermission(ctx)) onEnable(want) else ask.launch(CallControl.PERMISSIONS)
    }
}
