package com.yin.podsdroid.react

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent

/**
 * 用系统的媒体按键和媒体音量控制正在播放的 App，和按耳机线控是同一条路，不需要额外权限。
 * 压低音量时把原来的音量记在本机：进程中途被杀的话，下次启动还能还原。
 */
class MediaControl(context: Context, private val log: (String) -> Unit) : MediaPort {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sp = context.getSharedPreferences("media", Context.MODE_PRIVATE)

    override fun isPlaying(): Boolean = runCatching {
        audio.isMusicActive && audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in BLUETOOTH_OUTPUTS }
    }.getOrDefault(false)

    override fun pause() = key(KeyEvent.KEYCODE_MEDIA_PAUSE)
    override fun play() = key(KeyEvent.KEYCODE_MEDIA_PLAY)

    private fun key(code: Int) {
        val t = SystemClock.uptimeMillis()
        runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            audio.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        }.onFailure { log("发送媒体按键失败: $it") }
    }

    override fun duck(): Boolean = runCatching {
        if (sp.contains(K_ORIGINAL)) return false
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val low = Reactions.duckedVolume(current)
        if (low >= current) return false
        // 先记再改：改完还没来得及记就被杀的话，音量就还不回去了
        sp.edit().putInt(K_ORIGINAL, current).putInt(K_LOW, low).commit()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, low, 0)
        true
    }.onFailure {
        sp.edit().clear().apply()
        log("压低媒体音量失败: $it")
    }.getOrDefault(false)

    override fun restore(): Boolean = runCatching {
        if (!sp.contains(K_ORIGINAL)) return false
        val original = sp.getInt(K_ORIGINAL, 0)
        val low = sp.getInt(K_LOW, 0)
        sp.edit().clear().apply()
        // 音量已经不是我们压到的那一格：用户自己调过了，尊重他的选择
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != low) return false
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, original, 0)
        true
    }.onFailure { log("还原媒体音量失败: $it") }.getOrDefault(false)

    private companion object {
        const val K_ORIGINAL = "duck_original"
        const val K_LOW = "duck_low"
        val BLUETOOTH_OUTPUTS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        )
    }
}
