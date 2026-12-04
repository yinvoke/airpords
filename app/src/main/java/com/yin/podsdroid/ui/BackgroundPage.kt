package com.yin.podsdroid.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Text
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.yin.podsdroid.KeepAlive
import com.yin.podsdroid.UiState
import com.yin.podsdroid.notify.Notifications
import com.yin.podsdroid.notify.ConnectPopup

/** 「弹窗与通知」：常驻电量、低电量提醒、连接提示，以及让 App 不被系统清理的几个设置 */
@Composable
fun ColumnScope.BackgroundContent(state: UiState, actions: PodsActions) {
    val ctx = LocalContext.current
    // 从系统设置页回来后重新读一遍各项状态
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose {}
    }
    val canNotify = remember(tick) { Notifications.canPost(ctx) }
    val batteryOk = remember(tick) { KeepAlive.isIgnoringBatteryOptimizations(ctx) }
    val autoStart = remember(tick) { KeepAlive.isAutoStartAllowed(ctx) }
    val overlay = remember(tick) { ConnectPopup.canShow(ctx) }
    var showLock by remember { mutableStateOf(false) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // 用户选过"不再询问"时系统不会再弹框，直接带去设置页
        if (!granted) KeepAlive.openNotificationSettings(ctx)
        tick++
    }

    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(buildList {
            if (!canNotify) add { LinkRow("通知权限", "去开启") { askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) } }
            add { ToggleRow("通知栏显示电量", state.settings.batteryNotification, onChange = actions.batteryNotification) }
            add {
                ToggleRow(
                    "低电量提醒", state.settings.lowBatteryAlert,
                    note = "耳机或充电盒电量降到 10% 和 5% 时提醒充电",
                    onChange = actions.lowBattery,
                )
            }
            add { ToggleRow("连接时弹窗", state.settings.connectPopup, onChange = actions.connectPopup) }
            add { LinkRow("悬浮窗权限", if (overlay) "已允许" else "去开启") { KeepAlive.openOverlaySettings(ctx) } }
            if (overlay) add { LinkRow("预览弹窗") { ConnectPopup.show(ctx) {} } }
        })
    }
    Caption("保持后台运行")
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf<@Composable () -> Unit>(
            {
                LinkRow("自启动", when (autoStart) { true -> "已允许"; false -> "去开启"; null -> "去设置" }) { KeepAlive.openAutoStart(ctx) }
            },
            {
                LinkRow(if (KeepAlive.isXiaomi) "省电策略" else "电池优化", if (batteryOk) "无限制" else "去设置") { KeepAlive.openBattery(ctx) }
            },
        ) + buildList<@Composable () -> Unit> {
            // 最近任务里的锁定只能手动操作，App 既不能代劳也读不到状态，所以这一行只教怎么做。
            // 在最近任务中隐藏后就没有卡片可锁了，这一行也不显示
            if (!state.settings.hideRecents) add { LinkRow("应用锁定", "查看方法") { showLock = true } }
            add { ToggleRow("在最近任务中隐藏", state.settings.hideRecents, onChange = actions.hideRecents) }
        })
    }
    if (showLock) {
        PodsDialog(title = "在最近任务里锁定", confirm = "知道了", onDismiss = { showLock = false }, onConfirm = { showLock = false }) {
            Text(
                (if (KeepAlive.isXiaomi) "1. 从屏幕底部上滑并停住，打开最近任务\n2. 长按 AirPords 的卡片\n3. 点锁形图标，卡片上出现小锁就好了"
                else "1. 打开最近任务\n2. 长按 AirPords 的卡片，或点卡片上方的图标\n3. 选择「锁定」"),
                style = Ds.Body, color = LocalPalette.current.ink2,
            )
        }
    }
}
