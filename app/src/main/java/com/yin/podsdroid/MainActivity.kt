package com.yin.podsdroid

import android.Manifest
import android.app.ActivityManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.notify.Notifications
import com.yin.podsdroid.ui.PodsActions
import com.yin.podsdroid.ui.PodsScreen
import com.yin.podsdroid.ui.PodsTheme

class MainActivity : ComponentActivity() {
    private val permissions = arrayOf(
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN,
        // HyperOS 等系统会把 AirPods 电量广播只给有定位权限的 App；精确和大致位置要一起申请
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    /** 只有"附近的设备"是必需的；扫描和位置只影响盒盖打开时的电量广播，不给也能用 */
    private fun hasPermissions() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private var granted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        granted = hasPermissions()
        val repo = repo
        val actions = PodsActions(
            reconnect = repo::connect,
            listeningMode = repo::setListeningMode,
            modeShown = repo::onModeShown,
            ignoredModeTap = repo::onIgnoredModeTap,
            control = repo::setControl,
            eq = repo::setEq,
            rename = repo::rename,
            find = { on -> if (on) repo.startFinding() else { repo.stopFinding(); true } },
            prepareCase = repo::prepareCaseRing,
            ringCase = { on -> if (on) repo.startCaseRing() else repo.stopCaseRing() },
            recordPlace = repo::setRecordPlace,
            resolvePlaceName = repo::resolvePlaceName,
            clearLogs = repo::clearLogs,
            feedbackSnapshot = repo::feedbackSnapshot,
            batteryNotification = repo::setBatteryNotification,
            connectPopup = repo::setConnectPopup,
            lowBattery = repo::setLowBatteryAlert,
            debug = repo::setDebug,
            hideRecents = { on -> repo.setHideRecents(on); applyHideRecents(on) },
            smartScan = repo::setSmartScan,
            batteryTime = repo::setBatteryTime,
            homeLayout = repo::setHomeLayout,
            homeItemVisible = repo::setHomeItemVisible,
            moveHomeItem = repo::moveHomeItem,
            resetHomeItems = repo::resetHomeItems,
            themeMode = repo::setThemeMode,
            headGestures = repo::setHeadGestures,
            practiceHead = repo::practiceHead,
            headLearned = repo::headLearned,
            dismissLimited = repo.prefs::dismissLimitedHint,
            takeSupportInvite = { repo.prefs.takeSupportInvite() },
            checkUpdate = { repo.checkAppUpdate() },
            usageAnalysis = repo::setUsageAnalysis,
            monitorPosture = repo::setPosture,
            calibratePosture = repo::calibratePosture,
            clearUsage = { repo.clearUsage() },
            reset = repo::resetApp,
        )
        setContent {
            val state by repo.state.collectAsStateWithLifecycle()
            val themeMode = state.settings.themeMode
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            PodsTheme(themeMode = themeMode) {
                val launcher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    granted = hasPermissions()
                    repo.diagnostics.record(Event.BT_PERMISSION_RESULT, if (granted) 1 else 0)
                }
                // 通知权限是可选的：不给也能用，只是没有常驻电量和连接提示
                val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
                    repo.diagnostics.record(Event.NOTIFICATION_PERMISSION_RESULT, if (allowed) 1 else 0)
                }

                LaunchedEffect(granted) {
                    if (granted) {
                        repo.start()
                        if (Build.VERSION.SDK_INT >= 33 && !Notifications.canPost(this@MainActivity)) {
                            notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }

                PodsScreen(state, repo.logs, repo.headLive, actions, granted, repo.usage, repo.posture) {
                    repo.diagnostics.record(Event.BT_PERMISSION_REQUEST)
                    launcher.launch(permissions)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // 用户可能刚从系统设置里改了权限回来
        granted = hasPermissions()
        repo.onUiVisible()
        applyHideRecents(repo.prefs.settings.value.hideRecents)
    }

    /** 设置这个 App 的任务在最近任务里显示还是隐藏；立即生效 */
    private fun applyHideRecents(hide: Boolean) {
        runCatching { getSystemService(ActivityManager::class.java).appTasks.forEach { it.setExcludeFromRecents(hide) } }
    }

    override fun onStop() {
        repo.uiVisible = false
        super.onStop()
    }
}
