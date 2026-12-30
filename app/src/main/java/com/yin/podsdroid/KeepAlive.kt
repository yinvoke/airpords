package com.yin.podsdroid

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

/** 让 App 不被系统清理要用到的几个设置入口。各家系统的页面不一样，打不开就退回应用详情页 */
object KeepAlive {
    val isXiaomi: Boolean
        get() = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** 小米上能读到自启动开关；其他系统读不到，返回 null */
    fun isAutoStartAllowed(context: Context): Boolean? = miuiOpAllowed(context, OP_AUTO_START)

    /**
     * 小米的「桌面快捷方式」权限，默认关着。App 里直接添加桌面小组件也算在它头上：
     * 没开时桌面的添加确认页一打开就自己关掉，什么提示都没有。其他系统返回 null
     */
    fun isShortcutAllowed(context: Context): Boolean? = miuiOpAllowed(context, OP_INSTALL_SHORTCUT)

    /**
     * 「小米快连」开着没有。开着时短时间内反复开合充电盒，耳机不会主动连手机。
     * 只用来写进反馈；其他系统、或系统不让读时返回 null
     */
    fun isFastConnectOn(context: Context): Boolean? {
        if (!isXiaomi) return null
        return when (Settings.Global.getInt(context.contentResolver, "is_fastconnect_scan_enable", -1)) {
            0 -> false
            1 -> true
            else -> null
        }
    }

    private fun miuiOpAllowed(context: Context, op: Int): Boolean? {
        if (!isXiaomi) return null
        return runCatching {
            val ops = context.getSystemService(AppOpsManager::class.java)
            val check = AppOpsManager::class.java.getMethod(
                "checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
            )
            check.invoke(ops, op, Process.myUid(), context.packageName) as Int == AppOpsManager.MODE_ALLOWED
        }.getOrNull()
    }

    /** 系统里这个 App 的设置页，权限也在里面改 */
    fun openAppDetails(context: Context) = open(context, appDetails(context))

    private fun appDetails(context: Context) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    private fun open(context: Context, vararg intents: Intent) {
        for (i in intents) {
            val ok = runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (ok) return
        }
    }

    private fun component(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))

    /** 自启动管理 */
    fun openAutoStart(context: Context) {
        val vendor = when (Build.MANUFACTURER.lowercase()) {
            "xiaomi", "redmi", "poco" -> listOf(
                component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            )
            "huawei", "honor" -> listOf(
                component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                component("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            )
            "oppo", "realme", "oneplus" -> listOf(
                component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                component("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"),
            )
            "vivo" -> listOf(
                component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            )
            else -> emptyList()
        }
        open(context, *vendor.toTypedArray(), appDetails(context))
    }

    /** 省电策略 / 电池优化 */
    @SuppressLint("BatteryLife")
    fun openBattery(context: Context) {
        val xiaomi = component("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
            .putExtra("package_name", context.packageName)
            .putExtra("package_label", context.applicationInfo.loadLabel(context.packageManager).toString())
        val system = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        if (isXiaomi) open(context, xiaomi, system, appDetails(context)) else open(context, system, appDetails(context))
    }

    /** 「显示在其他应用上层」：连接弹窗要用 */
    fun openOverlaySettings(context: Context) {
        open(
            context,
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
            appDetails(context),
        )
    }

    /** 这个 App 的通知设置 */
    fun openNotificationSettings(context: Context) {
        open(
            context,
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            appDetails(context),
        )
    }

    /** 小米的应用权限页（「其他权限」那一页），打不开就退回应用详情页 */
    fun openAppPermissions(context: Context) {
        val xiaomi = Intent("miui.intent.action.APP_PERM_EDITOR")
            .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            .putExtra("extra_pkgname", context.packageName)
        if (isXiaomi) open(context, xiaomi, appDetails(context)) else open(context, appDetails(context))
    }

    /** MIUI / HyperOS 的私有 AppOps 编号：自启动、桌面快捷方式 */
    private const val OP_AUTO_START = 10008
    private const val OP_INSTALL_SHORTCUT = 10017
}
