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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import com.yin.podsdroid.FIND_RAMP_MS
import com.yin.podsdroid.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class FindTarget { BUDS, CASE }
internal enum class FindPhase { IDLE, SEARCH, RING }

/**
 * 动画要表现的状态。
 * @param closeness 充电盒的远近，0（远）到 1（就在手边）
 * @param beat 充电盒响到第几声
 * @param beside 充电盒就在手边
 * @param lost 刚才还在响，现在收不到信号了
 */
internal data class FindScene(
    val target: FindTarget,
    val phase: FindPhase,
    val closeness: Float,
    val beat: Int,
    val beside: Boolean,
    val lost: Boolean,
    val budsLinked: Boolean,
    val hasCase: Boolean,
    val pro: Boolean,
)

/** 画面各部分的位置，单位像素 */
internal class FindLayout(
    /** 标题栏下沿：画面从这里开始 */
    val top: Float,
    /** 点阵的下沿 */
    val bottom: Float,
    /** 平时、寻找和响铃时，图案中心的高度 */
    val idleY: Float,
    val busyY: Float,
    /** 设计稿上 1 个单位等于多少像素 */
    val unit: Float,
)

/**
 * 「查找」页的动画。平时耳机和充电盒并排；点了哪个，哪个滑到中间：
 * 耳机按提示音的节奏左右轮流蹦，充电盒离得越近越大，每响一声盒盖弹一下、周围的点荡开一圈。
 * 收到充电盒的信号之前只画一个空心的轮廓，收到了才变实心；中途断了画成虚线。
 * @param layout 每次画的时候才读，位置变了不用重组
 */
@Composable
internal fun FindArt(scene: FindScene, layout: () -> FindLayout, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val current by rememberUpdatedState(scene)
    val motion = remember { FindMotion() }
    val frame = remember { mutableLongStateOf(0L) }
    val shape = remember(scene.pro) { CaseShape(scene.pro) }
    // 左边放右耳的形状：两只的耳机头都朝外
    val left = painterResource(if (scene.pro) R.drawable.ic_pod_pro_short_right else R.drawable.ic_pod_right)
    val right = painterResource(if (scene.pro) R.drawable.ic_pod_pro_short_left else R.drawable.ic_pod_left)
    LaunchedEffect(motion) {
        // 系统里关了动画：不蹦也不荡，只留大小变化
        val still = coroutineContext[MotionDurationScale]?.scaleFactor == 0f
        var last = 0L
        while (true) withInfiniteAnimationFrameNanos { now ->
            // 卡了一下也不跳帧
            val dt = if (last == 0L) 0f else min((now - last) / 1e9f, 0.033f)
            last = now
            motion.step(dt, current, still)
            frame.longValue = now
        }
    }
    Canvas(modifier) {
        frame.longValue
        val at = layout()
        clipRect(top = at.top) { drawFind(motion, current, at, p, shape, left, right) }
    }
}

// ───────────────────────── 动作 ─────────────────────────

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun clamp(x: Float) = x.coerceIn(0f, 1f)
/** x 从 a 走到 b 的进度，0 到 1 */
private fun progress(x: Float, a: Float, b: Float) = clamp((x - a) / (b - a))
/** 冲过头一点再回来 */
private fun overshoot(x: Float): Float {
    val t = clamp(x) - 1
    return 1 + 2.9f * t * t * t + 1.9f * t * t
}

private const val PI_F = PI.toFloat()

private class Damped(private val stiffness: Float, private val ratio: Float) {
    var x = 0f
        private set
    private var v = 0f

    fun to(target: Float, dt: Float) {
        v += ((target - x) * stiffness - v * 2 * sqrt(stiffness) * ratio) * dt
        x += v * dt
    }

    fun snap(target: Float) {
        x = target
        v = 0f
    }
}

/** 一只耳机的姿势：离地多高、压扁多少、朝外歪多少 */
private class Pose(var y: Float = 0f, var sy: Float = 1f, var sx: Float = 1f, var lean: Float = 0f)

/** 提示音一秒一个循环，里面有两声，见 [com.yin.podsdroid.FindSound] */
private const val BUDS_LOOP = 1f
private const val SECOND_BEEP = 0.3f

private class FindMotion {
    var time = 0f
        private set
    var target = FindTarget.CASE
        private set
    var phase = FindPhase.IDLE
        private set
    /** 0 = 平时并排，1 = 选中的在中间 */
    private val focus = Damped(70f, 0.9f)
    private val level = Damped(9f, 1f)
    /** 充电盒的大小，0 到 1 */
    private val size = Damped(48f, 0.72f)
    /** 1 = 收到信号，画成实心；0 = 没收到，只有轮廓 */
    private val fill = Damped(60f, 1f).apply { snap(1f) }
    /** 1 = 信号断了：周围的波纹收起来，轮廓变成虚线 */
    private val quiet = Damped(20f, 1f)
    val focused get() = clamp(focus.x)
    val loud get() = clamp(level.x)
    val solid get() = clamp(fill.x)
    val hushed get() = clamp(quiet.x)
    val grown get() = size.x.coerceIn(-0.1f, 1.05f)

    val leftPose = Pose()
    val rightPose = Pose()
    /** 耳机蹦多高、弧线的浓淡、响了多久。停下后保留最后的值，让弧线原地淡出 */
    var bounce = 0f
        private set
    var arcs = 0f
        private set
    var ringing = 0f
        private set

    private var phaseAt = 0f
    private var beat = 0
    private var beatAt = NEVER
    private var beside = false
    private var besideAt = NEVER
    /** 充电盒这一声响了多久、贴近的那一圈荡了多久；没有时是很大的数 */
    val sinceBeat get() = time - beatAt
    val sinceBeside get() = time - besideAt
    val sincePhase get() = time - phaseAt

    fun step(dt: Float, s: FindScene, still: Boolean) {
        if (!still) time += dt
        if (s.phase != phase || (s.phase != FindPhase.IDLE && s.target != target)) {
            // 回到平时的画面时，刚才那个要从中间滑回去，所以 target 不变
            if (s.phase != FindPhase.IDLE) target = s.target
            if (phase == FindPhase.IDLE) level.snap(0f)
            phase = s.phase
            phaseAt = time
            beatAt = NEVER
            besideAt = NEVER
            beside = false
        }
        val ring = phase == FindPhase.RING
        val buds = target == FindTarget.BUDS
        if (ring && !buds) {
            if (s.beat != beat && !still) beatAt = time
            if (s.beside && !beside && !still) besideAt = time
            beside = s.beside
        }
        beat = s.beat

        val wantFocus = if (phase == FindPhase.IDLE) 0f else 1f
        val wantLevel = when {
            !ring -> 0f
            buds -> 0.3f + 0.65f * clamp(sincePhase * 1000 / FIND_RAMP_MS)
            else -> s.closeness
        }
        if (still) {
            focus.snap(wantFocus)
            level.snap(wantLevel)
        } else {
            focus.to(wantFocus, dt)
            level.to(wantLevel, dt)
        }
        val wantSize = when {
            buds -> 0f
            ring -> loud
            // 还不知道远近：不大不小，微微起伏
            phase == FindPhase.SEARCH -> (if (s.lost) 0.2f else 0.3f) + 0.03f * sin(time * 2.4f)
            else -> 0f
        }
        if (still) size.snap(wantSize) else size.to(wantSize, dt)
        val wantFill = if (phase == FindPhase.SEARCH && !buds) 0f else 1f
        if (still) fill.snap(wantFill) else fill.to(wantFill, dt)
        val wantQuiet = if (s.lost) 1f else 0f
        if (still) quiet.snap(wantQuiet) else quiet.to(wantQuiet, dt)

        if (ring && buds) {
            ringing = sincePhase
            bounce = lerp(0.35f, 1f, loud)
            arcs = 1f
            val b = ringing % BUDS_LOOP
            if (still) return
            hop(b, leftPose)
            // 右边那只跟第二声；第一声时它还没开始
            if (ringing < SECOND_BEEP) rest(rightPose, 1f, 0.8f) else hop((b - SECOND_BEEP + BUDS_LOOP) % BUDS_LOOP, rightPose)
        } else {
            val k = if (still) 1f else 1 - exp(-dt * 13)
            arcs = lerp(arcs, 0f, k)
            rest(leftPose, k, 0f)
            rest(rightPose, k, 0.8f)
        }
    }

    /** 落回地面，站着时微微起伏 */
    private fun rest(o: Pose, k: Float, offset: Float) {
        o.y = lerp(o.y, 0f, k)
        o.sy = lerp(o.sy, 1 + 0.012f * sin(time * 2 - offset), k)
        o.sx = lerp(o.sx, 1f, k)
        o.lean = lerp(o.lean, 0f, k)
    }

    /** 蹲、跳、落地回弹。[t] 是这一声响了多久 */
    private fun hop(t: Float, o: Pose) {
        val h = bounce
        o.y = 0f
        o.lean = 0f
        o.sy = when {
            t < CROUCH -> 1 - 0.17f * h * sin(t / CROUCH * PI_F / 2)
            t < CROUCH + AIR -> {
                val u = (t - CROUCH) / AIR
                o.y = -4 * h * u * (1 - u)
                o.lean = sin(u * PI_F)
                1 + 0.11f * h * cos(u * PI_F).pow(2) - 0.03f * h
            }
            else -> {
                val u = t - CROUCH - AIR
                1 - 0.19f * h * exp(-u * 9) * cos(u * 24)
            }
        }
        o.sx = 1 + (1 - o.sy) * 0.8f
    }

    private companion object {
        const val NEVER = -99f
        const val CROUCH = 0.12f
        const val AIR = 0.42f
    }
}

// ───────────────────────── 充电盒的形状 ─────────────────────────

/** 宽为 1、中心在原点的充电盒，盒盖和盒身分开，好让盒盖单独弹开 */
private class CaseShape(pro: Boolean) {
    val halfHeight = if (pro) 0.372f else 0.455f
    val corner = if (pro) 0.30f else 0.33f
    /** 盒盖和盒身之间那道缝的位置 */
    val seam = if (pro) -0.115f else -0.125f
    private val light = if (pro) 0.035f else 0.045f

    val lid = half(-halfHeight, seam - GAP, seam - GAP)
    val body = half(seam + GAP, halfHeight, seam + GAP).apply {
        // 指示灯是盒身上的一个洞
        fillType = PathFillType.EvenOdd
        addOval(Rect(Offset(0f, light), LIGHT))
    }

    /** 整个盒子的外形，画虚线用：盒盖和盒身分开画的话，缝那里会有两排虚线 */
    val whole = Path().apply {
        val side = (0..STEPS).map { -halfHeight * cos(it * PI_F / STEPS) }.map { Offset(halfWidth(it), it) }
        side.forEachIndexed { i, q -> if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }
        side.asReversed().forEach { lineTo(-it.x, it.y) }
        close()
    }
    /** 一段虚线连同后面的空隙有多长：正好分成整数段，首尾接得上 */
    val dash = PathMeasure().apply { setPath(whole, false) }.length / DASHES
    val seamEdge = halfWidth(seam)
    val lamp get() = light

    /** 高度 [y] 处的半宽。圆角用超椭圆，比圆弧更饱满 */
    private fun halfWidth(y: Float): Float {
        val k = abs(y) - (halfHeight - corner)
        if (k <= 0) return 0.5f
        return 0.5f - corner + corner * (1 - min(1f, k / corner).pow(ROUND)).coerceAtLeast(0f).pow(1 / ROUND)
    }

    /** 从 [from] 到 [to] 的一截，靠缝的那条边 [cut] 两端各倒一个小圆角 */
    private fun half(from: Float, to: Float, cut: Float): Path {
        val side = (0..STEPS).map { lerp(from, to, (1 - cos(it * PI_F / STEPS)) / 2) }
            .filter { abs(it - cut) > NOTCH }.map { Offset(halfWidth(it), it) }
        // 都从左边靠缝的那个点出发，绕一圈到右边靠缝的点
        val outward = if (cut == to) side.reversed() else side
        val edge = halfWidth(cut)
        return Path().apply {
            outward.forEachIndexed { i, q -> if (i == 0) moveTo(-q.x, q.y) else lineTo(-q.x, q.y) }
            outward.asReversed().forEach { lineTo(it.x, it.y) }
            quadraticTo(edge, cut, edge - NOTCH, cut)
            lineTo(-edge + NOTCH, cut)
            quadraticTo(-edge, cut, -outward.first().x, outward.first().y)
            close()
        }
    }

    private companion object {
        const val ROUND = 2.6f
        const val GAP = 0.0135f
        const val NOTCH = 0.022f
        const val LIGHT = 0.026f
        const val STEPS = 70
        const val DASHES = 18
    }
}

// ───────────────────────── 画 ─────────────────────────

/** 图案在画面里的宽度：并排时的充电盒，最远和最近时的充电盒，并排和居中时的耳机 */
private const val CASE_IDLE = 112f
private const val CASE_FAR = 32f
private const val CASE_NEAR = 230f
private const val BUDS_IDLE = 134f
private const val BUDS_BUSY = 176f
/** 并排时两个图案各离中线多远 */
private const val APART = 74f

private fun DrawScope.drawFind(
    m: FindMotion, s: FindScene, at: FindLayout, p: Palette, shape: CaseShape, left: Painter, right: Painter,
) {
    val a = m.focused
    val buds = m.target == FindTarget.BUDS
    val cx = size.width / 2
    val apart = if (s.hasCase) APART * at.unit else 0f
    val y = lerp(at.idleY, at.busyY, a)
    // 没选中的那个很快淡出
    val other = clamp(1 - a * 2.2f)
    if (buds || other > 0) {
        drawBuds(m, at, p, if (buds) a else 0f, lerp(cx - apart, cx, if (buds) a else 0f), if (buds) y else at.idleY,
            if (buds) 1f else other, if (s.budsLinked) p.art else p.ink3, s.pro, left, right)
    }
    if (s.hasCase && (!buds || other > 0)) {
        drawCase(m, at, p, shape, if (buds) 0f else a, lerp(cx + apart, cx, if (buds) 0f else a), if (buds) at.idleY else y, if (buds) other else 1f)
    }
}

private fun DrawScope.drawCase(m: FindMotion, at: FindLayout, p: Palette, shape: CaseShape, a: Float, cx: Float, cy: Float, alpha: Float) {
    val u = at.unit
    val b = m.sinceBeat
    val beating = b < 10
    // 按倍数放大：每近一点都大出同样的比例，远处的变化也看得出来
    val width = CASE_FAR * (CASE_NEAR / CASE_FAR).pow(m.grown) * u * (if (beating) 1 + 0.045f * exp(-b * 5.5f) else 1f)
    if (a > 0.02f) drawDots(m, at, p, shape, a, cx, cy, width)

    var open = 0f
    var turn = 0f
    if (beating) {
        open = 0.085f * sin(progress(b, 0f, 0.34f) * PI_F) + 0.05f * sin(progress(b, 0.42f, 0.66f) * PI_F)
        turn = sin(b * 40) * 0.055f * exp(-b * 4.2f)
    } else if (m.phase == FindPhase.SEARCH && a > 0) {
        // 寻找时隔一会儿掀开盖子看一眼
        open = 0.05f * max(0f, sin((m.sincePhase % SWEEP) / SWEEP * 2 * PI_F - 0.6f)).pow(3)
    }
    open *= 0.8f * (1 - m.hushed)
    val w = lerp(CASE_IDLE * u, width, a)
    val color = p.art.copy(alpha = alpha * m.solid)
    val hollow = alpha * (1 - m.solid)
    val line = blend(p.ink3, p.ink2, 0.6f, hollow * (1 - m.hushed))
    val dashed = blend(p.ink3, p.ink2, 0.6f, hollow * m.hushed)
    // 跟着画布一起放大，这里先除回来，线才一样粗
    val outline = Stroke(2.2f * u / w, cap = StrokeCap.Round)
    fun DrawScope.part(path: Path) {
        if (m.solid > 0.01f) drawPath(path, color)
        if (line.alpha > 0.01f) drawPath(path, line, style = outline)
    }
    withTransform({
        translate(cx, cy)
        rotate(degrees(turn * 0.7f), Offset.Zero)
        scale(w, w, Offset.Zero)
    }) {
        part(shape.body)
        withTransform({
            translate(0f, shape.seam - open)
            rotate(degrees(-open * 0.9f), Offset.Zero)
            translate(0f, -shape.seam)
        }) { part(shape.lid) }
        if (dashed.alpha > 0.01f) {
            // 虚线慢慢绕着盒子走，看得出还在找
            val on = shape.dash * 0.56f
            val gaps = floatArrayOf(on, shape.dash - on)
            drawPath(shape.whole, dashed, style = Stroke(2.2f * u / w, pathEffect = PathEffect.dashPathEffect(gaps, -m.time * 0.05f)))
            // 接缝左右对称，不跟着走
            val x = shape.seamEdge
            val parts = 7
            val step = 2 * x / (parts - 1 + 0.56f)
            repeat(parts) {
                val from = -x + it * step
                drawLine(dashed, Offset(from, shape.seam), Offset(from + step * 0.56f, shape.seam), 2.2f * u / w)
            }
            drawCircle(dashed, 0.03f, Offset(0f, shape.lamp))
        }
    }
}

/** 寻找时一圈圈波纹多久走一轮 */
private const val SWEEP = 2.7f
private const val DOT_GAP = 17f

/** 充电盒周围的点：顺着它的轮廓让开，波纹经过时变大变深，离得越近亮起来的越多 */
private fun DrawScope.drawDots(m: FindMotion, at: FindLayout, p: Palette, shape: CaseShape, a: Float, cx: Float, cy: Float, width: Float) {
    val u = at.unit
    val hx = width / 2 / u
    val hy = width * shape.halfHeight / u
    val r = width * shape.corner / u
    val searching = m.phase == FindPhase.SEARCH
    val ringing = m.phase == FindPhase.RING
    val b = m.sinceBeat
    val v = m.loud
    // 每一圈波纹离轮廓多远、多明显
    val front = FloatArray(6)
    val power = FloatArray(6)
    var n = 0
    fun wave(distance: Float, strength: Float) {
        if (distance < 0) return
        // 远的时候波纹荡不开，近了铺满整屏
        val fade = clamp(1.2f - distance / (if (ringing) 150 + 230 * v else 320f)) * strength
        if (fade > 0.01f) { front[n] = distance; power[n++] = fade }
    }
    if (searching) repeat(3) { wave((m.time / SWEEP + it / 3f) % 1f * 300, 0.9f * (1 - m.hushed)) }
    if (ringing) {
        repeat(2) { wave((b - it * 0.26f) * 310, 0.8f + 0.7f * v) }
        wave(m.sinceBeside * 380, 1.6f)
    }
    val glow = if (ringing) 0.1f + 0.9f * v else 0f
    val reach = 8 + 124 * v

    val gap = DOT_GAP * u
    val columns = (size.width / 2 / gap).toInt() + 1
    var y0 = at.top + 8 * u
    while (y0 < at.bottom) {
        for (i in -columns..columns) {
            val dx = (size.width / 2 + i * gap - cx) / u
            val dy = (y0 - cy) / u
            // 到圆角矩形轮廓的距离，以及朝外的方向
            val qx = abs(dx) - hx + r
            val qy = abs(dy) - hy + r
            val ox = max(qx, 0f)
            val oy = max(qy, 0f)
            val l = hypot(ox, oy)
            val d = if (l > 0) l - r else max(qx, qy) - r
            if (d < -3) continue
            val sx = if (dx < 0) -1 else 1
            val sy = if (dy < 0) -1 else 1
            val nx = if (l > 0) ox / l * sx else if (qx > qy) sx.toFloat() else 0f
            val ny = if (l > 0) oy / l * sy else if (qx > qy) 0f else sy.toFloat()
            val push = 11 * exp(-max(d, 0f) / 26)
            val x = cx + (dx + nx * push) * u
            val y = cy + (dy + ny * push) * u
            val fade = clamp((y - at.top - 4 * u) / (70 * u)) * clamp((at.bottom - y) / (110 * u)) * a
            if (fade <= 0.01f) continue
            val e = d + push
            var w = glow * bell(e / reach)
            for (k in 0 until n) w = max(w, power[k] * bell((e - front[k]) / 21))
            drawCircle(
                blend(p.ink3, p.ink2, clamp(w * 1.6f), fade * (0.6f + 0.4f * clamp(w * 2))),
                (1.25f + 2.1f * w) * u, Offset(x, y),
            )
        }
        y0 += gap
    }
}

private fun bell(x: Float) = exp(-x * x)
private fun degrees(radians: Float) = radians * 180 / PI_F

/** 点很多，每帧都要算，直接混 RGB，不走颜色空间转换 */
private fun blend(a: Color, b: Color, t: Float, alpha: Float) =
    Color(lerp(a.red, b.red, t), lerp(a.green, b.green, t), lerp(a.blue, b.blue, t), alpha)

/** 图标里一对耳机的排法（见 design/icons 的 pair）：每只缩到 0.6，左边那只从这里开始，右边镜像 */
private const val POD = 24 * 0.6f
private const val POD_TOP = 4.8f
private const val POD_LEFT = 1.395f
private const val POD_LEFT_PRO = 0.844f
/** 耳机柄底端：蹦的时候绕着它转、压扁 */
private const val FOOT_X = 9.6f
private const val FOOT_Y = 18f

private fun DrawScope.drawBuds(
    m: FindMotion, at: FindLayout, p: Palette, a: Float, cx: Float, cy: Float, alpha: Float, color: Color, pro: Boolean,
    left: Painter, right: Painter,
) {
    val u = at.unit
    val s = lerp(BUDS_IDLE, BUDS_BUSY, a) * u
    // 图标 24 格里的一格
    val k = s * 1.24f / 24
    val ground = cy + s * 0.36f + 5 * u
    fun shadow(o: Pose, side: Int) {
        // 跳得越高，影子越小越淡
        val high = -o.y
        val rx = s * 0.10f * (1 - high * 0.35f)
        val ry = s * 0.026f * (1 - high * 0.35f)
        drawOval(p.ink.copy(alpha = (if (p.dark) 0.2f else 0.11f) * (1 - high * 0.55f) * a * alpha),
            Offset(cx + side * 2.5f * k - rx, ground - ry), Size(rx * 2, ry * 2))
    }
    // 位图按居中时的大小生成一次，其余大小靠缩放
    val full = POD * BUDS_BUSY * u * 1.24f / 24
    val tint = ColorFilter.tint(color)
    fun pod(o: Pose, side: Int, painter: Painter) {
        val foot = 12 + side * (12 - FOOT_X)
        val start = if (pro) POD_LEFT_PRO else POD_LEFT
        val x = if (side < 0) start else 24 - start - POD
        withTransform({
            translate(cx + (foot - 12) * k, cy + (FOOT_Y - 12 + o.y * 13) * k)
            rotate(degrees(side * 0.14f * o.lean * m.bounce), Offset.Zero)
            scale(o.sx, o.sy, Offset.Zero)
            translate((x - foot) * k, (POD_TOP - FOOT_Y) * k)
            scale(POD * k / full, POD * k / full, Offset.Zero)
        }) { with(painter) { draw(Size(full, full), alpha, tint) } }
    }
    if (a > 0.01f) {
        shadow(m.leftPose, -1)
        shadow(m.rightPose, 1)
    }
    pod(m.leftPose, -1, left)
    pod(m.rightPose, 1, right)
    if (m.arcs > 0.02f && a > 0) drawArcs(m, at, p.on, s, cy)
}

/** 两侧的声波弧线，每响一声荡开一次 */
private fun DrawScope.drawArcs(m: FindMotion, at: FindLayout, color: Color, s: Float, cy: Float) {
    val u = at.unit
    val b = m.ringing % BUDS_LOOP
    fun pulse(t: Float) = if (t <= 0) 0f else exp(-t * 4.2f) * sin(min(t * 14, PI_F / 2))
    for (i in 0..2) {
        val late = 0.12f + i * 0.07f
        var beat = max(pulse(b - late), 0.8f * pulse(b - SECOND_BEEP - late))
        // 上一轮的尾巴
        if (m.ringing > BUDS_LOOP) beat = max(beat, 0.8f * pulse(b + BUDS_LOOP - SECOND_BEEP - late))
        val shown = overshoot(progress(m.ringing, 0.1f + i * 0.08f, 0.5f + i * 0.08f))
        val r = (s * 0.60f + (i * 23 + beat * (10 + 10 * m.bounce)) * u) * lerp(0.7f, 1f, shown)
        val half = degrees(0.42f + 0.05f * i)
        val c = color.copy(alpha = m.arcs * clamp(shown) * lerp(0.35f, 1f, clamp(0.25f + beat * 1.3f)))
        val stroke = Stroke((7 + 3 * beat) * u, cap = StrokeCap.Round)
        for (side in intArrayOf(0, 180)) {
            drawArc(c, side - half, half * 2, false, Offset(size.width / 2 - r, cy - r), Size(r * 2, r * 2), style = stroke)
        }
    }
}
