package com.yin.podsdroid.react

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.react.MediaPort.Playback

/**
 * 用系统的媒体按键和媒体音量控制正在播放的 App，和按耳机线控是同一条路，不需要额外权限。
 * 压低和还原音量的过程见 [VolumeDucker]。
 */
class MediaControl(
    context: Context,
    schedule: Scheduler,
    record: (Event, Int?) -> Unit,
    private val log: (String) -> Unit,
) : MediaPort {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sp = context.getSharedPreferences("media", Context.MODE_PRIVATE)

    override fun playback(): Playback = runCatching {
        when {
            !onBluetooth() -> Playback.NO_BLUETOOTH
            audio.isMusicActive -> Playback.PLAYING
            else -> Playback.IDLE
        }
    }.getOrDefault(Playback.UNKNOWN)

    private fun onBluetooth() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in BLUETOOTH_OUTPUTS }

    override fun pause() = key(KeyEvent.KEYCODE_MEDIA_PAUSE)
    override fun play() = key(KeyEvent.KEYCODE_MEDIA_PLAY)

    private fun key(code: Int): Boolean {
        val t = SystemClock.uptimeMillis()
        return runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        }.onFailure { log("发送媒体按键失败: $it") }.isSuccess
    }

    override fun duck(): Boolean = runCatching { ducker.duck() }
        .onFailure { log("压低媒体音量失败: $it") }.getOrDefault(false)

    override fun restore(now: Boolean): Boolean = runCatching { ducker.restore(now) }
        .onFailure { log("还原媒体音量失败: $it") }.getOrDefault(false)

    private val ducker = VolumeDucker(object : VolumePort {
        override var volume: Int
            get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            set(value) {
                runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0) }
                    .onFailure { log("设置媒体音量失败: $it") }
            }
        override val max get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        override val onHeadset get() = onBluetooth()
        override var ducked: Ducked?
            get() = if (sp.contains(K_ORIGINAL)) Ducked(sp.getInt(K_ORIGINAL, 0), sp.getInt(K_LOW, 0)) else null
            set(value) {
                val first = !sp.contains(K_ORIGINAL)
                val edit = sp.edit()
                if (value == null) edit.clear() else edit.putInt(K_ORIGINAL, value.original).putInt(K_LOW, value.last)
                // 第一次要等它写进文件再动音量；渐变途中的每一步不等，免得卡住主线程
                if (first && value != null) edit.commit() else edit.apply()
            }
    }, schedule) { moved ->
        record(Event.TALK_VOLUME_MOVED, moved)
        log("对话感知：音量被调过（差 $moved 档），不再改动")
    }

    private companion object {
        const val K_ORIGINAL = "duck_original"
        const val K_LOW = "duck_low"
        val BLUETOOTH_OUTPUTS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        )
    }
}
