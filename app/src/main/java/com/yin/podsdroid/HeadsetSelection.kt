package com.yin.podsdroid

import android.bluetooth.BluetoothProfile

/** 同一轮查询的快照。读不到音频状态不代表耳机已断开。 */
internal data class HeadsetOption<T>(
    val device: T,
    val linked: Boolean?,
    val audio: Int?,
    val playing: Boolean?,
) {
    val hasAudio get() = playing == true || audio == BluetoothProfile.STATE_CONNECTED
    val effectiveLink get() = if (hasAudio) true else linked
}

/** 只比较符合 AirPods 匹配规则的设备。同级优先沿用当前设备，最后才按配对顺序。 */
internal fun <T> selectHeadset(options: List<HeadsetOption<T>>, current: T?): HeadsetOption<T>? =
    options.maxWithOrNull(compareBy<HeadsetOption<T>>(
        { it.playing == true },
        { it.hasAudio },
        { it.linked == true },
        { it.device == current },
    ))
