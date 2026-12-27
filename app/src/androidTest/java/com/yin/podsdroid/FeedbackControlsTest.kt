package com.yin.podsdroid

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.yin.podsdroid.aap.*
import com.yin.podsdroid.ui.PodsActions
import com.yin.podsdroid.ui.PodsScreen
import com.yin.podsdroid.ui.PodsTheme
import com.yin.podsdroid.widget.selectedPair
import com.yin.podsdroid.widget.widgetPairs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FeedbackControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val address = "test-widget"
    private val state = mutableStateOf(UiState(aap = AapState(
        connection = AapConnection.Connected("AirPods", address),
        info = AapMessage.DeviceInfo("AirPods", "A3441", "Apple", null, null, null, null, null, null, null, null),
        controls = mapOf(Aap.Ctl.LISTENING_MODE to ListeningMode.TRANSPARENCY.code),
    )))
    private val taps = mutableListOf<ListeningMode>()
    private val controls = mutableListOf<Pair<Int, Int>>()
    private val actions = PodsActions(
        reconnect = {}, listeningMode = { _, target, _ ->
            taps.add(target)
            state.value = state.value.copy(aap = state.value.aap.requestMode(target))
        },
        modeShown = {}, ignoredModeTap = { _, _ -> }, control = { id, v, _ -> controls.add(id to v) },
        eq = { _, _, _ -> }, rename = {}, find = { false }, clearLogs = {}, feedbackSnapshot = { error("unused") },
        batteryNotification = {}, connectPopup = {}, lowBattery = {}, debug = {}, hideRecents = {},
        smartScan = {}, dismissLimited = {}, checkUpdate = {}, forget = { false }, reset = {},
    )

    private fun render() {
        val logs = MutableStateFlow(emptyList<String>())
        compose.setContent { PodsTheme { PodsScreen(state.value, logs, actions, true) {} } }
    }

    private fun label(id: Int) = compose.activity.getString(id)
    private fun tap(id: Int) = compose.onNodeWithText(label(id)).performScrollTo().performClick()

    @After fun cleanup() = Prefs(compose.activity).forgetControls(address)

    @Test fun widgetSelectionSurvivesNewPrefsAndIsDeviceSpecific() {
        render()
        tap(R.string.page_other)
        tap(R.string.page_widgets)
        tap(R.string.widget_pair)
        compose.onNodeWithText(label(R.string.mode_anc) + " ↔ " + label(R.string.mode_adaptive)).performClick()
        compose.waitForIdle()
        val prefs = Prefs(compose.activity)
        val pair = state.value.widgetPairs().selectedPair(prefs.widgetPair(address))
        assertEquals(ListeningMode.ADAPTIVE, pair?.target(ListeningMode.ANC))
        assertEquals(0, prefs.widgetPair("test-other"))
    }

    @Test fun earToggleUsesPreferenceUntilHardwareReports() {
        Prefs(compose.activity).saveControl(address, Aap.Ctl.EAR_DETECTION, 2, 0)
        val prefs = Prefs(compose.activity)
        assertNull(earPreferenceOf(prefs.savedControls("test-other")))
        val restored = state.value.aap.copy(earPreference = earPreferenceOf(prefs.savedControls(address)))
        assertFalse(restored.earEnabled)
        assertFalse(restored.controls.containsKey(Aap.Ctl.EAR_DETECTION))
        state.value = state.value.copy(aap = restored)
        render()
        tap(R.string.page_audio)
        tap(R.string.ear_detection)
        assertEquals(Aap.Ctl.EAR_DETECTION to 1, controls.single())
        assertTrue(restored.reported(AapMessage.Control(Aap.Ctl.EAR_DETECTION, 1, 0)).earEnabled)
    }

    @Test fun adaptiveTapDoesNotWriteStrengthAndOffShowsFailure() {
        render()
        tap(R.string.mode_adaptive)
        compose.waitForIdle()
        assertEquals(listOf(ListeningMode.ADAPTIVE), taps)
        assertTrue(controls.isEmpty())
        compose.runOnIdle {
            val pending = state.value.aap
            val request = checkNotNull(pending.pendingMode)
            state.value = state.value.copy(aap = pending.beginModeWrite(request)
                .reported(AapMessage.Control(Aap.Ctl.LISTENING_MODE, 1, 0)).expire(request))
        }
        compose.onNodeWithText(label(R.string.mode_unconfirmed)).performScrollTo().assertIsDisplayed()
    }
}
