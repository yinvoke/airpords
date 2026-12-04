package com.yin.podsdroid.notify

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import com.yin.podsdroid.repo

/**
 * 写在清单里的广播接收器：有蓝牙设备连上手机时系统会叫醒 App（需要用户允许自启动）。
 * 是 AirPods 的话就去连控制通道，后面的通知、弹窗都由 PodsRepository 触发。
 */
class BluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val repo = context.repo
        if (!repo.onDeviceConnected(device)) return
        // 系统只在收到这条广播后的一小段时间内允许从后台启动前台服务，所以不等控制通道连上就先启动；
        // 最后没连上的话服务会自己退出
        if (repo.prefs.settings.value.batteryNotification) PodsService.start(context) {}
    }
}
