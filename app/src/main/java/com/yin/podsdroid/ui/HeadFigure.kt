package com.yin.podsdroid.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/*
 * 戴着耳机的人像，像通讯录里的默认头像：圆头、肩膀、眼睛和微笑，不带发型这类看得出性别的特征。
 * 头是一个球，眼睛、嘴和耳机都是球面上的点，跟着一起转，再投到画面上。
 */

/** 圆形底板和头的半径，设计稿单位 */
private const val STAGE = 112f
private const val HEAD = 54f
private const val RAD = PI.toFloat() / 180
private val SIDES = floatArrayOf(-1f, 1f)

/** 某个姿势下的头 */
private class Head(private val stage: Offset, pitch: Float, yaw: Float, val u: Float) {
    private val sinP = sin(pitch * RAD)
    private val cosP = cos(pitch * RAD)
    /** 脸朝画面右边转了多少 */
    val sinY = sin(yaw * RAD)
    private val cosY = cos(yaw * RAD)
    /** 低头时整个头往下一点，转头时往旁边一点 */
    val center = Offset(stage.x + 5 * sinY * u, stage.y + (-20 + 12 * sinP) * u)
    val outline = Path().apply { addOval(Rect(center, HEAD * u)) }

    /** 头上的一点转过去以后在画面上的位置，往右 [az] 度、往上 [el] 度；[depth] 是它朝着我们多少，负数在背面 */
    inline fun <T> at(az: Float, el: Float, use: (Offset, depth: Float) -> T): T {
        val x0 = sin(az * RAD) * cos(el * RAD)
        val y0 = sin(el * RAD)
        val z0 = cos(az * RAD) * cos(el * RAD)
        // 先低头再转头
        val y = y0 * cosP - z0 * sinP
        val z = y0 * sinP + z0 * cosP
        return use(Offset(center.x + (x0 * cosY + z * sinY) * HEAD * u, center.y - y * HEAD * u), z * cosY - x0 * sinY)
    }

    /** 这一侧的耳朵朝着我们转过来多少：1 是正对着，负数是转到后面去了 */
    fun near(side: Float) = -side * sinY
}

/**
 * @param stage 圆形底板的圆心，@param u 设计稿上 1 个单位等于多少像素
 * @param pitch 低头为正，@param yaw 转向画面右边为正，单位度
 */
internal fun DrawScope.drawFigure(p: Palette, stage: Offset, u: Float, pitch: Float, yaw: Float, roll: Float = 0f) {
    val skin = if (p.dark) Color(0xFFD1D1D6) else Color.White
    val body = if (p.dark) Color(0xFF7C7C81) else Color(0xFFB4B4BE)
    val face = if (p.dark) Color(0xFF1C1C1E) else p.art
    val head = Head(stage, pitch, yaw, u)
    drawCircle(p.track, STAGE * u, stage)
    clipPath(Path().apply { addOval(Rect(stage, STAGE * u)) }) {
        withTransform({
            translate(stage.x, stage.y)
            scale(u, u, Offset.Zero)
        }) { drawPath(shoulders, body) }
        // 歪头时只转头和耳机，肩膀保持水平。
        withTransform({ rotate(roll, stage + Offset(0f, 34 * u)) }) {
            // 头和肩膀不连着，低头时也留一道空
            drawPath(head.outline, p.track, style = Stroke(18 * u))
            for (side in SIDES) if (head.near(side) < 0.2f) drawBud(head, side, 1f, p.art, skin)
            drawPath(head.outline, skin)
            drawFace(head, face)
            // 转过来朝着我们的那只耳机盖在头上，慢慢显出来，不会突然跳到前面
            for (side in SIDES) {
                val front = ((head.near(side) - 0.02f) / 0.14f).coerceIn(0f, 1f)
                if (front > 0f) drawBud(head, side, front, p.art, skin)
            }
        }
    }
}

/** 原点在底板的圆心 */
private val shoulders = Path().apply {
    moveTo(-78f, STAGE)
    lineTo(-78f, 114f)
    cubicTo(-78f, 76.3f, -51.9f, 56f, -11.3f, 56f)
    lineTo(11.3f, 56f)
    cubicTo(51.9f, 56f, 78f, 76.3f, 78f, 114f)
    lineTo(78f, STAGE)
    close()
}

private fun DrawScope.drawFace(head: Head, color: Color) {
    val u = head.u
    for (side in SIDES) head.at(side * 20f, 3f) { o, depth ->
        // 越往侧面转越窄
        val w = 10 * u * (depth / 0.93f).coerceIn(0.3f, 1f)
        val h = 15 * u
        if (depth > 0.15f) drawOval(color, Offset(o.x - w / 2, o.y - h / 2), Size(w, h))
    }
    val a = head.at(-13f, -22f) { o, _ -> o }
    val b = head.at(13f, -22f) { o, _ -> o }
    drawPath(
        Path().apply {
            moveTo(a.x, a.y)
            quadraticTo((a.x + b.x) / 2, (a.y + b.y) / 2 + 9 * u, b.x, b.y)
        },
        color, style = Stroke(4.6f * u, cap = StrokeCap.Round),
    )
}

private fun DrawScope.drawBud(head: Head, side: Float, alpha: Float, color: Color, skin: Color) {
    val u = head.u
    val near = head.near(side)
    val facing = near.coerceAtLeast(0f)
    val o = head.at(side * 90f, -4f) { o, _ -> o } + Offset(side * 8 * (1 - abs(near)) * u, 0f)
    val shape = budShape(9 + 1.5f * facing)
    fun DrawScope.place(draw: DrawScope.() -> Unit) = withTransform({
        translate(o.x, o.y)
        // 柄朝下、稍微往前
        rotate(-atan2(head.sinY * 9 * facing, 26f) / RAD, Offset.Zero)
        scale(u, u, Offset.Zero)
    }, draw)
    // 盖在脸上时和嘴角、脸边留一道空
    if (near > 0) clipPath(head.outline) {
        place { drawPath(shape, skin, alpha, Stroke(6f, join = StrokeJoin.Round)) }
    }
    place { drawPath(shape, color, alpha) }
}

/** @param r 耳机头的半宽。原点在耳机头的中心 */
private fun budShape(r: Float) = Path().apply {
    val stem = 4.6f
    val low = 32f
    moveTo(-r, 0f)
    cubicTo(-r, -11.5f, r, -11.5f, r, 0f)
    cubicTo(r, 7f, stem, 7.5f, stem, 14f)
    lineTo(stem, low - stem)
    cubicTo(stem, low + 1.5f, -stem, low + 1.5f, -stem, low - stem)
    lineTo(-stem, 14f)
    cubicTo(-stem, 7.5f, -r, 7f, -r, 0f)
    close()
}
