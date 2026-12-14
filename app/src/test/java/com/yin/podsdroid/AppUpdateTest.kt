package com.yin.podsdroid

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.yin.podsdroid.ui.parseReleaseNotes
import com.yin.podsdroid.update.AppUpdate
import com.yin.podsdroid.update.AppUpdate.Result
import org.junit.Assert.*
import org.junit.Test

class AppUpdateTest {
    @Test fun silentCheckShowsMirrorWithoutClaimingAnUpdate() {
        val current = Result.UpToDate("0.6.0")
        val newer = Result.Available("0.6.1", "", "https://example.org/app.apk")
        for (reason in AppUpdate.Failure.entries) {
            val failure = Result.Failed(reason)
            assertEquals(failure, AppUpdate.visibleResult(null, failure, silent = true))
            assertEquals(failure, AppUpdate.visibleResult(current, failure, silent = false))
            assertEquals(newer, AppUpdate.visibleResult(newer, failure, silent = true))
            assertNull(AppUpdate.visibleResult(failure, current, silent = true))
            assertEquals(newer, AppUpdate.visibleResult(failure, newer, silent = true))
        }
        assertEquals(current, AppUpdate.visibleResult(null, current, silent = false))
        assertNull(AppUpdate.visibleResult(null, Result.NoRelease, silent = true))
    }

    @Test fun publishedHeadingsAndLongLists() {
        val source = "新增\r\n- 反馈\r\n- 英文\r\n\r\n修复\r\n" +
            (1..16).joinToString("\n") { "- 第${it}项" } + "\n\n需要 Android 17。"
        val blocks = parseReleaseNotes(source) {}
        assertEquals(listOf("新增", "修复"), blocks.filter { it.heading }.map { it.text.text })
        assertEquals(18, blocks.count { it.marker == "•" })
        assertEquals("第16项", blocks[19].text.text)
        assertEquals("需要 Android 17。", blocks.last().text.text)
    }

    @Test fun markdownFormattingLinksAndNestedLists() {
        val notes = parseReleaseNotes(
            "## Added\n\n3. **Bold** and *italic*\n   - nested\n4. [Docs](https://example.org/download)\n\n" +
                "[invalid](javascript:alert(1)) ![image](https://example.org/pic)"
        ) {}
        assertTrue(notes.first().heading)
        assertEquals(listOf(null, "3.", "•", "4.", null), notes.map { it.marker })
        assertEquals(1, notes[2].indent)
        val item = notes[1].text
        assertEquals("Bold and italic", item.text)
        assertEquals(FontWeight.SemiBold, item.spanStyles.first().item.fontWeight)
        assertEquals(FontStyle.Italic, item.spanStyles.last().item.fontStyle)
        val link = notes[3].text
        assertEquals("https://example.org/download", (link.getLinkAnnotations(0, link.length).single().item as LinkAnnotation.Url).url)
        val plain = notes.last().text
        assertEquals("invalid image", plain.text)
        assertTrue(plain.getLinkAnnotations(0, plain.length).isEmpty())
    }
}
