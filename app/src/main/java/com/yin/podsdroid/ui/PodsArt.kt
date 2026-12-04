package com.yin.podsdroid.ui

import com.yin.podsdroid.R
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.yin.podsdroid.aap.ListeningMode

private val SparklePath by lazy {
    PathParser().parsePathString("M21 3l1.4 3.6L26 8l-3.6 1.4L21 13l-1.4-3.6L16 8l3.6-1.4z").toPath()
}

/** 一对耳机的图标（自绘，见 design/icons），Pro 型号带耳塞 */
@Composable
fun PairIcon(pro: Boolean, color: Color, modifier: Modifier = Modifier) {
    Image(
        painterResource(if (pro) R.drawable.ic_pods_pro_pair else R.drawable.ic_pods_pair), null,
        modifier, colorFilter = ColorFilter.tint(color),
    )
}

/**
 * 电量圆环：中间是部件图标，环的长度是电量。
 * 没戴在耳朵上（dim）时图标变灰。
 * 绿色正常，20% 及以下橙色，10% 及以下红色；没有数据时只剩灰色的底环。
 */
@Composable
fun BatteryRing(level: Int?, charging: Boolean, icon: Int, modifier: Modifier = Modifier, dim: Boolean = false) {
    val p = LocalPalette.current
    val fraction by animateFloatAsState((level ?: 0) / 100f, tween(500), label = "level")
    val color = levelColor(level, charging) ?: p.on
    Box(modifier.size(88.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 7.dp.toPx()
            val inset = Offset(w / 2, w / 2)
            val arc = Size(size.width - w, size.height - w)
            drawArc(p.track, 0f, 360f, false, inset, arc, style = Stroke(w))
            if (level != null) drawArc(color, -90f, 360f * fraction, false, inset, arc, style = Stroke(w, cap = StrokeCap.Round))
        }
        Image(painterResource(icon), null, Modifier.size(44.dp), colorFilter = ColorFilter.tint(if (level != null && !dim) p.ink else p.ink3))
    }
}

/** 电量低时的提醒色；正常电量返回 null */
@Composable
fun levelColor(level: Int?, charging: Boolean): Color? {
    val p = LocalPalette.current
    return when {
        level == null || charging -> null
        level <= 10 -> p.danger
        level <= 20 -> p.warn
        else -> null
    }
}

@Composable
fun ModeIcon(mode: ListeningMode, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        scale(size.width / 28f, size.height / 28f, pivot = Offset.Zero) {
            val c = Offset(14f, 14f)
            when (mode) {
                ListeningMode.OFF -> drawCircle(color, 5f, c, style = Stroke(2.2f))
                ListeningMode.TRANSPARENCY -> {
                    drawCircle(color, 4f, c)
                    fun dashed(gap: Float) = Stroke(2f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.5f, gap)))
                    drawCircle(color, 8.5f, c, style = dashed(4f))
                    drawCircle(color, 12.5f, c, style = dashed(5f))
                }
                ListeningMode.ADAPTIVE -> {
                    drawCircle(color, 4f, Offset(12f, 16f))
                    drawArc(
                        color, startAngle = 180f, sweepAngle = 90f, useCenter = false,
                        topLeft = Offset(3.5f, 7.5f), size = Size(17f, 17f),
                        style = Stroke(2f, cap = StrokeCap.Round),
                    )
                    drawPath(SparklePath, color)
                }
                ListeningMode.ANC -> {
                    drawCircle(color, 4f, c)
                    drawCircle(color, 8.5f, c, style = Stroke(2.2f))
                    drawCircle(color, 12.5f, c, style = Stroke(2.2f))
                }
            }
        }
    }
}
