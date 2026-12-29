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

    private fun batteryState(
        leftMin: Int,
        rightMin: Int,
        leftLevel: Int = 50,
        rightLevel: Int = 45,
        leftModes: List<Int> = List(4) { leftMin },
        rightModes: List<Int> = List(4) { rightMin },
        modelNumber: String = "A3441",
    ) = UiState(
        aap = AapState(
            info = AapMessage.DeviceInfo("AirPods", modelNumber, "Apple", null, null, null, null, null, null, null, null),
            battery = AapMessage.Battery(PodBattery(leftLevel, false), PodBattery(rightLevel, false), null),
            controls = mapOf(Aap.Ctl.LISTENING_MODE to ListeningMode.ANC.code),
        ),
        batteryTime = BatteryTime(
            left = EarBattery(time = EarTime.Left(leftMin), byMode = leftModes),
            right = EarBattery(time = EarTime.Left(rightMin), byMode = rightModes),
        ),
    )

    @Test fun underTenMinutesOnBothEars() {
        val state = batteryState(leftMin = 0, rightMin = 0, leftLevel = 7, rightLevel = 8)
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BatteryTimeCapsule(state) {}
                    BatteryTimeContent(state)
                }
            }
        }
        val short = compose.activity.getString(R.string.time_under_ten_min)
        compose.onNodeWithText(compose.activity.getString(R.string.time_both_under_ten_min)).assertIsDisplayed()
        // 双耳主数值、两条电量条、四个模式的左右耳。
        compose.onAllNodesWithText(short).assertCountEquals(12)
        compose.onAllNodesWithText(short).onFirst().assertIsDisplayed()
    }

    @Test fun quarterHourAndTenMinuteEstimatesDisplayWithoutExtraRounding() {
        val state = batteryState(
            leftMin = 135,
            rightMin = 105,
            leftModes = listOf(180, 270, 135, 135),
            rightModes = listOf(120, 285, 105, 105),
        )
        val fullCharge = FullChargeInfo(
            leftByMode = listOf(1185, 1140, 1110, 1185),
            rightByMode = listOf(1110, 1080, 1050, 1110),
            supportsAnc = true,
            rough = false,
        )
        val flow = MutableStateFlow(UsageSnapshot(emptyMap(), today = LocalDate.now(), fullCharge = fullCharge))
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BatteryTimeCapsule(state) {}
                    BatteryTimeContent(state)
                    BatteryHealthContent(state, flow) {}
                }
            }
        }
        val res = compose.activity
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 2, 15)).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 1, 45)).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 4, 30)).onFirst().performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 4, 45)).onFirst().performScrollTo().assertIsDisplayed()
        // 整小时省略分钟（180 分钟 -> 3 小时，120 分钟 -> 2 小时）
        compose.onAllNodesWithText(res.getString(R.string.time_hours, "3")).onFirst().performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_hours, "2")).onFirst().performScrollTo().assertIsDisplayed()
        // AirPods Max 满电续航：19 小时 45 分 / 18 小时 30 分
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 19, 45)).onFirst().performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 18, 30)).onFirst().performScrollTo().assertIsDisplayed()
    }

    @Test fun lastHourTenMinuteStepsDisplayWithoutExtraRounding() {
        val state = batteryState(leftMin = 20, rightMin = 10, leftLevel = 12, rightLevel = 7)
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BatteryTimeCapsule(state) {}
                    BatteryTimeContent(state)
                }
            }
        }
        val res = compose.activity
        compose.onAllNodesWithText(res.getString(R.string.time_minutes, 20)).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_minutes, 10)).onFirst().assertIsDisplayed()
    }

    @Test fun lastHourAndSingleUnderTenMinutesDisplaySeparately() {
        val state = batteryState(leftMin = 0, rightMin = 10, leftLevel = 4, rightLevel = 9)
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BatteryTimeCapsule(state) {}
                    BatteryTimeContent(state)
                }
            }
        }
        val res = compose.activity
        compose.onNodeWithText(res.getString(R.string.time_both_under_ten_min)).assertDoesNotExist()
        compose.onAllNodesWithText(res.getString(R.string.time_under_ten_min)).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_minutes, 10)).onFirst().assertIsDisplayed()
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
