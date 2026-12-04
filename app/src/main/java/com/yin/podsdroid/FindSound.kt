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

/**
 * "播放声音找耳机"：往耳机里循环播一段由弱到强的提示音。
 * 耳机必须还连着手机（在蓝牙范围内）才有用；苹果的"查找"网络定位需要 Apple ID，安卓做不了。
 */
class FindSound(private val context: Context, private val scope: CoroutineScope) {
    private var track: AudioTrack? = null
    private var ramp: Job? = null

    /** @return 是否找到了蓝牙耳机作为输出设备 */
    fun start(): Boolean {
        stop()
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
        t.write(pcm, 0, pcm.size)
        t.setLoopPoints(0, pcm.size, -1)

        // 只往蓝牙耳机里放，免得手机外放把人吓一跳
        val am = context.getSystemService(AudioManager::class.java)
        val bt = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        if (bt == null) {
            t.release()
            return false
        }
        t.setPreferredDevice(bt)
        t.setVolume(0.05f)
        t.play()
        track = t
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
