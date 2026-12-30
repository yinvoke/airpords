package com.yin.podsdroid.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import com.yin.podsdroid.react.HeadGesture
import com.yin.podsdroid.react.HeadLive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * 「头部姿势」页要画的状态。
 * @param demo 循环演示哪个动作；null 是不演示
 * @param found 刚认出来，打勾
 */
internal data class HeadScene(
    val demo: HeadGesture?,
    val found: Boolean,
    /** 校准只示范一次低头停住，和来电时连续点头的节奏不同。 */
    val holdBow: Boolean = false,
    /** 左歪校准时测到的侧倾幅度。镜像示范，头朝屏幕左侧歪。 */
    val leftTilt: Int? = null,
    val progress: Int? = null,
)

/** 设计稿的高度 */
internal const val HEAD_ART_HEIGHT = 268f

/**
 * 戴着耳机的人像。平时演示要学的动作，用户自己一动就改成跟着用户的头动，像照镜子一样：
 * 看到它跟着动，就知道耳机确实感觉到了。
 * @param live 每次画的时候才读，它一秒变几十次，不能引起重组
 */
@Composable
internal fun HeadArt(scene: HeadScene, live: () -> HeadLive, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val current by rememberUpdatedState(scene)
    val currentLive by rememberUpdatedState(live)
    val motion = remember { HeadMotion() }
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(motion) {
        // 系统里关了动画：不演示，只留箭头，跟着用户动的部分照旧
        val still = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        var last = 0L
        while (true) withInfiniteAnimationFrameNanos { now ->
            val dt = if (last == 0L) 0f else min((now - last) / 1e9f, 0.033f)
            last = now
            motion.step(dt, current, currentLive(), still)
            frame.longValue = now
        }
    }
    Canvas(modifier) {
        frame.longValue
        drawHead(motion, current, p, min(size.height / HEAD_ART_HEIGHT, size.width / 310f))
    }
}

/** 演示：连着来回两次，停一会儿再来 */
private const val DEMO_BEAT = 0.72f
private const val DEMO_ROUND = 3.1f
private const val NOD_DEGREES = 20f
private const val SHAKE_DEGREES = 27f

private class HeadMotion {
    /** 低头为正，单位度。和耳机报的方向一致，在 AirPods 5 上对照过 */
    var pitch = 0f
        private set
    /** 转向画面右边为正 */
    var yaw = 0f
        private set
    var roll = 0f
        private set
    /** 箭头的深浅，0 到 1；[forward] 是下、右，[backward] 是上、左 */
    var forward = 0f
        private set
    var backward = 0f
        private set
    var arrows = 0f
        private set
    var axis = HeadGesture.NOD
        private set
    /** 绿勾，0 到 1 */
    var check = 0f
        private set
    private var clock = 0f
    private var followedAt = -10f
    private var now = 0f

    fun step(dt: Float, scene: HeadScene, live: HeadLive, still: Boolean) {
        now += dt
        val left = scene.leftTilt
        if (live.moving || (left ?: 0) >= 4) followedAt = now
        // 用户停下来以后过一会儿再接着演示
        val follow = scene.found || (scene.demo == null && left == null) || now - followedAt < 1f
        if (follow) clock = -0.3f else clock += dt
        if (clock >= DEMO_ROUND) clock -= DEMO_ROUND
        if (scene.demo != null && scene.demo != axis && arrows < 0.05f) axis = scene.demo

        var toPitch = 0f
        var toYaw = 0f
        var toRoll = 0f
        if (follow) {
            if (left != null) toRoll = -left.coerceAtMost(32).toFloat()
            // 实际点头的幅度不大，放大一点才看得清
            toPitch = (live.nod * 1.4f).coerceIn(-22f, 28f)
            toYaw = (live.turn * 1.4f).coerceIn(-36f, 36f)
            // 又低头又转头时两样都收一点，五官不会转出脸去
            val far = hypot(toPitch / 28, toYaw / 36)
            if (far > 1) {
                toPitch /= far
                toYaw /= far
            }
        } else if (scene.holdBow || left != null) {
            // 低头或歪头、停一秒、慢慢回正。
            val phase = ((clock - 0.3f) / 0.75f).coerceIn(0f, 1f) - ((clock - 2.1f) / 0.75f).coerceIn(0f, 1f)
            val amplitude = if (still) 25f else 14f * (1 - cos(PI.toFloat() * phase))
            if (left != null) toRoll = -amplitude else toPitch = amplitude
        } else if (!still && clock in 0f..DEMO_BEAT * 2) {
            val turn = 2 * PI.toFloat() * clock / DEMO_BEAT
            if (scene.demo == HeadGesture.NOD) toPitch = NOD_DEGREES * (1 - cos(turn)) / 2 else toYaw = SHAKE_DEGREES * sin(turn)
        }
        val before = if (axis == HeadGesture.NOD) pitch else yaw
        val ease = 1 - exp(-dt * if (follow) 16f else 26f)
        pitch += (toPitch - pitch) * ease
        yaw += (toYaw - yaw) * ease
        roll += (toRoll - roll) * ease

        val speed = if (dt == 0f || follow) 0f else ((if (axis == HeadGesture.NOD) pitch else yaw) - before) / dt / 90f
        val soft = 1 - exp(-dt * 14f)
        forward += (speed.coerceIn(0f, 1f) - forward) * soft
        backward += ((-speed).coerceIn(0f, 1f) - backward) * soft
        val shown = if (scene.demo != null && !scene.found && scene.demo == axis) 1f else 0f
        arrows += (shown - arrows) * (1 - exp(-dt * 12f))
        check += ((if (scene.found) 1f else 0f) - check) * (1 - exp(-dt * if (scene.found) 13f else 9f))
    }
}

private fun DrawScope.drawHead(m: HeadMotion, scene: HeadScene, p: Palette, u: Float) {
    val cx = size.width / 2
    val stage = Offset(cx, 134 * u)
    drawFigure(p, stage, u, m.pitch, m.yaw, m.roll)
    scene.progress?.let { progress ->
        val radius = 120 * u
        drawCircle(p.track, radius, stage, style = Stroke(4 * u))
        if (progress > 0) drawArc(
            p.on, -90f, progress * 3.6f, false, stage - Offset(radius, radius), Size(2 * radius, 2 * radius),
            style = Stroke(4 * u, cap = StrokeCap.Round),
        )
    }

    // 方向箭头：正在往哪边动，哪边就深
    if (m.arrows > 0.01f) {
        val vertical = m.axis == HeadGesture.NOD
        val gap = 1 + 4 * (m.forward + m.backward)
        fun arrow(sign: Float, strength: Float) {
            val c = if (vertical) Offset(cx + 134 * u, stage.y + sign * (17 + gap) * u) else Offset(cx + sign * (130 + gap) * u, stage.y - 14 * u)
            val s = 9 * u
            val path = Path().apply {
                if (vertical) { moveTo(c.x - s, c.y); lineTo(c.x, c.y + sign * s); lineTo(c.x + s, c.y) }
                else { moveTo(c.x, c.y - s); lineTo(c.x + sign * s, c.y); lineTo(c.x, c.y + s) }
            }
            drawPath(path, p.ink3, alpha = m.arrows, style = Stroke(4.5f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, p.ink, alpha = m.arrows * strength, style = Stroke(4.5f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        arrow(1f, m.forward)
        if (!scene.holdBow && scene.leftTilt == null) arrow(-1f, m.backward)
    }

    if (m.check > 0.01f) {
        val c = Offset(cx + 80 * u, 212 * u)
        // 冲过一点再回来
        val scale = m.check * (1 + 0.35f * sin(m.check * PI.toFloat()))
        withTransform({ scale(scale, scale, c) }) {
            drawCircle(p.bgMid, 27 * u, c)
            drawCircle(p.on, 22 * u, c)
            drawPath(
                Path().apply {
                    moveTo(c.x - 9 * u, c.y + 0.5f * u)
                    lineTo(c.x - 2.5f * u, c.y + 7 * u)
                    lineTo(c.x + 9.5f * u, c.y - 6.5f * u)
                },
                Color.White, style = Stroke(4.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
