package com.yin.podsdroid.ui

import com.yin.podsdroid.R
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Text
import android.Manifest
import android.app.Activity
import androidx.activity.result.IntentSenderRequest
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
import com.yin.podsdroid.notify.AutoWake
import com.yin.podsdroid.notify.Notifications
import com.yin.podsdroid.repo
import com.yin.podsdroid.notify.ConnectPopup

/** 「弹窗与通知」：常驻电量、低电量提醒、连接提示、桌面小组件，以及让 App 不被系统清理的几个设置 */
@Composable
fun ColumnScope.BackgroundContent(state: UiState, actions: PodsActions, onWidgets: () -> Unit) {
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
    // 「关联启动」：登记的是当前这副耳机。手机没有这项功能或还没配对耳机时不显示
    val wakeTarget = remember(tick) { if (AutoWake.supported(ctx)) ctx.repo.wakeTarget() else null }
    val wakeOn = remember(tick, wakeTarget) { AutoWake.isOn(ctx, wakeTarget) }
    val confirmWake = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && wakeTarget != null && AutoWake.observe(ctx, wakeTarget)) ctx.repo.autoWakeChanged(true)
        tick++
    }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // 用户选过"不再询问"时系统不会再弹框，直接带去设置页
        if (!granted) KeepAlive.openNotificationSettings(ctx)
        tick++
    }

    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(buildList {
            if (!canNotify) add { LinkRow(stringResource(R.string.notif_permission), stringResource(R.string.turn_on)) { askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) } }
            add { ToggleRow(stringResource(R.string.battery_in_notif), state.settings.batteryNotification, onChange = actions.batteryNotification) }
            add {
                ToggleRow(
                    stringResource(R.string.low_battery_alerts), state.settings.lowBatteryAlert,
                    note = stringResource(R.string.low_battery_note),
                    onChange = actions.lowBattery,
                )
            }
            add { ToggleRow(stringResource(R.string.popup_on_connect), state.settings.connectPopup, onChange = actions.connectPopup) }
            add { LinkRow(stringResource(R.string.overlay_permission), if (overlay) stringResource(R.string.allowed) else stringResource(R.string.turn_on)) { KeepAlive.openOverlaySettings(ctx) } }
            if (overlay) add { LinkRow(stringResource(R.string.preview_popup)) { ConnectPopup.show(ctx) {} } }
        })
    }
    Panel(Modifier.padding(horizontal = Ds.Margin).padding(top = Ds.s3)) {
        LinkRow(stringResource(R.string.page_widgets), onClick = onWidgets)
    }
    Caption(stringResource(R.string.caption_keep_alive))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(buildList<@Composable () -> Unit> {
            // 自启动和「关联启动」解决的是同一件事（耳机连上时把 App 叫起来），两个都开也不冲突。
            // 自启动是常规办法；关联启动是增强项，划掉 App 后也能叫起来，只在小米 14 上验证过。
            // 省电策略和应用锁定管的是叫起来之后不被清理
            add {
                LinkRow(stringResource(R.string.auto_start), when (autoStart) { true -> stringResource(R.string.allowed); false -> stringResource(R.string.turn_on); null -> stringResource(R.string.go_settings) }) { KeepAlive.openAutoStart(ctx) }
            }
            if (wakeTarget != null) add {
                ToggleRow(stringResource(R.string.auto_wake), wakeOn, note = stringResource(R.string.auto_wake_note)) { on ->
                    if (on) {
                        // 系统会弹出确认框，用户点了允许才算开
                        AutoWake.request(ctx, wakeTarget, confirm = { confirmWake.launch(IntentSenderRequest.Builder(it).build()) }, failed = { tick++ })
                    } else {
                        AutoWake.turnOff(ctx, wakeTarget)
                        ctx.repo.autoWakeChanged(false)
                        tick++
                    }
                }
            }
            add {
                LinkRow(if (KeepAlive.isXiaomi) stringResource(R.string.battery_saver) else stringResource(R.string.battery_optimization), if (batteryOk) stringResource(R.string.unrestricted) else stringResource(R.string.go_settings)) { KeepAlive.openBattery(ctx) }
            }
            // 最近任务里的锁定只能手动操作，App 既不能代劳也读不到状态，所以这一行只教怎么做。
            // 在最近任务中隐藏后就没有卡片可锁了，这一行也不显示
            if (!state.settings.hideRecents) add { LinkRow(stringResource(R.string.app_lock), stringResource(R.string.how_to)) { showLock = true } }
            add { ToggleRow(stringResource(R.string.hide_recents), state.settings.hideRecents, onChange = actions.hideRecents) }
        })
    }
    if (showLock) {
        PodsDialog(title = stringResource(R.string.lock_title), confirm = stringResource(R.string.got_it), onDismiss = { showLock = false }, onConfirm = { showLock = false }) {
            Text(
                (if (KeepAlive.isXiaomi) stringResource(R.string.lock_steps_xiaomi)
                else stringResource(R.string.lock_steps)),
                style = Ds.Body, color = LocalPalette.current.ink2,
            )
        }
    }
}
