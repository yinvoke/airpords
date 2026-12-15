package com.yin.podsdroid.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yin.podsdroid.BuildConfig
import com.yin.podsdroid.R
import com.yin.podsdroid.feedback.Delivery
import com.yin.podsdroid.feedback.DiagnosticSnapshot
import com.yin.podsdroid.feedback.accepted
import com.yin.podsdroid.feedback.Feedback
import com.yin.podsdroid.feedback.FeedbackImage
import com.yin.podsdroid.feedback.readFeedbackImage
import com.yin.podsdroid.feedback.validContact
import com.yin.podsdroid.feedback.usesFormSubmit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.yin.podsdroid.update.AppUpdate
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun ColumnScope.FeedbackContent(snapshot: () -> DiagnosticSnapshot, onDone: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val clipboard = LocalClipboard.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    // 打开页面时冻结，避免预览后又带上用户没看过的新事件。
    val data = rememberSaveable { snapshot().let { arrayOf(it.device, it.logs) } }
    var description by rememberSaveable { mutableStateOf("") }
    var contact by rememberSaveable { mutableStateOf("") }
    val email = contact.trim()
    val contactValid = validContact(email)
    var device by rememberSaveable { mutableStateOf(true) }
    var logs by rememberSaveable { mutableStateOf(data[1].isNotEmpty()) }
    var preview by rememberSaveable { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    // 上次未成功的原因随重试一起发出，改动内容后作废。
    var lastCause by rememberSaveable { mutableStateOf("") }
    fun edited() { failed = false; lastCause = "" }
    var receipt by rememberSaveable { mutableStateOf<String?>(null) }
    // 服务器确认收到才说感谢；正文发完但应答没等到时只说已发出
    var confirmed by rememberSaveable { mutableStateOf(true) }
    // 配置变更只保存系统选择器给的 URI，避免把大图放入 Activity 的状态。
    var selected by rememberSaveable { mutableStateOf<List<Uri>>(emptyList()) }
    var images by remember { mutableStateOf(emptyList<FeedbackImage>()) }
    val loading = selected != images.map { it.uri }
    LaunchedEffect(selected) {
        if (!loading) return@LaunchedEffect
        val previous = images.associateBy { it.uri }
        val uris = selected
        val decoded = withContext(Dispatchers.IO) {
            uris.mapNotNull { uri ->
                previous[uri] ?: try { readFeedbackImage(ctx.contentResolver, uri) } catch (_: Exception) { null }
            }
        }
        if (decoded.size != uris.size) {
            Toast.makeText(ctx, R.string.feedback_image_error, Toast.LENGTH_LONG).show()
            selected = decoded.map { it.uri }
        }
        images = decoded
    }
    val id = rememberSaveable(description, device, logs, selected, email) { UUID.randomUUID().toString() }
    val retryNote = if (lastCause.isEmpty()) "" else "\nFeedback retry after=$lastCause"
    val report = Feedback(id, description.trim(), if (device) data[0] + retryNote else "", if (logs) data[1] else "", images, email)
    val configured = usesFormSubmit || BuildConfig.FEEDBACK_URL.isNotEmpty()

    if (receipt != null) {
        Spacer(Modifier.height(Ds.s8))
        Panel(Modifier.padding(horizontal = Ds.Margin)) {
            Column(Modifier.fillMaxWidth().padding(Ds.s6), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(if (confirmed) R.string.feedback_sent else R.string.feedback_dispatched), style = Ds.Title, color = p.ink)
                Spacer(Modifier.height(Ds.s2))
                SelectionContainer {
                    Text(stringResource(R.string.feedback_receipt, receipt.orEmpty()), style = Ds.Body, color = p.ink2)
                }
                Spacer(Modifier.height(Ds.s6))
                PrimaryButton(stringResource(R.string.feedback_done), onClick = onDone)
            }
        }
        return
    }

    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        FeedbackChannel(
            number = 1,
            title = stringResource(R.string.feedback_github),
            note = stringResource(R.string.feedback_github_note),
            onOpen = {
                focus.clearFocus()
                val page = "https://github.com/${AppUpdate.REPO}/issues/new".toUri()
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, page)) }
                    .onFailure { Toast.makeText(ctx, R.string.no_browser, Toast.LENGTH_SHORT).show() }
            },
        )
    }
    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        FeedbackChannel(
            number = 2,
            title = stringResource(R.string.feedback_form),
            note = if (configured) null else stringResource(R.string.feedback_offline),
        )
        HorizontalDivider(Modifier.padding(horizontal = Ds.s5), color = p.line)
        Column(Modifier.padding(horizontal = Ds.s5, vertical = Ds.s4)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.feedback_description), style = Ds.FieldTitle, color = p.ink,
                    modifier = Modifier.weight(1f).padding(end = Ds.s2))
                Text(stringResource(R.string.feedback_count, description.length, 2000), style = Ds.Foot, color = p.ink2)
            }
            Spacer(Modifier.height(Ds.s2))
            BasicTextField(
                value = description,
                onValueChange = { if (it.length <= 2000) { description = it; edited() } },
                enabled = !sending,
                textStyle = Ds.Detail.copy(color = p.ink),
                cursorBrush = SolidColor(p.ink),
                modifier = Modifier.fillMaxWidth(),
                minLines = 3, maxLines = 8,
                decorationBox = { inner ->
                    Box {
                        if (description.isEmpty()) Text(stringResource(R.string.feedback_example), style = Ds.Detail, color = p.ink2)
                        inner()
                    }
                },
            )
            if (configured) {
                ImagePickerRow(images, loading, !sending) {
                    selected = it
                    edited()
                }
                HorizontalDivider(Modifier.padding(top = Ds.s3, bottom = Ds.s4), color = p.line)
                Text(stringResource(R.string.feedback_contact), style = Ds.FieldTitle, color = p.ink)
                BasicTextField(
                    value = contact,
                    onValueChange = { if (it.length <= 254) { contact = it; edited() } },
                    enabled = !sending,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                    textStyle = Ds.Detail.copy(color = p.ink),
                    cursorBrush = SolidColor(p.ink),
                    modifier = Modifier.fillMaxWidth().heightIn(min = Ds.Touch),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (contact.isEmpty()) Text(stringResource(R.string.feedback_contact_hint), style = Ds.Detail, color = p.ink2)
                            inner()
                        }
                    },
                )
                if (!contactValid) {
                    Text(stringResource(R.string.feedback_contact_error), style = Ds.Foot, color = p.danger)
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = Ds.s5), color = p.line)
        Row(Modifier.fillMaxWidth().padding(horizontal = Ds.s5),
            horizontalArrangement = Arrangement.spacedBy(Ds.s3), verticalAlignment = Alignment.CenterVertically) {
            FeedbackOption(stringResource(R.string.feedback_device), device, !sending) { device = it; edited() }
            FeedbackOption(stringResource(R.string.feedback_logs), logs, !sending && data[1].isNotEmpty(),
                note = if (data[1].isEmpty()) stringResource(R.string.feedback_empty) else null) { logs = it; edited() }
        }
        HorizontalDivider(Modifier.padding(horizontal = Ds.s5), color = p.line)
        LinkRow(stringResource(R.string.feedback_preview)) { if (!loading) { focus.clearFocus(); preview = true } }
        if (failed) {
            Text(stringResource(R.string.feedback_not_sent), style = Ds.Label, color = p.danger, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Ds.Margin, vertical = Ds.s3))
        }
        Spacer(Modifier.height(Ds.s3))
        if (configured) {
            PrimaryButton(
                stringResource(when {
                    sending -> R.string.feedback_sending
                    failed -> R.string.retry
                    else -> R.string.feedback_send
                }),
                Modifier.padding(horizontal = Ds.Margin),
                enabled = description.isNotBlank() && contactValid && !sending && !loading,
            ) {
                focus.clearFocus()
                sending = true
                failed = false
                scope.launch {
                    val result = report.submit()
                    // 正文发完但应答没等到的，也按已提交：邮件已经在路上，再发只会重复
                    if (result.accepted) {
                        confirmed = result.delivery == Delivery.SENT
                        receipt = report.id.take(8).uppercase()
                        images = emptyList()
                        selected = emptyList()
                        lastCause = ""
                    } else {
                        failed = true
                        lastCause = result.cause
                    }
                    sending = false
                }
            }
        }
        // 没配置提交渠道的版本只能靠复制；能提交的版本失败后重试即可，不再给复制入口
        if (!configured) {
            TextButton(
                modifier = Modifier.align(Alignment.CenterHorizontally),
                enabled = description.isNotBlank(),
                onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("AirPords", report.preview())))
                        Toast.makeText(ctx, R.string.feedback_copied, Toast.LENGTH_SHORT).show()
                    }
                },
            ) { Text(stringResource(R.string.feedback_copy), style = Ds.Body) }
        }
        Spacer(Modifier.height(Ds.s5))
    }
    Spacer(Modifier.imePadding())
    if (preview) {
        Dialog(onDismissRequest = { preview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.padding(Ds.s4).widthIn(max = 560.dp).fillMaxWidth(), shape = Ds.CardShape, color = p.surface) {
                Column(Modifier.padding(horizontal = Ds.s5).padding(top = Ds.s6, bottom = Ds.s2)) {
                    Text(stringResource(R.string.feedback_preview), style = Ds.Title, color = p.ink)
                    Spacer(Modifier.height(Ds.s3))
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(Ds.s4)) {
                        PreviewSection(stringResource(R.string.feedback_description),
                            report.description.ifBlank { stringResource(R.string.feedback_blank) }, technical = false)
                        if (report.contact.isNotBlank()) {
                            PreviewSection(stringResource(R.string.feedback_contact_title), report.contact, technical = false)
                        }
                        if (images.isNotEmpty()) {
                            Column {
                                Text(stringResource(R.string.feedback_images), style = Ds.Label, color = p.ink2)
                                ImageStrip(images)
                            }
                        }
                        if (report.device.isNotBlank()) PreviewSection(stringResource(R.string.feedback_device), report.device)
                        if (report.logs.isNotBlank()) PreviewSection(stringResource(R.string.feedback_logs), report.logs)
                    }
                    TextButton(onClick = { preview = false }, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.back))
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.FeedbackOption(
    title: String, checked: Boolean, enabled: Boolean, note: String? = null, onChange: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    Row(
        Modifier.weight(1f)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = Ds.Row).padding(vertical = Ds.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(Ds.s2))
        Column {
            Text(title, style = Ds.Detail, color = if (enabled) p.ink else p.ink2)
            if (note != null) Text(note, style = Ds.Foot, color = p.ink2)
        }
    }
}

@Composable
private fun FeedbackChannel(number: Int, title: String, note: String?, onOpen: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val action = if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier
    Row(Modifier.fillMaxWidth().then(action).padding(horizontal = Ds.s5, vertical = Ds.s4)) {
        Box(Modifier.size(Ds.s6).background(p.ink, Ds.FullShape), contentAlignment = Alignment.Center) {
            Text(number.toString(), style = Ds.Label, color = p.onInk)
        }
        Spacer(Modifier.width(Ds.s3))
        Column(Modifier.weight(1f)) {
            Text(title, style = Ds.Title, color = p.ink)
            if (note != null) {
                Spacer(Modifier.height(Ds.s1))
                Text(note, style = Ds.Foot, color = p.ink2)
            }
        }
        if (onOpen != null) {
            Spacer(Modifier.width(Ds.s2))
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(Ds.s5), tint = p.ink2)
        }
    }
}

@Composable
private fun PreviewSection(title: String, text: String, technical: Boolean = true) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = Ds.Label, color = p.ink)
        Spacer(Modifier.height(Ds.s1))
        SelectionContainer {
            Text(text, style = if (technical) Ds.Foot.copy(fontFamily = FontFamily.Monospace) else Ds.Detail, color = p.ink)
        }
    }
}
