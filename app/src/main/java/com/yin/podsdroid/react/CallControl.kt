package com.yin.podsdroid.react

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.yin.podsdroid.feedback.Diagnostics.Event

/**
 * 运营商电话的响铃、接听和拒接。微信这类 App 自己的通话，系统不让别的 App 接。
 *
 * 用系统广播而不是 TelephonyCallback：后者只报默认那张卡的来电，双卡手机上另一张卡响铃时收不到。
 */
class CallControl(
    private val app: Context,
    private val record: (Event, Int?) -> Unit,
    private val log: (String) -> Unit,
    private val onRinging: (Boolean) -> Unit,
) {
    private var listening = false
    private var ringing = false
    /** 这次来电已经替用户接听或拒接过 */
    private var acted = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onState(intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return)
        }
    }

    /** 开关或权限变了以后调用 */
    fun sync(enabled: Boolean) {
        val on = enabled && hasPermission(app)
        if (on == listening) return
        listening = on
        if (on) {
            ContextCompat.registerReceiver(
                app, receiver, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED,
            )
        } else {
            app.unregisterReceiver(receiver)
            ring(false)
        }
    }

    private fun onState(state: String) {
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                if (ringing) return
                // 正在和别人通话（包括微信语音）时又有电话打进来：聊天时本来就会点头，这时不能替用户接
                val mode = app.getSystemService(AudioManager::class.java).mode
                if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
                    record(Event.CALL_BUSY, mode)
                    log("来电响铃，但正在通话，不用头部姿势")
                    return
                }
                record(Event.CALL_RINGING, null)
                log("来电响铃")
                ring(true)
            }
            else -> {
                if (!ringing) return
                val answered = state == TelephonyManager.EXTRA_STATE_OFFHOOK
                record(Event.CALL_RING_END, if (answered) 1 else 0)
                log("来电${if (answered) "已接通" else "已结束"}${if (acted) "（头部姿势）" else ""}")
                ring(false)
            }
        }
    }

    private fun ring(on: Boolean) {
        if (ringing == on) return
        ringing = on
        acted = false
        onRinging(on)
    }

    /** 点头接听，摇头拒接 */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION") // 系统建议的替代方式只给默认电话 App 用
    fun act(gesture: HeadGesture) {
        val answer = gesture == HeadGesture.NOD
        val event = if (answer) Event.CALL_ANSWER else Event.CALL_DECLINE
        acted = true
        val telecom = app.getSystemService(TelecomManager::class.java)
        runCatching { if (answer) { telecom.acceptRingingCall(); true } else telecom.endCall() }
            .onSuccess { ok ->
                record(event, if (ok) 1 else 0)
                log(if (answer) "点头：请系统接听" else "摇头：请系统拒接，${if (ok) "成功" else "系统没有执行"}")
            }
            .onFailure {
                record(Event.CALL_FAILED, null)
                log("${if (answer) "接听" else "拒接"}失败: $it")
            }
    }

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS)

        fun hasPermission(context: Context) = PERMISSIONS.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }
}
