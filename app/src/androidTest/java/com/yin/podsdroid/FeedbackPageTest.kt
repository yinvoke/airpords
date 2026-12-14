package com.yin.podsdroid

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.yin.podsdroid.feedback.DiagnosticSnapshot
import com.yin.podsdroid.ui.FeedbackContent
import com.yin.podsdroid.ui.PodsTheme
import org.junit.Rule
import org.junit.Test

class FeedbackPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun label(id: Int) = compose.onNodeWithText(compose.activity.getString(id))

    @Test fun previewWorksWithOrWithoutUploadConfiguration() {
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    FeedbackContent({ DiagnosticSnapshot("Test device", "Test log") }, {})
                }
            }
        }
        label(R.string.feedback_github).assertExists()
        val configured = BuildConfig.FORM_ID.isNotBlank() || BuildConfig.FEEDBACK_URL.isNotBlank()
        if (configured) {
            label(R.string.feedback_offline).assertDoesNotExist()
            label(R.string.feedback_send).assertIsNotEnabled()
        } else {
            label(R.string.feedback_offline).assertExists()
            label(R.string.feedback_send).assertDoesNotExist()
            label(R.string.feedback_copy).assertIsNotEnabled()
        }

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("Test report")
        label(if (configured) R.string.feedback_send else R.string.feedback_copy).assertIsEnabled()
        label(R.string.feedback_preview).performScrollTo().performClick()
        compose.onNodeWithText("Test device").assertIsDisplayed()
        compose.onNodeWithText("Test log").assertIsDisplayed()
    }
}
