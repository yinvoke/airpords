package com.yin.podsdroid

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/** 完整地址优先。只露出末两段时必须能唯一定位，读不到地址时只接受唯一的输出。 */
internal fun findOutputIndex(target: String, addresses: List<String>): Int? {
    if (target.isBlank()) return null
    val exact = addresses.indexOfFirst { it.equals(target, ignoreCase = true) }
    if (exact >= 0) return exact
    val masked = "XX:XX:XX:XX:" + target.takeLast(5)
    val matches = addresses.indices.filter { addresses[it].equals(masked, ignoreCase = true) }
    if (matches.isNotEmpty()) return matches.singleOrNull()
    return 0.takeIf { addresses.singleOrNull()?.isBlank() == true }
}

/**
 * "播放声音找耳机"：往耳机里循环播一段由弱到强的提示音。
 * 耳机必须还连着手机（在蓝牙范围内）才有用；苹果的"查找"网络定位需要 Apple ID，安卓做不了。
 */
class FindSound(private val context: Context, private val scope: CoroutineScope) {
    private var track: AudioTrack? = null
    private var ramp: Job? = null

    /** @return 是否找到了蓝牙耳机作为输出设备 */
    fun start(address: String): Boolean {
        stop()
        val am = context.getSystemService(AudioManager::class.java)
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        val index = findOutputIndex(address, outputs.map { it.address }) ?: return false
        val rate = 44_100
        // 1 秒一个循环：两声短促的高音 + 停顿
        val pcm = ShortArray(rate)
        fun beep(from: Int, len: Int, freq: Double) {
            for (i in 0 until len) {
                val env = minOf(1.0, i / 400.0, (len - i) / 400.0) // 淡入淡出，避免爆音
                pcm[from + i] = (sin(2 * PI * freq * i / rate) * env * Short.MAX_VALUE * 0.9).toInt().toShort()
            }
        }
        beep(0, rate / 5, 2400.0)
        beep(rate * 3 / 10, rate / 5, 3000.0)

        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        try {
            // 系统拒绝指定的耳机时不能继续往默认输出播。
            if (!t.setPreferredDevice(outputs[index])) return false
            t.write(pcm, 0, pcm.size)
            t.setLoopPoints(0, pcm.size, -1)
            t.setVolume(0.05f)
            t.play()
            track = t
        } finally {
            if (track !== t) t.release()
        }
        // 8 秒内从很小声渐强到最大，万一耳机还戴在耳朵里也来得及摘
        ramp = scope.launch {
            for (step in 1..16) {
                delay(500)
                t.setVolume(0.05f + 0.95f * step / 16f)
            }
        }
        return true
    }

    fun stop() {
        ramp?.cancel()
        ramp = null
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }
}
