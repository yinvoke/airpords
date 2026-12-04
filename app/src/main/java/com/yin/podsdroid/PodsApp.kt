package com.yin.podsdroid

import android.app.Application
import com.yin.podsdroid.notify.Notifications
import org.lsposed.hiddenapibypass.HiddenApiBypass

class PodsApp : Application() {
    /** 整个进程共用一份：界面、前台服务、蓝牙广播都从这里读状态、发命令 */
    val repo: PodsRepository by lazy { PodsRepository(this) }

    override fun onCreate() {
        super.onCreate()
        runCatching { HiddenApiBypass.addHiddenApiExemptions("L") }
        Notifications.ensureChannels(this)
    }
}

val android.content.Context.repo: PodsRepository get() = (applicationContext as PodsApp).repo
