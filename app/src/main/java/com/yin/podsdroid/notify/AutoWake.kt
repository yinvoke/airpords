package com.yin.podsdroid.notify

import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.yin.podsdroid.repo

/**
 * 把耳机登记成系统的「伴生设备」。登记后耳机一连上手机，系统就在后台绑定 [PresenceService] 把 App 叫醒：
 * 不需要自启动权限，App 被从最近任务划掉（小米上等于强行停止，连接广播从此收不到）后也照样生效。
 * 只叫醒进程，不打开界面。
 *
 * 这里只用 Android 12 就有的旧接口，免得在老系统上加载到不存在的类。Android 17 上实测旧回调仍会送达。
 */
@Suppress("DEPRECATION")
object AutoWake {
    fun supported(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)

    private fun manager(context: Context) = context.getSystemService(CompanionDeviceManager::class.java)

    /** 这副耳机登记过没有 */
    fun isOn(context: Context, address: String?): Boolean = address != null && supported(context) &&
        runCatching { manager(context).associations.any { it.equals(address, ignoreCase = true) } }.getOrDefault(false)

    /**
     * 请系统弹出确认框，用户点了允许之后再调 [observe]。
     * 必须按地址指定单个设备：这样系统直接从已配对列表里找，不要求耳机进入配对模式；否则它会去扫描，连着的耳机扫不到。
     */
    fun request(context: Context, address: String, confirm: (IntentSender) -> Unit, failed: () -> Unit) {
        runCatching {
            val request = AssociationRequest.Builder()
                .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(address).build())
                .setSingleDevice(true)
                .build()
            manager(context).associate(request, object : CompanionDeviceManager.Callback() {
                // Android 13 起系统调这个；更早的系统调 onDeviceFound
                override fun onAssociationPending(sender: IntentSender) = confirm(sender)
                @Deprecated("Android 12") override fun onDeviceFound(sender: IntentSender) = confirm(sender)
                override fun onFailure(error: CharSequence?) = failed()
            }, null)
        }.onFailure { failed() }
    }

    /** 开始让系统盯着这副耳机。系统会记住，重启手机后不用再调 */
    fun observe(context: Context, address: String): Boolean =
        runCatching { manager(context).startObservingDevicePresence(address) }.isSuccess

    fun turnOff(context: Context, address: String) {
        runCatching { manager(context).stopObservingDevicePresence(address) }
        runCatching { manager(context).disassociate(address) }
    }
}

/** 系统在登记过的耳机连上手机时绑定这个服务（见 [AutoWake]）。只在后台把连接流程跑起来，不打开界面 */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class PresenceService : CompanionDeviceService() {
    private val serviceScope = MainScope()
    private var appeared = false

    override fun onCreate() {
        super.onCreate()
        // 耳机还连着时进程被杀，系统约 10 秒后会重新绑定，但不会再报一次「出现」。
        // 新连接的「出现」紧跟着绑定就到；等一小会儿没等到，说明是重新绑定，自己看一眼耳机还在不在
        serviceScope.launch {
            delay(REBIND_CHECK_MS)
            if (appeared) return@launch
            // 等设备选择时可能已收到「出现」，避免重复拉服务。
            if (repo.onCompanionRebound() && !appeared) startBatteryService()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onDeviceAppeared(address: String) {
        appeared = true
        if (repo.onCompanionAppeared(address)) startBatteryService()
    }

    override fun onDeviceDisappeared(address: String) = Unit

    private fun startBatteryService() {
        if (repo.prefs.settings.value.batteryNotification) PodsService.start(this) {}
    }

    private companion object {
        const val REBIND_CHECK_MS = 1500L
    }
}
