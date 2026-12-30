package com.yin.podsdroid

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.yin.podsdroid.aap.*
import com.yin.podsdroid.react.HeadLive
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.ui.PodsActions
import com.yin.podsdroid.ui.PodsScreen
import com.yin.podsdroid.ui.PodsTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FeedbackControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val address = "test-ear"
    private val state = mutableStateOf(UiState(aap = AapState(
        connection = AapConnection.Connected("AirPods", address),
        capabilities = AapMessage.Capabilities(mapOf(Aap.Cap.HEAD_GESTURES to 1)),
        info = AapMessage.DeviceInfo("AirPods", "A3441", "Apple", null, null, null, null, null, null, null, null),
        controls = mapOf(Aap.Ctl.LISTENING_MODE to ListeningMode.TRANSPARENCY.code),
    )))
    private val taps = mutableListOf<ListeningMode>()
    private val posture = MutableStateFlow(PostureLive())
    private val controls = mutableListOf<Pair<Int, Int>>()
    private val actions = PodsActions(
        reconnect = {}, listeningMode = { _, target, _ ->
            taps.add(target)
            state.value = state.value.copy(aap = state.value.aap.requestMode(target))
        },
        modeShown = {}, ignoredModeTap = { _, _ -> }, control = { id, v, _ -> controls.add(id to v) },
        eq = { _, _, _ -> }, rename = {}, find = { false }, clearLogs = {}, feedbackSnapshot = { error("unused") },
        batteryNotification = {}, connectPopup = {}, lowBattery = {}, debug = {}, hideRecents = {},
        smartScan = {}, batteryTime = {}, dismissLimited = {}, checkUpdate = {}, reset = {},
        ringCase = {}, prepareCase = {}, recordPlace = {}, resolvePlaceName = {},
        homeLayout = {}, headGestures = {}, practiceHead = {}, headLearned = {},
        monitorPosture = { posture.value = if (it) PostureLive(PosturePhase.CHECKING) else PostureLive() },
        calibratePosture = {
            assertEquals(PosturePhase.READY, posture.value.phase)
            posture.value = PostureLive(PosturePhase.LEVEL)
        },
    )

    private fun render() {
        val logs = MutableStateFlow(emptyList<String>())
        val head = MutableStateFlow(HeadLive())
        compose.setContent { PodsTheme { PodsScreen(state.value, logs, head, actions, true, posture = posture) {} } }
    }

    private fun label(id: Int) = compose.activity.getString(id)
    private fun tap(id: Int) = compose.onNodeWithText(label(id)).performScrollTo().performClick()

    private fun openUsageWithHeadphones() {
        state.value = state.value.copy(aap = state.value.aap.copy(
            ear = AapMessage.EarDetection(PodPlacement.IN_EAR, PodPlacement.IN_EAR),
        ))
        render()
        tap(R.string.page_usage)
    }

    private fun checkMotion() {
        val title = label(R.string.posture_monitor)
        compose.onNodeWithText(title).performScrollTo().performClick().assertTextEquals(title)
        compose.onNodeWithText(label(R.string.checking)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(label(R.string.usage_off)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.posture_prepare)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.posture_start)).assertDoesNotExist()
    }

    @Test fun unavailableMotionNeverOpensCalibrationAndCanBeRetriedOrCancelled() {
        openUsageWithHeadphones()
        val title = label(R.string.posture_monitor)
        val toggle = compose.onNodeWithText(title)
        toggle.assertTextEquals(title)
        checkMotion()
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.NO_DATA) }
        toggle.performScrollTo().assertIsDisplayed().assertTextEquals(title, label(R.string.posture_no_data))
        compose.onNodeWithText(label(R.string.posture_start)).assertDoesNotExist()
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.RETRY) }
        toggle.assertTextEquals(title, label(R.string.posture_retry))
        checkMotion()
        tap(R.string.posture_monitor)
        compose.runOnIdle { assertEquals(PosturePhase.OFF, posture.value.phase) }
        checkMotion()
        compose.onNodeWithContentDescription(label(R.string.back)).performClick()
        compose.runOnIdle { assertEquals(PosturePhase.OFF, posture.value.phase) }
    }

    @Test fun leavingPreparationRequiresANewCheck() {
        openUsageWithHeadphones()
        checkMotion()
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.READY) }
        compose.onNodeWithText(label(R.string.posture_prepare)).assertIsDisplayed()
        compose.onNodeWithContentDescription(label(R.string.back)).performClick()
        compose.runOnIdle { assertEquals(PosturePhase.OFF, posture.value.phase) }
        checkMotion()
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.READY) }
        compose.onNodeWithText(label(R.string.posture_start)).assertExists()
        // 摘戴、换耳或断连时仓库会停止本次监测。
        compose.runOnIdle { posture.value = PostureLive() }
        compose.onNodeWithText(label(R.string.posture_start)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.posture_monitor)).assertExists()
    }

    @Test fun postureGuideReturnsToUsageAndLeavesTrackingOnOnlyAfterSuccess() {
        openUsageWithHeadphones()
        // 中文横轴也叫「今日」，只点击周期选择器。
        compose.onNode(hasText(label(R.string.usage_period_day)) and hasClickAction()).performScrollTo().performClick()
        checkMotion()
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.READY) }
        tap(R.string.posture_start)
        compose.onNodeWithText(compose.activity.getString(R.string.posture_countdown, 3)).assertIsDisplayed()
        compose.onNodeWithContentDescription(label(R.string.back)).performClick()
        compose.waitForIdle()
        assertFalse(posture.value.active)
        checkMotion()
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.READY) }
        tap(R.string.posture_start)
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.BOW) }
        compose.onNodeWithText(label(R.string.posture_bow)).assertIsDisplayed()
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.LEFT) }
        compose.onNodeWithText(label(R.string.posture_left_title)).assertIsDisplayed()
        compose.runOnIdle { posture.value = PostureLive(PosturePhase.TRACKING) }
        compose.onNodeWithText(label(R.string.posture_done)).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2_500)
        compose.onNodeWithText(label(R.string.posture_monitor)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(label(R.string.usage_trend_day)).assertExists()
        tap(R.string.posture_monitor)
        compose.waitForIdle()
        assertFalse(posture.value.active)
    }

    @After fun cleanup() {
        compose.activity.getSharedPreferences("pods", android.content.Context.MODE_PRIVATE)
            .edit().remove("ctl_$address").apply()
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
