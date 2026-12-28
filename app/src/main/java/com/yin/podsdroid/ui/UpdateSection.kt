package com.yin.podsdroid.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yin.podsdroid.R
import com.yin.podsdroid.update.AppUpdate
import com.yin.podsdroid.update.AppUpdate.Result

/** 大字号时把检查结果放在下一行，保留完整的状态和版本号。 */
@Composable
internal fun UpdateLinkRow(
    title: String,
    value: String?,
    iconVector: ImageVector? = null,
    iconWell: Boolean = false,
    onClick: () -> Unit,
) {
    if (value == null) {
        LinkRow(title, iconVector = iconVector, iconWell = iconWell, onClick = onClick)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val leading = if (iconVector != null) (if (iconWell) 30.dp else 20.dp) + Ds.s3 else 0.dp
        val startPad = if (iconVector != null && iconWell) Ds.s4 else Ds.s5
        val available = maxWidth - startPad - Ds.s5 - leading - Ds.s3 - Ds.s1 - 16.dp
        val needed = measurer.measure(title, Ds.Body).size.width + measurer.measure(value, Ds.Body).size.width
        if (needed > with(LocalDensity.current) { available.roundToPx() }) {
            BaseRow(title, onClick, note = value, iconVector = iconVector, iconWell = iconWell) {
                Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = LocalPalette.current.ink3)
            }
        } else LinkRow(title, value, iconVector = iconVector, iconWell = iconWell, onClick = onClick)
    }
}

@Composable
internal fun UpdateSection(result: Result?, checking: Boolean, retry: () -> Unit, open: (String) -> Unit) {
    if (result !is Result.Available && result !is Result.Failed) return
    val p = LocalPalette.current
    Spacer(Modifier.height(Ds.s4))
    Panel(Modifier.padding(horizontal = Ds.Margin)) {
        Column(Modifier.padding(Ds.s5)) {
            when (result) {
                is Result.Available -> {
                    Text(stringResource(R.string.new_version, result.version), style = Ds.Title, color = p.ink)
                    if (result.notes.isNotBlank()) ReleaseNotes(result.notes, open)
                }
                is Result.Failed -> {
                    val message = when (result.reason) {
                        AppUpdate.Failure.RATE_LIMITED -> stringResource(R.string.update_rate_limited)
                        AppUpdate.Failure.HTTP -> stringResource(R.string.update_http, result.code)
                        AppUpdate.Failure.NETWORK -> stringResource(R.string.update_network)
                    }
                    Text(message, style = Ds.Title, color = p.ink)
                    Spacer(Modifier.height(Ds.s2))
                    Text(stringResource(R.string.mirror_hint), style = Ds.Detail, color = p.ink2)
                }
            }
            Spacer(Modifier.height(Ds.s4))
            val download = result is Result.Available
            val enabled = download || !checking
            val label = when {
                download -> R.string.download_apk
                checking -> R.string.checking
                else -> R.string.update_retry
            }
            Box(
                Modifier.fillMaxWidth().clip(Ds.FullShape).background(if (enabled) p.ink else p.ink3)
                    .clickable(enabled = enabled, role = Role.Button) {
                        if (result is Result.Available) open(result.downloadUrl) else retry()
                    }
                    .heightIn(min = Ds.Touch).padding(horizontal = Ds.s4, vertical = Ds.s2),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(label), style = Ds.FieldTitle, color = p.onInk, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(Ds.s3))
            LanzouDownload(open)
        }
    }
    if (result is Result.Available) Hint(stringResource(R.string.download_hint))
}

@Composable
private fun ReleaseNotes(source: String, open: (String) -> Unit) {
    val p = LocalPalette.current
    val currentOpen by rememberUpdatedState(open)
    val blocks = remember(source) { parseReleaseNotes(source) { currentOpen(it) } }
    val bodyColor = lerp(p.ink, p.ink2, 0.48f)
    blocks.forEachIndexed { index, block ->
        val footer = index == blocks.lastIndex && block.marker == null && !block.heading &&
            block.text.text.contains("Android ") && blocks.getOrNull(index - 1)?.marker != null
        Spacer(Modifier.height(if (block.heading || footer || index == 0) Ds.s4 else Ds.s2))
        if (footer) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
            Spacer(Modifier.height(Ds.s3))
        }
        Row(Modifier.padding(start = Ds.s4 * block.indent.coerceAtMost(4))) {
            if (block.marker != null) {
                Text(block.marker, Modifier.widthIn(min = Ds.s4).padding(end = Ds.s1), style = Ds.Detail, color = p.ink2)
            }
            Text(
                block.text,
                style = when {
                    block.heading -> Ds.FieldTitle
                    footer -> Ds.Foot
                    else -> Ds.Detail
                },
                color = when {
                    block.heading -> p.ink
                    footer -> p.ink2
                    else -> bodyColor
                },
            )
        }
    }
}

@Composable
private fun LanzouDownload(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val code = AppUpdate.LANZOU_CODE
    val successMessage = stringResource(R.string.mirror_copied, code)
    val failureMessage = stringResource(R.string.mirror_manual, code)
    fun copyCode() {
        val copied = runCatching {
            val clipboard = checkNotNull(ctx.getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText("AirPords", code))
        }.isSuccess
        if (!copied || Build.VERSION.SDK_INT < 33) {
            Toast.makeText(ctx, if (copied) successMessage else failureMessage, Toast.LENGTH_SHORT).show()
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 256.dp * LocalDensity.current.fontScale
        val button: @Composable (Modifier) -> Unit = { modifier ->
            Row(
                modifier.clickable(role = Role.Button) {
                    copyCode()
                    open(AppUpdate.LANZOU_URL)
                }.heightIn(min = Ds.Touch).padding(Ds.s2),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
            ) {
                Text(stringResource(R.string.mirror_open), Modifier.weight(1f, fill = false),
                    style = Ds.FieldTitle, color = p.ink, textAlign = TextAlign.Center)
                Spacer(Modifier.width(Ds.s1))
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp), tint = p.ink)
            }
        }
        val copy: @Composable (Modifier) -> Unit = { modifier ->
            Row(
                modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.mirror_copy, code),
                    onClick = ::copyCode).heightIn(min = Ds.Touch).padding(Ds.s2),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
            ) {
                Text(stringResource(R.string.mirror_code, code), Modifier.weight(1f, fill = false),
                    style = Ds.Label, color = p.ink, textAlign = TextAlign.Center)
                Spacer(Modifier.width(Ds.s1))
                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(15.dp), tint = p.ink)
            }
        }
        val background = Modifier.fillMaxWidth().clip(if (stacked) Ds.InnerShape else Ds.FullShape).background(p.ghost)
        if (stacked) {
            Column(background) {
                button(Modifier.fillMaxWidth())
                Box(Modifier.fillMaxWidth().padding(horizontal = Ds.s4).height(1.dp).background(p.line))
                copy(Modifier.fillMaxWidth())
            }
        } else {
            Row(background, verticalAlignment = Alignment.CenterVertically) {
                button(Modifier.weight(1f))
                Box(Modifier.width(1.dp).height(Ds.s5).background(p.line))
                copy(Modifier.weight(1f))
            }
        }
    }
}
