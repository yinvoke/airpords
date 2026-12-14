package com.yin.podsdroid.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import org.commonmark.node.*
import org.commonmark.parser.Parser
import java.net.URI

internal data class NoteBlock(
    val text: AnnotatedString,
    val heading: Boolean = false,
    val marker: String? = null,
    val indent: Int = 0,
)

private val markdown = Parser.builder().build()
private val webSchemes = setOf("https", "http")
private val legacyTitles = setOf("新增", "修复", "Added", "Fixed")
private val linkStyle = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))

private fun Node.children() = generateSequence(firstChild) { it.next }

// 只显示文本，不执行 HTML 或加载远程图片。外部链接必须是有效的网页地址。
private fun AnnotatedString.Builder.inlineText(parent: Node, open: (String) -> Unit) {
    for (node in parent.children()) {
        when (node) {
            is Text -> append(node.literal)
            is SoftLineBreak, is HardLineBreak -> append('\n')
            is Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(node.literal) }
            is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { inlineText(node, open) }
            is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { inlineText(node, open) }
            is Link -> {
                val url = node.destination
                val uri = runCatching { URI(url) }.getOrNull()
                if (uri?.scheme in webSchemes && uri?.host != null) {
                    withLink(LinkAnnotation.Url(url, linkStyle) { open(url) }) { inlineText(node, open) }
                } else inlineText(node, open)
            }
            else -> inlineText(node, open)
        }
    }
}

internal fun parseReleaseNotes(source: String, open: (String) -> Unit): List<NoteBlock> {
    val blocks = mutableListOf<NoteBlock>()
    fun collect(parent: Node, depth: Int, marker: String? = null) {
        var number = (parent as? OrderedList)?.markerStartNumber ?: 1
        for (node in parent.children()) {
            when (node) {
                is ListBlock, is BlockQuote -> collect(node, depth)
                is ListItem -> collect(node, depth + 1, if (parent is OrderedList) "${number++}." else "•")
                else -> {
                    val text = buildAnnotatedString {
                        when (node) {
                            is FencedCodeBlock -> append(node.literal.trimEnd())
                            is IndentedCodeBlock -> append(node.literal.trimEnd())
                            else -> inlineText(node, open)
                        }
                    }
                    if (text.isBlank()) continue
                    val bullet = marker.takeIf { node === parent.firstChild }
                    blocks += NoteBlock(
                        text, node is Heading || (depth == 0 && text.text in legacyTitles),
                        bullet, if (bullet == null) depth else depth - 1,
                    )
                }
            }
        }
    }
    collect(markdown.parse(source), 0)
    return blocks
}
