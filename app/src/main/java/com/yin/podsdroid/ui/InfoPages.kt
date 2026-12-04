package com.yin.podsdroid.ui

import com.yin.podsdroid.UiState
import com.yin.podsdroid.R
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Image
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.yin.podsdroid.update.AppUpdate
import kotlinx.coroutines.launch

/** App 自己的版本号，如 0.4.0 */
@Composable
fun appVersion(): String {
    val ctx = LocalContext.current
    return remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
}

// ───────────────────────── 其他 ─────────────────────────

/** 「其他」：常见问题、当前版本（连点五次开关调试模式）、检查更新、更新日志、项目主页 */
@Composable
fun ColumnScope.VersionContent(state: UiState, actions: PodsActions, onFaq: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val version = appVersion()
    val debug = state.settings.debug
    val result = state.appUpdate
    var taps by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableLongStateOf(0L) }

    fun open(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Toast.makeText(ctx, "没有找到可以打开链接的浏览器", Toast.LENGTH_SHORT).show() }
    }

    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) { LinkRow("常见问题", onClick = onFaq) }
    Spacer(Modifier.height(Ds.s3))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf(
            {
                BaseRow("当前版本", onClick = {
                    val now = SystemClock.uptimeMillis()
                    taps = if (now - lastTap < 600) taps + 1 else 1
                    lastTap = now
                    if (taps >= 5) {
                        taps = 0
                        actions.debug(!debug)
                        Toast.makeText(ctx, if (debug) "已关闭调试模式" else "已打开调试模式", Toast.LENGTH_SHORT).show()
                    }
                }) { Text(version, style = Ds.Body, color = p.ink2) }
            },
            {
                LinkRow(
                    "检查更新",
                    value = when {
                        state.checkingUpdate -> "正在检查…"
                        else -> when (result) {
                            is AppUpdate.Result.UpToDate -> "已是最新版本"
                            is AppUpdate.Result.Available -> "发现新版本 ${result.version}"
                            AppUpdate.Result.NoRelease -> "暂无已发布的版本"
                            is AppUpdate.Result.Failed -> "检查失败"
                            null -> null
                        }
                    },
                    onClick = actions.checkUpdate,
                )
            },
            // 更新日志就是 GitHub 上各个 Release 的说明，不在 App 里另写一份
            { LinkRow("更新日志") { open(AppUpdate.RELEASES_URL) } },
            { LinkRow("项目主页") { open("https://github.com/${AppUpdate.REPO}") } },
        ))
    }
    when (result) {
        is AppUpdate.Result.Available -> {
            Spacer(Modifier.height(Ds.s4))
            Panel(Modifier.padding(horizontal = Ds.Margin)) {
                Column(Modifier.padding(Ds.s5)) {
                    Text("新版本 ${result.version}", style = Ds.Title, color = p.ink)
                    if (result.notes.isNotEmpty()) {
                        Spacer(Modifier.height(Ds.s2))
                        Text(result.notes.lines().take(12).joinToString("\n"), style = Ds.Body, color = p.ink2)
                    }
                    Spacer(Modifier.height(Ds.s5))
                    PrimaryButton("下载安装包") { open(result.downloadUrl) }
                }
            }
            Hint("会用浏览器下载，下载完成后点开安装包即可覆盖安装，设置不会丢。")
        }
        is AppUpdate.Result.Failed -> Hint(result.reason)
        else -> {}
    }
    ResetSection(actions.reset)
}

// 接在「其他」页最下面
@Composable
private fun ResetSection(onReset: () -> Unit) {
    val p = LocalPalette.current
    var asking by remember { mutableStateOf(false) }
    if (asking) {
        PodsDialog(
            title = "恢复初始状态？",
            confirm = "恢复",
            danger = true,
            onDismiss = { asking = false },
            onConfirm = { asking = false; onReset() },
        ) {
            Text(
                "AirPords 的全部设置和已经给的权限都会清空，然后 App 会关闭，再打开时和刚安装时一样。耳机本身的设置、手机里的蓝牙配对不受影响。",
                style = Ds.Body, color = p.ink2,
            )
        }
    }
    Spacer(Modifier.height(Ds.s6))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf { BaseRow("恢复初始状态", onClick = { asking = true }, titleColor = p.danger) {} })
    }
}

// ───────────────────────── 常见问题 ─────────────────────────

private val faq = listOf(
    "支持哪些手机？" to
        "需要 Android 17 或更高版本。更早的系统不允许普通 App 连接 AirPods 的控制通道，App 能打开，但会一直连不上。",
    "为什么一直显示「未连接」？" to
        "先在系统的蓝牙设置里配对并连上耳机，然后打开充电盒盖或戴上耳机，回到主页下拉刷新。\n" +
        "如果耳机正在给 iPhone、iPad 或 Mac 用，它可能连在那边：在手机的蓝牙列表里点一下耳机，把它切回来。",
    "为什么戴上耳机不会自动连手机？" to
        "如果耳机也在 Mac、iPhone 或 iPad 上用过，戴上时多半是被附近的 Apple 设备先接走了，手机这边就连不上。\n" +
        "在主页点「立即连接」，或在手机的蓝牙列表里点一下耳机，可以把它拉回手机。\n" +
        "想让它每次都回手机，只能在那台 Apple 设备的蓝牙设置里忽略这副耳机，或者用手机时关掉那台设备的蓝牙。",
    "为什么充电盒电量显示「—」？" to
        "充电盒自己不连手机，电量是耳机代报的：盒盖打开，并且至少有一只耳机在盒里时才有。两只都戴着时显示「—」是正常的。",
    "为什么戴上耳机没有弹窗？" to
        "弹窗要显示在别的 App 上面，需要在「弹窗与通知」里开启悬浮窗权限和自启动。\n" +
        "AirPords 正开着时不弹；锁屏或息屏时改用通知提示。",
    "为什么通知栏的电量不见了？" to
        "多半是系统把 AirPords 清理掉了。在「弹窗与通知」里允许自启动、不限制电池用量（小米上叫省电策略），并在最近任务里锁定 AirPords。",
    "手机提示有未知的 AirPods 跟着我，怎么办？" to
        "耳机绑定过 Apple 账户后会加入「查找」网络，离开你的 Apple 设备时会定期发信号，安卓会把它当成陌生追踪器。\n" +
        "这是你自己的耳机，在那条提醒里选择忽略即可。蓝牙列表里名字后面的「- Find My」也是这个原因。",
    "为什么没有空间音频？" to
        "空间音频和头部追踪是由播放设备计算的，耳机里没有对应的开关，安卓上用不了。",
    "能给耳机更新固件吗？" to
        "不能，固件只能由 Apple 设备更新。把耳机放进充电盒并接上电源，放在联网的 iPhone、iPad 或 Mac 旁边，过一段时间会自动更新。",
    "为什么有的开关我这里没有？" to
        "只显示你这副耳机支持的设置。型号或固件版本不同，能调的项目也不同。",
)

@Composable
fun ColumnScope.FaqContent() {
    val p = LocalPalette.current
    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(faq.map { (q, a) ->
            {
                Column(Modifier.padding(horizontal = Ds.s5, vertical = Ds.s4)) {
                    Text(q, style = Ds.Title, color = p.ink)
                    Spacer(Modifier.height(Ds.s2))
                    Text(a, style = Ds.Body, color = p.ink2)
                }
            }
        })
    }
}

// ───────────────────────── 支持作者 ─────────────────────────

@Composable
fun ColumnScope.SupportContent() {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val repoUrl = "https://github.com/${AppUpdate.REPO}"
    Spacer(Modifier.height(Ds.s4))
    Text(
        "AirPords 免费、开源，没有广告。\n觉得好用的话，去 GitHub 点个 Star，或者请作者喝杯咖啡。",
        modifier = Modifier.fillMaxWidth().padding(horizontal = Ds.Margin + Ds.s3),
        style = Ds.Body, color = p.ink2, textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(Ds.s5))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf {
            LinkRow("去 GitHub 点个 Star", AppUpdate.REPO) {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Toast.makeText(ctx, "没有找到可以打开链接的浏览器", Toast.LENGTH_SHORT).show() }
            }
        })
    }
    Caption("微信赞赏")
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        // 赞赏码本身是白底的，深色模式下也保持白底才扫得出来
        Image(
            painterResource(R.drawable.reward_code), "微信赞赏码",
            Modifier.fillMaxWidth().padding(Ds.s2).clip(Ds.InnerShape).aspectRatio(1f),
        )
    }
    Hint("截图后用微信「扫一扫」从相册里选这张图。")
}
