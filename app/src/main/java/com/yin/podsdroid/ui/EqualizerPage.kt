package com.yin.podsdroid.ui

import com.yin.podsdroid.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yin.podsdroid.aap.AapMessage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

private val bandNames = listOf(R.string.band_low, R.string.band_mid, R.string.band_high)
private const val Dots = 61

/**
 * 「均衡器」页，样子跟 Mac 上的一样：一条点线，按住低 / 中 / 高任意一段上下拖。
 * 中间那条线（50）是不调整。
 */
@Composable
fun ColumnScope.EqualizerContent(eq: AapMessage.Eq?, onChange: (Int, Int, Int) -> Unit) {
    if (eq == null) return
    val p = LocalPalette.current
    // 拖动时先只改本地的值，松手再发给耳机；耳机那边的值跟上以后再丢掉本地的
    var local by remember { mutableStateOf<List<Int>?>(null) }
    var active by remember { mutableIntStateOf(-1) }
    LaunchedEffect(eq) { if (active < 0) local = null }
    val values = local ?: listOf(eq.low, eq.mid, eq.high)
    val flat = values.all { it == 50 }
    val current by rememberUpdatedState(values)
    val send by rememberUpdatedState(onChange)

    Spacer(Modifier.height(Ds.s3))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf {
            ChoiceRow(stringResource(R.string.equalizer), options = listOf(0 to stringResource(R.string.eq_recommended), 1 to stringResource(R.string.eq_custom)), selected = if (flat) 0 else 1) {
                if (it == 0 && !flat) { local = listOf(50, 50, 50); onChange(50, 50, 50) }
            }
        })
    }
    Text(
        stringResource(R.string.eq_note),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Ds.Margin + Ds.s5).padding(top = Ds.s3),
        style = Ds.Label, color = p.ink2,
    )

    Spacer(Modifier.height(Ds.s6))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Column {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(280.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            val band = (down.position.x / (size.width / 3f)).toInt().coerceIn(0, 2)
                            val start = current[band]
                            val plot = size.height - 2 * Ds.s6.toPx()
                            active = band
                            drag(down.id) { change ->
                                change.consume()
                                val v = (start + (down.position.y - change.position.y) / plot * 100f).roundToInt().coerceIn(0, 100)
                                local = current.toMutableList().also { it[band] = v }
                            }
                            active = -1
                            local?.let { send(it[0], it[1], it[2]) }
                        }
                    },
            ) {
                val pad = Ds.s6.toPx()
                val plot = size.height - 2 * pad
                val third = size.width / 3f
                // 正在拖的那一段：淡淡的灰色竖条
                if (active >= 0) {
                    drawRect(
                        Brush.verticalGradient(0f to Color.Transparent, 0.3f to p.track, 0.7f to p.track, 1f to Color.Transparent),
                        topLeft = Offset(third * active, 0f), size = Size(third, size.height),
                    )
                }
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                for (i in 0..2) {
                    val x = third * (i + 0.5f)
                    drawLine(p.ink3, Offset(x, pad), Offset(x, size.height - pad), 1.dp.toPx(), pathEffect = dash)
                }
                // 点线：三个频段之间平滑过渡，两头保持水平
                fun y(v: Float) = pad + plot * (1f - v / 100f)
                val left = Ds.s5.toPx()
                val span = size.width - 2 * left
                for (i in 0 until Dots) {
                    val x = left + span * i / (Dots - 1)
                    val t = (x / third - 0.5f).coerceIn(0f, 2f)
                    val k = t.toInt().coerceAtMost(1)
                    val f = (1f - cos((t - k) * PI.toFloat())) / 2f
                    val v = values[k] + (values[k + 1] - values[k]) * f
                    drawCircle(p.ink, 2.5.dp.toPx(), Offset(x, y(v)))
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = Ds.s4)) {
                bandNames.forEachIndexed { i, name ->
                    Text(stringResource(name), Modifier.weight(1f), style = Ds.Title, color = if (active == i) p.ink else p.ink2, textAlign = TextAlign.Center)
                }
            }
        }
    }

    Spacer(Modifier.height(Ds.s4))
    Box(Modifier.fillMaxWidth().padding(horizontal = Ds.Margin), contentAlignment = Alignment.CenterEnd) {
        // 已经是默认值时按钮变淡、点不了
        Box(
            Modifier
                .heightIn(min = Ds.Touch).widthIn(min = 120.dp)
                .clip(Ds.FullShape).background(p.ghost)
                .then(if (flat) Modifier else Modifier.clickable { local = listOf(50, 50, 50); onChange(50, 50, 50) }),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.eq_restore), style = Ds.Body, color = if (flat) p.ink3 else p.ink) }
    }
}
