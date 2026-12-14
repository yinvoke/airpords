package com.yin.podsdroid

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.yin.podsdroid.ui.PodsTheme
import com.yin.podsdroid.ui.UpdateSection
import com.yin.podsdroid.update.AppUpdate
import com.yin.podsdroid.update.AppUpdate.Result
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class UpdateSectionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val opened = mutableListOf<String>()
    private var retries = 0

    private fun render(result: Result) {
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    UpdateSection(result, false, { retries++ }, opened::add)
                }
            }
        }
    }

    private fun button(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    @Test fun failedCheckAllowsRetryAndMirrorWithoutNewVersion() {
        render(Result.Failed(AppUpdate.Failure.NETWORK))
        button(R.string.download_apk).assertDoesNotExist()
        button(R.string.update_retry).performClick()
        assertEquals(1, retries)
        button(R.string.mirror_open).performClick()
        assertEquals(listOf("https://wwbou.lanzouq.com/b00oeeydyf"), opened)
        assertCodeCopied()
    }

    @Test fun rateLimitFallbackWithoutNotesStillHasBothDownloads() {
        val url = AppUpdate.RELEASES_URL + "/tag/v0.6.0"
        render(checkNotNull(AppUpdate.fromRedirect(url, "0.5.2")))
        compose.onNodeWithText(compose.activity.getString(R.string.mirror_code, "4z4x")).performClick()
        assertCodeCopied()
        assertTrue(opened.isEmpty())
        button(R.string.download_apk).performClick()
        button(R.string.mirror_open).performClick()
        assertEquals(listOf(url, AppUpdate.LANZOU_URL), opened)
    }

    @Test fun longNotesCanScrollThroughBothDownloads() {
        val notes = "## Added\n" + (1..32).joinToString("\n") { "- **Feature** $it" }
        render(Result.Available("0.6.0", notes, "https://example.org/app.apk"))
        compose.onNodeWithText("Feature 32").performScrollTo().assertIsDisplayed()
        button(R.string.download_apk).performScrollTo().performClick()
        button(R.string.mirror_open).performScrollTo().assertIsDisplayed()
        assertEquals(listOf("https://example.org/app.apk"), opened)
    }

    private fun assertCodeCopied() = compose.runOnIdle {
        val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
        assertEquals("4z4x", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }
}
