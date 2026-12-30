package com.yin.podsdroid.notify

import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.ListeningMode
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.yin.podsdroid.MainActivity
import com.yin.podsdroid.PostureStats
import com.yin.podsdroid.R
import com.yin.podsdroid.UiState
import com.yin.podsdroid.deviceName
import com.yin.podsdroid.levels
import com.yin.podsdroid.react.PostureDetector
import com.yin.podsdroid.text
import com.yin.podsdroid.ui.labelRes

object Notifications {
    const val ID_STATUS = 1
    const val ID_CONNECTED = 2
    const val ID_LOW_BATTERY = 3
    private const val ID_POSTURE = 4
    private const val CH_POSTURE = "posture"
    private const val CH_STATUS = "status"
    private const val CH_CONNECTED = "connected"
    private const val CH_LOW_BATTERY = "low_battery"

    /** "已连接"提示自动消失的时间 */
    private const val POPUP_SECONDS = 6

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_POSTURE, context.getString(R.string.posture_reminders), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_STATUS, context.getString(R.string.ch_status), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.ch_status_desc)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_CONNECTED, context.getString(R.string.ch_connected), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.ch_connected_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            // 不出声：耳机电量低时自己会响，手机再响一声也是从耳机里出来
            NotificationChannel(CH_LOW_BATTERY, context.getString(R.string.low_battery_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.ch_low_desc)
                setSound(null, null)
                setShowBadge(false)
            },
        )
    }

    /** 通知权限是 Android 13 才有的；更早的版本只看通知总开关 */
    fun canPost(context: Context): Boolean {
        val permitted = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permitted && context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** 状态栏小图标：Pro 型号用带耳塞的那个 */
    private fun smallIcon(state: UiState) =
        if (AirPodsModels.isPro(state.aap.info?.modelNumber)) R.drawable.ic_stat_pods_pro else R.drawable.ic_stat_pods

    /** 常驻通知的内容：电量，耳机报了模式时接在末尾，例如"左 96% · 右 95% · 降噪" */
    private fun statusText(context: Context, state: UiState): String {
        val levels = state.levels()
        val battery = levels.text(context)
        // 电量还没读到时只显示"正在读取电量…"，后面不接模式
        val mode = state.aap.displayMode?.takeIf { levels.any } ?: return battery
        // 「关闭」单独接在电量后面看不出关的是什么，换成说全的那条
        val label = if (mode == ListeningMode.OFF) R.string.notif_mode_off else mode.labelRes
        return "$battery · ${context.getString(label)}"
    }

    /** 常驻通知：标题是耳机名，内容是电量和当前模式 */
    fun status(context: Context, state: UiState): Notification =
        NotificationCompat.Builder(context, CH_STATUS)
            .setSmallIcon(smallIcon(state))
            .setContentTitle(state.deviceName)
            .setContentText(statusText(context, state))
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    fun updateStatus(context: Context, state: UiState) {
        if (!canPost(context)) return
        context.getSystemService(NotificationManager::class.java).notify(ID_STATUS, status(context, state))
    }

    /**
     * 耳机连上时的横幅通知，几秒后自动消失。只在弹窗卡片显示不了（没有悬浮窗权限）时用。
     * @return 通知有没有发出去
     */
    fun showConnected(context: Context, state: UiState, log: (String) -> Unit): Boolean {
        if (!canPost(context)) {
            log("没有通知权限，不弹连接提示")
            return false
        }
        val levels = state.levels()
        val builder = NotificationCompat.Builder(context, CH_CONNECTED)
            .setSmallIcon(smallIcon(state))
            .setContentTitle(context.getString(R.string.notif_connected, state.deviceName))
            .setContentText(levels.text(context))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setTimeoutAfter(POPUP_SECONDS * 1000L)

        val notification = builder.build()
        context.getSystemService(NotificationManager::class.java).notify(ID_CONNECTED, notification)
        return true
    }

    /**
     * 低电量提醒，留在通知栏里直到用户划掉、电量恢复或耳机断开。
     * @param parts 电量低的那几项，例如"左耳 9% · 右耳 10%"
     */
    fun showLowBattery(context: Context, state: UiState, parts: String, log: (String) -> Unit): Boolean {
        if (!canPost(context)) {
            log("没有通知权限，不发低电量提醒")
            return false
        }
        val notification = NotificationCompat.Builder(context, CH_LOW_BATTERY)
            .setSmallIcon(smallIcon(state))
            .setContentTitle(context.getString(R.string.notif_low_title, state.deviceName))
            .setContentText(context.getString(R.string.notif_low_text, parts))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ID_LOW_BATTERY, notification)
        return true
    }

    fun canRemindPosture(context: Context) = canPost(context) &&
        context.getSystemService(NotificationManager::class.java).getNotificationChannel(CH_POSTURE)?.importance != NotificationManager.IMPORTANCE_NONE

    fun showPosture(context: Context, state: UiState, delta: PostureStats) {
        if (!canRemindPosture(context)) return
        val message = when {
            delta.longDown > 0 && delta.longTilt > 0 -> R.string.posture_alert_both
            delta.longDown > 0 -> R.string.posture_alert_down
            else -> R.string.posture_alert_tilt
        }
        val notification = NotificationCompat.Builder(context, CH_POSTURE)
            .setSmallIcon(smallIcon(state))
            .setContentTitle(context.getString(R.string.posture_reminders))
            .setContentText(context.getString(message, PostureDetector.MINUTES))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .setTimeoutAfter(60_000L)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(ID_POSTURE, notification)
    }

    fun cancelPosture(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID_POSTURE)
    }

    fun cancelLowBattery(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID_LOW_BATTERY)
    }

    fun cancelConnected(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID_CONNECTED)
    }
}
