package com.yin.podsdroid.ui

import com.yin.podsdroid.R
import com.yin.podsdroid.ThemeMode
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设计规范。界面里的圆角、间距、字号、颜色只从这里取。
 */
object Ds {
    // 圆角：同心规则，内层圆角 = 外层圆角 − 内边距
    val CardShape = RoundedCornerShape(32.dp)   // 卡片、容器
    val InnerShape = RoundedCornerShape(24.dp)  // 卡片里贴边的元素（32 − 8）、主页的小卡片
    val SmallShape = RoundedCornerShape(16.dp)  // 再往里一层、菜单
    val FullShape = CircleShape                 // 按钮、开关、状态点、连接弹窗

    // 间距：4 的倍数
    val s1 = 4.dp
    val s2 = 8.dp
    val s3 = 12.dp
    val s4 = 16.dp
    val s5 = 20.dp
    val s6 = 24.dp
    val s8 = 32.dp

    val Margin = 20.dp  // 屏幕左右边距
    val Row = 56.dp     // 列表行高
    val Tile = 64.dp    // 小卡片的最小高度
    val Touch = 48.dp   // 可点区域的最小边长
    val Dot = 6.dp      // 状态点
    val Knob = 2.dp     // 开关、滑块圆钮的阴影

    // 字号
    val Num = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp, fontFeatureSettings = "tnum")
    val Title = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
    val Body = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Normal, lineHeight = 22.sp)
    val FieldTitle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
    val Detail = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, lineHeight = 20.sp)
    val Label = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 17.sp)
    val Foot = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, lineHeight = 17.sp)
}

/** 颜色：黑白灰 + 一个绿。"选中 / 打开"统一用 ink 底、onInk 字 */
data class Palette(
    val ink: Color,
    val onInk: Color,
    val ink2: Color,
    val ink3: Color,
    /** 「查找」页上放大的耳机和充电盒 */
    val art: Color,
    val line: Color,
    val surface: Color,
    val track: Color,
    /** 浅色圆形按钮的底色 */
    val ghost: Color,
    /** 展台底板的渐变：比页面深一档，衬出白色的耳机 */
    val stageTop: Color,
    val stageBottom: Color,
    val bgTop: Color,
    val bgMid: Color,
    val bgBottom: Color,
    val on: Color,
    val danger: Color,
    /** 电量偏低 */
    val warn: Color,
    val dark: Boolean,
) {
    /** 只建一次：每次取都新建的话，用它的页面每次重组都会被当成背景变了而重画 */
    val background = Brush.verticalGradient(0f to bgTop, 0.4f to bgMid, 1f to bgBottom)
}

private val LightPalette = Palette(
    ink = Color(0xFF1D1D1F),
    onInk = Color.White,
    ink2 = Color(0xFF86868B),
    ink3 = Color(0xFFC7C7CC),
    art = Color(0xFF2E2E32),
    line = Color(0x14000000),
    surface = Color.White,
    track = Color(0xFFE5E5EA),
    ghost = Color(0xFFF2F2F5),
    stageTop = Color(0xFFDFDFE6),
    stageBottom = Color(0xFFC9C9D3),
    bgTop = Color.White,
    bgMid = Color(0xFFF4F4F6),
    bgBottom = Color(0xFFECECEF),
    on = Color(0xFF34C759),
    danger = Color(0xFFFF3B30),
    warn = Color(0xFFFF9500),
    dark = false,
)

private val DarkPalette = Palette(
    ink = Color(0xFFF5F5F7),
    onInk = Color(0xFF1D1D1F),
    ink2 = Color(0xFF98989D),
    ink3 = Color(0xFF48484A),
    art = Color.White,
    line = Color(0x1FFFFFFF),
    surface = Color(0xFF1C1C1E),
    track = Color(0xFF39393D),
    ghost = Color(0xFF2C2C2E),
    stageTop = Color(0xFF2C2C30),
    stageBottom = Color(0xFF1A1A1D),
    bgTop = Color(0xFF151517),
    bgMid = Color(0xFF0B0B0C),
    bgBottom = Color(0xFF000000),
    on = Color(0xFF30D158),
    danger = Color(0xFFFF453A),
    warn = Color(0xFFFF9F0A),
    dark = true,
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

@Composable
fun PodsTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, fillBackground: Boolean = true, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val p = if (dark) DarkPalette else LightPalette
    // Material 组件（对话框、菜单、输入框）也跟着用这套颜色
    val scheme = remember(p) {
        (if (p.dark) darkColorScheme() else lightColorScheme()).copy(
            primary = p.ink, onPrimary = p.onInk, background = p.bgBottom, onBackground = p.ink,
            surface = p.surface, onSurface = p.ink, onSurfaceVariant = p.ink2, error = p.danger,
            surfaceContainer = p.surface, surfaceContainerHigh = p.surface, surfaceContainerHighest = p.track,
            surfaceContainerLow = p.surface, outline = p.ink3, outlineVariant = p.line,
        )
    }
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme) {
            // 悬浮弹窗里不要整块背景，只要颜色和字体
            if (fillBackground) Surface(color = p.bgBottom, contentColor = p.ink, content = content) else content()
        }
    }
}

/** 整宽的黑色胶囊按钮 */
@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(
        modifier.fillMaxWidth().height(Ds.Row).clip(Ds.FullShape).background(if (enabled) p.ink else p.ink3).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Ds.Title, color = p.onInk) }
}

@Composable
fun PermissionScreen(onRequest: () -> Unit, onFeedback: () -> Unit) {
    val p = LocalPalette.current
    Column(
        Modifier.fillMaxSize().background(p.background).padding(horizontal = Ds.s8),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PairIcon(pro = false, color = p.ink, modifier = Modifier.size(120.dp))
        Spacer(Modifier.height(Ds.s8))
        Text(stringResource(R.string.perm_title), style = Ds.Num, color = p.ink)
        Spacer(Modifier.height(Ds.s3))
        Text(
            stringResource(R.string.perm_body),
            textAlign = TextAlign.Center,
            style = Ds.Body,
            color = p.ink2,
        )
        Spacer(Modifier.height(Ds.s8))
        PrimaryButton(stringResource(R.string.perm_continue), onClick = onRequest)
        androidx.compose.material3.TextButton(onClick = onFeedback) {
            Text(stringResource(R.string.page_feedback), style = Ds.Label)
        }
    }
}
