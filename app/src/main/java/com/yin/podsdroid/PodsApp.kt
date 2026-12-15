package com.yin.podsdroid

import android.app.Application
import android.content.res.Configuration
import com.yin.podsdroid.notify.Notifications
import com.yin.podsdroid.widget.BatteryWidget
import org.lsposed.hiddenapibypass.HiddenApiBypass

class PodsApp : Application() {
    /** 整个进程共用一份：界面、前台服务、蓝牙广播都从这里读状态、发命令 */
    private val repoHolder = lazy { PodsRepository(this) }
    val repo: PodsRepository by repoHolder

    /** 已经建好的那份；桌面小组件刷新时用，不为了画小组件专门建一份 */
    val repoIfCreated: PodsRepository? get() = if (repoHolder.isInitialized()) repo else null

    override fun onCreate() {
        super.onCreate()
        runCatching { HiddenApiBypass.addHiddenApiExemptions("L") }
        Notifications.ensureChannels(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 换了语言：小组件上的字是 App 这边填进去的，不重画的话要等电量变了才跟着换
        BatteryWidget.refreshAll(this)
    }
}

val android.content.Context.repo: PodsRepository get() = (applicationContext as PodsApp).repo
