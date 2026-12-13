package com.yin.podsdroid.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.yin.podsdroid.R
import com.yin.podsdroid.aap.ListeningMode

// 协议层（aap / ble）不碰 Android 资源，方便单元测试；它们的枚举和型号名在这里换成当前语言的文字

val ListeningMode.labelRes: Int
    @StringRes get() = when (this) {
        ListeningMode.OFF -> R.string.mode_off
        ListeningMode.ANC -> R.string.mode_anc
        ListeningMode.TRANSPARENCY -> R.string.mode_transparency
        ListeningMode.ADAPTIVE -> R.string.mode_adaptive
    }

val ListeningMode.descriptionRes: Int
    @StringRes get() = when (this) {
        ListeningMode.OFF -> R.string.mode_off_desc
        ListeningMode.TRANSPARENCY -> R.string.mode_transparency_desc
        ListeningMode.ADAPTIVE -> R.string.mode_adaptive_desc
        ListeningMode.ANC -> R.string.mode_anc_desc
    }

/** 型号名里要翻译的词：代码里存的英文 → 对应的字符串资源 */
private val modelTerms = listOf(
    "1st generation" to R.string.model_gen_1,
    "2nd generation" to R.string.model_gen_2,
    "3rd generation" to R.string.model_gen_3,
    "Active Noise Cancellation" to R.string.model_anc,
    "Wireless Charging Case" to R.string.model_wireless_case,
    "Apple headphones" to R.string.model_apple_headphones,
)

/** 型号名换成当前语言，例如 AirPods (2nd generation) → AirPods (第2代) */
@Composable
fun modelLabel(name: String?): String? {
    var s = name ?: return null
    for ((en, res) in modelTerms) if (en in s) s = s.replace(en, stringResource(res))
    return s
}
