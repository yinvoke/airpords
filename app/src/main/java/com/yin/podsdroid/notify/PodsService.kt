package com.yin.podsdroid.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.levels
import com.yin.podsdroid.deviceName
import com.yin.podsdroid.repo
import com.yin.podsdroid.feedback.Diagnostics.Event
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 前台服务：耳机连着的时候在通知栏常驻显示电量，同时让进程留在后台维持连接。
 * 耳机断开一会儿后自己退出，通知跟着消失。
 */
class PodsService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = repo
        try {
            ServiceCompat.startForeground(
                this, Notifications.ID_STATUS, Notifications.status(this, repo.state.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } catch (e: Exception) {
            // 没有蓝牙权限，或者系统不允许此刻从后台启动
            repo.diagnostics.record(Event.SERVICE_BLOCKED)
            stopSelf()
            return START_NOT_STICKY
        }
        if (watching == null) repo.diagnostics.record(Event.SERVICE_STARTED)
        repo.start()
        if (watching == null) watching = scope.launch {
            launch {
                // 只在显示内容变化时刷新通知。
                // 耳机断开后通知还会留一小会儿（见下面的 LINGER_MS），这期间电量已经清空了：
                // 不刷新，让通知停在断开前的样子，否则会变成"正在读取电量…"，看起来像还在不停地读
                repo.state
                    .filter { it.limited || it.aap.connection.let { c -> c is AapConnection.Connected || c is AapConnection.Connecting } }
                    .distinctUntilChangedBy { listOf(it.deviceName, it.levels(), it.aap.displayMode, it.limited || it.aap.connection is AapConnection.Connected) }
                    .collect { Notifications.updateStatus(this@PodsService, it) }
            }
            launch {
                repo.state.map { s ->
                    val c = s.aap.connection
                    // 兼容模式下有电量才留着通知，没读数时常驻一条空通知没有意义
                    s.settings.batteryNotification &&
                        (c is AapConnection.Connected || c is AapConnection.Connecting || (s.limited && s.levels().any))
                }.distinctUntilChanged().collectLatest { keep ->
                    if (!keep) {
                        // 控制通道断了但耳机还连着手机（切换设备、重新握手）：等一会儿，不要让通知闪一下。
                        if (repo.state.value.settings.batteryNotification) {
                            var waited = 0L
                            while (waited < LINGER_MS && repo.isHeadsetLinked()) {
                                delay(LINGER_POLL_MS)
                                waited += LINGER_POLL_MS
                            }
                            // 后台提前退出会让系统立即限制定位频率。只等断开定位剩余的时间，最多 8 秒。
                            repo.awaitDisconnectPlace()
                        }
                        stopSelf()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        repo.diagnostics.record(Event.SERVICE_STOPPED)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val LINGER_MS = 15_000L
        private const val LINGER_POLL_MS = 500L

        fun start(context: Context, log: (String) -> Unit) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, PodsService::class.java)) }
                .onFailure {
                    context.repo.diagnostics.record(Event.SERVICE_START_FAILED)
                    log("启动常驻通知失败: $it")
                }
        }
    }
}
