package com.yin.podsdroid.ui

import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.compose.ui.res.stringResource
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

/** 「其他」：常见问题、问题反馈、主页布局、语言、当前版本（连点五次开关调试模式）、检查更新、更新日志、项目主页 */
@Composable
fun ColumnScope.VersionContent(
    state: UiState, actions: PodsActions, onUsage: () -> Unit, onBatteryHealth: () -> Unit, onFeedback: () -> Unit, onFaq: () -> Unit,
) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val version = appVersion()
    val debug = state.settings.debug
    val result = state.appUpdate
    var taps by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableLongStateOf(0L) }

    fun open(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Toast.makeText(ctx, R.string.no_browser, Toast.LENGTH_SHORT).show() }
    }

    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(buildList {
            add {
                LinkRow(
                    stringResource(R.string.page_usage),
                    value = if (state.settings.usageAnalysis) null else stringResource(R.string.usage_off),
                    onClick = onUsage,
                )
            }
            add { LinkRow(stringResource(R.string.page_battery_health), onClick = onBatteryHealth) }
            add { LinkRow(stringResource(R.string.page_faq), onClick = onFaq) }
            add { LinkRow(stringResource(R.string.page_feedback), onClick = onFeedback) }
            add {
                ChoiceRow(
                    stringResource(R.string.home_layout),
                    options = listOf(0 to stringResource(R.string.home_layout_cards), 1 to stringResource(R.string.home_layout_list)),
                    selected = if (state.settings.homeList) 1 else 0,
                ) { actions.homeList(it == 1) }
            }
            // 应用内切换语言靠系统的「应用语言」接口，Android 13 才有
            if (Build.VERSION.SDK_INT >= 33) add { LanguageRow() }
        })
    }
    Spacer(Modifier.height(Ds.s3))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf(
            {
                BaseRow(stringResource(R.string.current_version), onClick = {
                    val now = SystemClock.uptimeMillis()
                    taps = if (now - lastTap < 600) taps + 1 else 1
                    lastTap = now
                    if (taps >= 5) {
                        taps = 0
                        actions.debug(!debug)
                        Toast.makeText(ctx, if (debug) R.string.debug_off else R.string.debug_on, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(version, style = Ds.Body, color = p.ink2) }
            },
            {
                UpdateLinkRow(
                    stringResource(R.string.check_update),
                    value = when {
                        state.checkingUpdate -> stringResource(R.string.checking)
                        else -> when (result) {
                            is AppUpdate.Result.UpToDate -> stringResource(R.string.up_to_date)
                            is AppUpdate.Result.Available -> stringResource(R.string.found_version, result.version)
                            AppUpdate.Result.NoRelease -> stringResource(R.string.no_release)
                            is AppUpdate.Result.Failed -> stringResource(R.string.check_failed)
                            null -> null
                        }
                    },
                    onClick = actions.checkUpdate,
                )
            },
            // 更新日志就是 GitHub 上各个 Release 的说明，不在 App 里另写一份
            { LinkRow(stringResource(R.string.changelog)) { open(AppUpdate.RELEASES_URL) } },
            { LinkRow(stringResource(R.string.homepage)) { open("https://github.com/${AppUpdate.REPO}") } },
        ))
    }
    UpdateSection(result, state.checkingUpdate, actions.checkUpdate, ::open)
    Caption(stringResource(R.string.caption_experimental))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(buildList {
            // 控制通道打不开的机型才有：一直开着，不能关，只是告诉用户现在用的是兼容模式；点它时说明为什么关不了
            if (state.oldSystem) add {
                BaseRow(
                    stringResource(R.string.compat_scan), note = stringResource(R.string.limited_body),
                    onClick = { Toast.makeText(ctx, R.string.compat_scan_locked, Toast.LENGTH_SHORT).show() },
                ) { Switch(true) }
            }
            // 兼容模式的电量全靠一直扫广播，不提供省电的选项
            if (!state.oldSystem) add {
                ToggleRow(
                    stringResource(R.string.smart_scan), state.settings.smartScan,
                    note = stringResource(R.string.smart_scan_note),
                    onChange = actions.smartScan,
                )
            }
            if (!state.oldSystem) add {
                ToggleRow(
                    stringResource(R.string.battery_estimate), state.settings.batteryTime,
                    note = stringResource(R.string.battery_estimate_note),
                    onChange = actions.batteryTime,
                )
            }
        })
    }
    ResetSection(actions.reset)
}

/** 语言：默认跟随系统，也可以单独指定。和系统设置里的「应用语言」是同一个开关，两边改了都算数 */
@RequiresApi(33)
@Composable
private fun LanguageRow() {
    val ctx = LocalContext.current
    val locales = remember { ctx.getSystemService(LocaleManager::class.java) }
    // 0 跟随系统，1 中文，2 英文
    var selected by remember {
        val current = locales.applicationLocales
        mutableIntStateOf(if (current.isEmpty) 0 else if (current[0].language == "zh") 1 else 2)
    }
    ChoiceRow(
        stringResource(R.string.language),
        // 语言名字用各自的写法，不跟着界面语言翻译
        options = listOf(0 to stringResource(R.string.language_system), 1 to "中文", 2 to "English"),
        selected = selected,
    ) {
        selected = it
        // 语言变了系统会重建界面；所在的页面记在 rememberSaveable 里，不会跳回主页
        locales.applicationLocales = when (it) {
            1 -> LocaleList.forLanguageTags("zh")
            2 -> LocaleList.forLanguageTags("en")
            else -> LocaleList.getEmptyLocaleList()
        }
    }
}

// 接在「其他」页最下面
@Composable
private fun ResetSection(onReset: () -> Unit) {
    val p = LocalPalette.current
    var asking by remember { mutableStateOf(false) }
    if (asking) {
        PodsDialog(
            title = stringResource(R.string.reset_q),
            confirm = stringResource(R.string.reset),
            danger = true,
            onDismiss = { asking = false },
            onConfirm = { asking = false; onReset() },
        ) {
            Text(
                stringResource(R.string.reset_body),
                style = Ds.Body, color = p.ink2,
            )
        }
    }
    Spacer(Modifier.height(Ds.s6))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf { BaseRow(stringResource(R.string.reset_row), onClick = { asking = true }, titleColor = p.danger) {} })
    }
}

// ───────────────────────── 常见问题 ─────────────────────────

private val faq = listOf(
    R.string.faq_group_control to listOf(
        R.string.faq_q1 to R.string.faq_a1,
        R.string.faq_q2 to R.string.faq_a2,
        R.string.faq_q3 to R.string.faq_a3,
        R.string.faq_q4 to R.string.faq_a4,
    ),
    R.string.faq_group_battery to listOf(
        R.string.faq_q5 to R.string.faq_a5,
        R.string.faq_q6 to R.string.faq_a6,
        R.string.faq_q7 to R.string.faq_a7,
        R.string.faq_q8 to R.string.faq_a8,
    ),
    R.string.faq_group_support to listOf(
        R.string.faq_q9 to R.string.faq_a9,
        R.string.faq_q10 to R.string.faq_a10,
        R.string.faq_q11 to R.string.faq_a11,
        R.string.faq_q12 to R.string.faq_a12,
    ),
)

@Composable
fun ColumnScope.FaqContent() {
    val p = LocalPalette.current
    faq.forEach { (group, items) ->
        Caption(stringResource(group))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Rows(items.map { (q, a) ->
                {
                    Column(Modifier.padding(horizontal = Ds.s5, vertical = Ds.s4)) {
                        Text(stringResource(q), style = Ds.Title, color = p.ink)
                        Spacer(Modifier.height(Ds.s2))
                        Text(stringResource(a), style = Ds.Body, color = p.ink2)
                    }
                }
            })
        }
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
        stringResource(R.string.support_intro),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Ds.Margin + Ds.s3),
        style = Ds.Body, color = p.ink2, textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(Ds.s5))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Rows(listOf {
            LinkRow(stringResource(R.string.star_on_github), AppUpdate.REPO) {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Toast.makeText(ctx, R.string.no_browser, Toast.LENGTH_SHORT).show() }
            }
        })
    }
    Caption(stringResource(R.string.caption_wechat))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        // 赞赏码本身是白底的，深色模式下也保持白底才扫得出来
        Image(
            painterResource(R.drawable.reward_code), stringResource(R.string.wechat_code),
            Modifier.fillMaxWidth().padding(Ds.s2).clip(Ds.InnerShape).aspectRatio(1f),
        )
    }
    Hint(stringResource(R.string.wechat_hint))
}
