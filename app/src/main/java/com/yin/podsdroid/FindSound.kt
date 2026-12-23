package com.yin.podsdroid

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** 提示音从最小声涨到最大声要多久 */
internal const val FIND_RAMP_MS = 4_000L
private const val QUIETEST = 0.1f
/** 分几次变大。一点点匀速变大时耳朵会跟着适应，听不出来；每秒明显响一截才听得出 */
private const val FIND_STEPS = 4

/** 响了 [elapsedMs] 毫秒时的音量，0 到 1。人耳听的是倍数，所以每一档乘同样的倍数（约 5 分贝）。 */
internal fun findVolume(elapsedMs: Long): Float {
    val step = (elapsedMs * FIND_STEPS / FIND_RAMP_MS).coerceIn(0, FIND_STEPS.toLong())
    return QUIETEST.pow(1 - step.toFloat() / FIND_STEPS)
}

private const val FIND_RATE = 22_050

/**
 * 整段提示音：每秒两声短促的高音加停顿，按 [findVolume] 变大，最后一秒是最大声，用来循环。
 * 大小直接写在声音数据里，不靠播放时再调音量。
 */
internal fun findPcm(rate: Int = FIND_RATE): ShortArray {
    val seconds = (FIND_RAMP_MS / 1000).toInt() + 1
    val pcm = ShortArray(rate * seconds)
    fun beep(from: Int, freq: Double, volume: Float) {
        val len = rate / 5
        val fade = rate / 110.0 // 淡入淡出，避免爆音
        for (i in 0 until len) {
            val env = minOf(1.0, i / fade, (len - i) / fade)
            // 放大后削平顶部：峰值不变，听起来更响、更尖
            val wave = (sin(2 * PI * freq * i / rate) * 2.5).coerceIn(-1.0, 1.0)
            pcm[from + i] = (wave * env * Short.MAX_VALUE * 0.98 * volume).toInt().toShort()
        }
    }
    for (s in 0 until seconds) {
        val volume = findVolume(s * 1000L)
        beep(s * rate, 2400.0, volume)
        beep(s * rate + rate * 3 / 10, 3000.0, volume)
    }
    return pcm
}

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
 * "播放声音找耳机"：往耳机里循环播一段由弱到强的提示音。从很小声开始，万一耳机还戴在耳朵里也来得及摘。
 * 耳机必须还连着手机（在蓝牙范围内）才有用；苹果的"查找"网络定位需要 Apple ID，安卓做不了。
 */
class FindSound(context: Context, private val prefs: Prefs, private val scope: CoroutineScope,
    private val diagnostics: Diagnostics, private val log: (String) -> Unit) {
    private val am = context.getSystemService(AudioManager::class.java)
    private var track: AudioTrack? = null
    private var settle: Job? = null

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    /** 正在放的音乐先停下，不然音量拉满时音乐也跟着最大声；放开后由播放器自己接着放 */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener {}.build()

    private val volume = LoudVolume(object : LoudVolume.Io {
        override var saved by prefs::volumeBeforeFind
        override var volume: Int
            get() = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            set(value) {
                runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0) }.onFailure { log("调耳机音量失败: $it") }
                log("查找提示音：耳机音量调到 $value/$max，实际 ${am.getStreamVolume(AudioManager.STREAM_MUSIC)}")
            }
        override val max get() = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        override fun playsOn(address: String): Boolean {
            val now = if (Build.VERSION.SDK_INT >= 33) am.getAudioDevicesForAttributes(attributes) else headsets()
            return findOutputIndex(address, now.filter(::isHeadset).map { it.address }) != null
        }
    })

    init {
        // 注册时系统会先报一遍已经连着的，所以 App 被杀掉后重开也会走到这里
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) {
                if (added.any(::isHeadset)) restoreVolume()
            }
        }, Handler(Looper.getMainLooper()))
    }

    private fun isHeadset(d: AudioDeviceInfo) =
        d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || d.type == AudioDeviceInfo.TYPE_BLE_HEADSET

    private fun headsets() = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter(::isHeadset)

    /** 耳机刚连上时声音要过一会儿才切过去，多试几次 */
    private fun restoreVolume() {
        settle?.cancel()
        if (prefs.volumeBeforeFind == null) return
        if (restored()) return
        log("查找提示音：耳机不在，音量等它连上再恢复")
        diagnostics.record(Event.FIND_VOLUME_PENDING)
        settle = scope.launch {
            repeat(20) {
                delay(500)
                if (track != null || restored()) return@launch
            }
        }
    }

    private fun restored(): Boolean {
        if (!volume.restore()) return false
        diagnostics.record(Event.FIND_VOLUME_RESTORED, percent())
        return true
    }

    private fun percent() = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    /** 响的时候要不要用最大音量：还有耳机戴在耳朵里时不用 */
    fun loud(address: String, on: Boolean) {
        if (track == null) return
        if (on) {
            volume.raise(address)
            diagnostics.record(Event.FIND_VOLUME, percent())
        } else {
            log("查找提示音：还有耳机戴着，不用最大音量")
            volume.restore()
            diagnostics.record(Event.FIND_VOLUME_KEPT, percent())
        }
    }

    /**
     * @param loud 用最大音量，见 [loud]
     * @return 是否找到了蓝牙耳机作为输出设备
     */
    fun start(address: String, loud: Boolean): Boolean {
        stop()
        val outputs = headsets()
        val index = findOutputIndex(address, outputs.map { it.address }) ?: return false
        val pcm = findPcm()
        val t = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(FIND_RATE)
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
            // 没写全就循环不到最后一秒，当作放不了
            if (t.write(pcm, 0, pcm.size) != pcm.size) return false
            t.setLoopPoints(pcm.size - FIND_RATE, pcm.size, -1)
            settle?.cancel()
            am.requestAudioFocus(focus)
            t.play()
            track = t
            loud(address, loud)
        } finally {
            if (track !== t) t.release()
        }
        return true
    }

    fun stop() {
        val t = track ?: return
        track = null
        runCatching { t.stop() }
        t.release()
        restoreVolume()
        am.abandonAudioFocusRequest(focus)
    }
}
