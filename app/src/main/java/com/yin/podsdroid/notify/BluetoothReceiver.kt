package com.yin.podsdroid.notify

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import com.yin.podsdroid.Prefs
import com.yin.podsdroid.repo

/**
 * 写在清单里的广播接收器：有蓝牙设备连上手机时系统会叫醒 App（需要用户允许自启动）。
 * 是 AirPods 的话就去连控制通道，后面的通知、弹窗都由 PodsRepository 触发。
 * 如果开着「记住上次使用的位置」，连上和断开时各记一次手机的位置，见 [com.yin.podsdroid.LastPlace]。
 */
class BluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED) return onDisconnected(context, intent)
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val repo = context.repo
        // 连上时的位置也在里面记。不像断开时那样撑住这条广播：撑着的时候，后面的音频、电量广播都要排队等
        if (!repo.onDeviceConnected(device)) return
        // 系统只在收到这条广播后的一小段时间内允许从后台启动前台服务，所以不等控制通道连上就先启动；
        // 最后没连上的话服务会自己退出
        if (repo.prefs.settings.value.batteryNotification) PodsService.start(context) {}
    }

    /** 耳机断开后常驻通知的服务会马上退出，靠这条广播撑到位置记完 */
    private fun onDisconnected(context: Context, intent: Intent) {
        // 没开「记住上次使用的位置」时什么都不做，不为了这条广播把整套连接逻辑建起来
        if (!Prefs(context).settings.value.recordPlace) return
        if (intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO) == BluetoothDevice.TRANSPORT_LE) return
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val job = context.repo.onDeviceDisconnected(device) ?: return
        val pending = goAsync()
        job.invokeOnCompletion { pending.finish() }
    }
}
