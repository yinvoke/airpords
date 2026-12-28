package com.yin.podsdroid

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.yin.podsdroid.aap.*
import com.yin.podsdroid.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class UsageDisplayTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun underHalfHourOnBothEars() {
        val ear = EarBattery(time = EarTime.Left(0), byMode = List(4) { 0 })
        val state = UiState(
            aap = AapState(
                info = AapMessage.DeviceInfo("AirPods", "A3441", "Apple", null, null, null, null, null, null, null, null),
                battery = AapMessage.Battery(PodBattery(7, false), PodBattery(8, false), null),
                controls = mapOf(Aap.Ctl.LISTENING_MODE to ListeningMode.ANC.code),
            ),
            batteryTime = BatteryTime(ear, ear),
        )
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BatteryTimeCapsule(state) {}
                    BatteryTimeContent(state)
                }
            }
        }
        val short = compose.activity.getString(R.string.time_under_half_hour)
        compose.onNodeWithText(compose.activity.getString(R.string.time_both_under_half_hour)).assertIsDisplayed()
        // 双耳主数值、两条电量条、四个模式的左右耳。
        compose.onAllNodesWithText(short).assertCountEquals(12)
        compose.onAllNodesWithText(short).onFirst().assertIsDisplayed()
    }

    @Test fun moderateVolumeShowsMatchingGuidance() {
        val today = LocalDate.now()
        val day = DailyUsage(today, wearSec = 600, sessions = 1, volSum = 45000, volSamples = 600,
            volMax = 75, volTiers = intArrayOf(0, 600, 0))
        val flow = MutableStateFlow(UsageSnapshot(mapOf(today to day), today = today))
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    UsageContent(flow, true, {}, {})
                }
            }
        }
        compose.onNodeWithText(compose.activity.getString(R.string.usage_advice_moderate)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.usage_advice_good)).assertDoesNotExist()
    }
}
