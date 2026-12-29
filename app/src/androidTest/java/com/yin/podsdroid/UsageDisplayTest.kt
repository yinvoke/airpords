package com.yin.podsdroid

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.yin.podsdroid.aap.*
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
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

    @Test fun underTwentyMinutesOnBothEars() {
        val state = batteryState(leftMin = 0, rightMin = 0, leftLevel = 7, rightLevel = 8)
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BatteryTimeCapsule(state) {}
                    BatteryTimeContent(state)
                }
            }
        }
        val short = compose.activity.getString(R.string.time_under_twenty_min)
        compose.onNodeWithText(compose.activity.getString(R.string.time_both_under_twenty_min)).assertIsDisplayed()
        // 双耳主数值、两条电量条、四个模式的左右耳。
        compose.onAllNodesWithText(short).assertCountEquals(12)
        compose.onAllNodesWithText(short).onFirst().assertIsDisplayed()
    }

    @Test fun postureHidesStoredHistoryWhenOffOrUnsupportedAndReturnsAfterCalibration() {
        val today = LocalDate.now()
        val day = DailyUsage(today, posture = PostureStats(300, 120, 90, angles = PostureAngles(300, 60, 30)))
        val summary = summarizeUsage(UsageSnapshot(mapOf(today to day), today = today), UsagePeriod.WEEK)
        val connected = batteryState(30, 30).aap.copy(
            connection = AapConnection.Connected("AirPods", "test"),
            capabilities = AapMessage.Capabilities(mapOf(Aap.Cap.HEAD_GESTURES to 1)),
            ear = AapMessage.EarDetection(PodPlacement.IN_EAR, PodPlacement.IN_EAR),
        )
        val state = mutableStateOf(UiState(aap = connected))
        val live = MutableStateFlow(PostureLive())
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PostureCard(summary, state.value, live) { if (!it) live.value = PostureLive() }
                }
            }
        }
        fun node(id: Int) = compose.onNodeWithText(compose.activity.getString(id))
        fun collapsed() {
            node(R.string.posture_caption).assertExists()
            node(R.string.posture_down).assertDoesNotExist()
            node(R.string.posture_tilt).assertDoesNotExist()
            node(R.string.posture_week).assertDoesNotExist()
        }
        collapsed()
        node(R.string.posture_monitor).assertExists()
        compose.runOnIdle { live.value = PostureLive(PosturePhase.TRACKING, sampling = true) }
        node(R.string.posture_week).assertExists()
        compose.runOnIdle { live.value = PostureLive(PosturePhase.TRACKING) }
        node(R.string.posture_week).assertExists()
        node(R.string.posture_monitor).performScrollTo().performClick()
        collapsed()
        compose.runOnIdle {
            live.value = PostureLive(PosturePhase.TRACKING)
            state.value = UiState(aap = connected.copy(info = connected.info!!.copy(modelNumber = "A2564")))
        }
        collapsed()
        node(R.string.posture_unsupported).assertIsDisplayed()
        node(R.string.posture_monitor).assertDoesNotExist()
        compose.runOnIdle { state.value = UiState(aap = connected.copy(capabilities = null)) }
        node(R.string.posture_unconfirmed).assertIsDisplayed()
        node(R.string.posture_monitor).assertDoesNotExist()
        compose.runOnIdle {
            state.value = UiState(oldSystem = true, linked = true, aap = AapState(connection = AapConnection.Failed(true, null)))
        }
        node(R.string.posture_limited).assertIsDisplayed()
        node(R.string.posture_unsupported).assertDoesNotExist()
        compose.runOnIdle { state.value = UiState(aap = connected) }
        node(R.string.posture_week).assertExists()
        val enabled = Settings(postureEnabled = true, postureCalibrated = true)
        val removed = connected.copy(ear = AapMessage.EarDetection(PodPlacement.OUT_OF_EAR, PodPlacement.OUT_OF_EAR))
        compose.runOnIdle {
            live.value = PostureLive()
            state.value = UiState(aap = connected, settings = enabled)
        }
        val chart = compose.onNodeWithContentDescription(compose.activity.getString(R.string.posture_tilt))
        val chartBottom = chart.getUnclippedBoundsInRoot().bottom
        assertTrue(chartBottom < node(R.string.posture_monitor).getUnclippedBoundsInRoot().top)
        assertTrue(chartBottom < node(R.string.posture_calibrate).getUnclippedBoundsInRoot().top)
        compose.runOnIdle { state.value = UiState(aap = removed, settings = enabled) }
        node(R.string.posture_week).assertExists()
        node(R.string.posture_status_not_worn).assertDoesNotExist()
        compose.runOnIdle { state.value = UiState(settings = enabled) }
        node(R.string.posture_week).assertExists()
        compose.runOnIdle { state.value = UiState(aap = connected.copy(capabilities = null), settings = enabled) }
        node(R.string.posture_week).assertExists()
        compose.runOnIdle { state.value = UiState(aap = removed, settings = enabled.copy(postureEnabled = false)) }
        collapsed()
        node(R.string.posture_monitor).assertHasClickAction()
    }

    @Test fun twentyMinuteStepsDisplayWithoutExtraRounding() {
        val state = batteryState(
            leftMin = 140,
            rightMin = 100,
            leftModes = listOf(240, 200, 140, 140),
            rightModes = listOf(220, 160, 100, 100),
        )
        val fullCharge = FullChargeInfo(
            leftByMode = listOf(1200, 1180, 1140, 1180),
            rightByMode = listOf(1140, 1100, 1080, 1100),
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
        // 主页胶囊满 1 小时保留一位小数（140 分钟 -> 2.3 小时，100 分钟 -> 1.7 小时）
        val capsuleLeft = res.getString(R.string.time_hours_compact, "2.3").replace(' ', '\u00a0')
        val capsuleRight = res.getString(R.string.time_hours_compact, "1.7").replace(' ', '\u00a0')
        compose.onNodeWithText(capsuleLeft, substring = true).assertIsDisplayed()
        compose.onNodeWithText(capsuleRight, substring = true).assertIsDisplayed()
        // 详情页保留完整 20 分钟一档（2 小时 20 分 / 1 小时 40 分）
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 2, 20)).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 1, 40)).onFirst().assertIsDisplayed()
        // 整小时省略分钟（240 分钟 -> 4 小时），搭配 3 小时 40 分
        compose.onAllNodesWithText(res.getString(R.string.time_hours, "4")).onFirst().performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 3, 40)).onFirst().performScrollTo().assertIsDisplayed()
        // AirPods Max 满电续航：19 小时 40 分 / 18 小时 20 分
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 19, 40)).onFirst().performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_hours_minutes, 18, 20)).onFirst().performScrollTo().assertIsDisplayed()
    }

    @Test fun underOneHourTwentyMinuteStepsDisplayWithoutExtraRounding() {
        val state = batteryState(leftMin = 40, rightMin = 20, leftLevel = 14, rightLevel = 8)
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BatteryTimeCapsule(state) {}
                    BatteryTimeContent(state)
                }
            }
        }
        val res = compose.activity
        compose.onAllNodesWithText(res.getString(R.string.time_minutes, 40)).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_minutes, 20)).onFirst().assertIsDisplayed()
    }

    @Test fun singleUnderTwentyMinutesDisplaysSeparately() {
        val state = batteryState(leftMin = 20, rightMin = 0, leftLevel = 9, rightLevel = 4)
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BatteryTimeCapsule(state) {}
                    BatteryTimeContent(state)
                }
            }
        }
        val res = compose.activity
        compose.onNodeWithText(res.getString(R.string.time_both_under_twenty_min)).assertDoesNotExist()
        compose.onAllNodesWithText(res.getString(R.string.time_minutes, 20)).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(res.getString(R.string.time_under_twenty_min)).onFirst().assertIsDisplayed()
    }

    @Test fun volumeSummaryUsesPersonalBaselineWithoutFixedThresholdWarning() {
        val today = LocalDate.now()
        val days = mapOf(
            today.minusDays(3) to DailyUsage(today.minusDays(3), wearSec = 1800, sessions = 1, volSum = 50L * 1800, volSamples = 1800, volMax = 55),
            today.minusDays(2) to DailyUsage(today.minusDays(2), wearSec = 1800, sessions = 1, volSum = 50L * 1800, volSamples = 1800, volMax = 55),
            today.minusDays(1) to DailyUsage(today.minusDays(1), wearSec = 1800, sessions = 1, volSum = 50L * 1800, volSamples = 1800, volMax = 55),
            today to DailyUsage(today, wearSec = 1800, sessions = 1, volSum = 74L * 1800, volSamples = 1800, volMax = 80),
        )
        val flow = MutableStateFlow(UsageSnapshot(days, today = today))
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    UsageContent(flow, true, {}, {})
                }
            }
        }
        val res = compose.activity
        // 切到「今日」：今日 74% 比个人历史均值 56% 高 18%，显示独立使用小结
        compose.onNode(hasText(res.getString(R.string.usage_period_day)) and hasClickAction()).performClick()
        compose.onNodeWithText(res.getString(R.string.usage_advice_higher_vol, res.getString(R.string.usage_summary_day_name), 74, 18)).performScrollTo().assertIsDisplayed()
        // 点击右侧「平均音量」KPI 卡联动切换到音量趋势图，显示个人平时均值参考线
        compose.onNodeWithText(res.getString(R.string.usage_card_volume)).performScrollTo().performClick()
        compose.onNodeWithText(res.getString(R.string.usage_vol_baseline_line, 56)).performScrollTo().assertIsDisplayed()
        // 切回 7 天后点击趋势图选中某天，再点「总览」复位
        compose.onNode(hasText(res.getString(R.string.usage_period_week)) and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithContentDescription(res.getString(R.string.usage_card_volume)).performScrollTo().performTouchInput { click(center) }
        compose.onNodeWithText(res.getString(R.string.usage_back_overview)).assertIsDisplayed().performClick()
        compose.onNodeWithText(res.getString(R.string.usage_back_overview)).assertDoesNotExist()
    }

    @Test fun monthlyHistorySupportsDraggingAndShowsPreviousPeriodWithoutMixingDays() {
        val today = LocalDate.of(2026, 12, 29)
        val days = (0 until 90).associate { i ->
            val date = today.minusDays(i.toLong())
            val recent = i < 30
            val pose = PostureStats(1000, if (recent) 600 else 300, 500,
                angles = if (recent) PostureAngles(1000, 400, 100, 21000, 5000)
                else PostureAngles(1000, 200, 300, 12000, -3000))
            date to DailyUsage(date, wearSec = if (recent) 2400 else 1200, posture = pose)
        }
        val flow = MutableStateFlow(UsageSnapshot(days, today = today))
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    UsageContent(flow, true, {}, {}) { PostureTrends(it) }
                }
            }
        }
        val res = compose.activity
        fun control(id: Int) = compose.onNodeWithContentDescription(res.getString(id))
        compose.onNodeWithText(res.getString(R.string.usage_period_month)).performClick()
        control(R.string.usage_card_time).performScrollTo().performTouchInput { swipe(centerRight, centerLeft, 400) }
        compose.onNodeWithText("11/30 ·", substring = true).assertExists()
        control(R.string.usage_older).performScrollTo().performClick()
        control(R.string.usage_older).performClick()
        control(R.string.usage_older).assertIsNotEnabled()
        control(R.string.usage_newer).performClick()
        control(R.string.usage_newer).performClick()
        control(R.string.usage_newer).assertIsNotEnabled()
        val expectedSummary = res.getString(R.string.posture_month_worse) +
            res.getString(R.string.posture_summary_sep_major) +
            res.getString(R.string.posture_down_often) +
            res.getString(R.string.posture_summary_sep_minor) +
            res.getString(R.string.posture_tilt_left_more) +
            res.getString(R.string.posture_summary_end)
        compose.onNodeWithText(expectedSummary).performScrollTo().assertIsDisplayed()
        control(R.string.posture_tilt).performScrollTo().performTouchInput { swipe(centerRight, centerLeft, 400) }
        control(R.string.posture_down).assert(SemanticsMatcher("date") {
            it.config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription].startsWith("11/30")
        })
        control(R.string.posture_down).performScrollTo().performTouchInput { swipe(centerLeft, centerRight, 400) }
        compose.onNodeWithText("12/29 ·", substring = true).assertExists()
    }

    @Test fun postureSummaryOmitsSteadyCenterAndPraisesImprovement() {
        val today = LocalDate.of(2026, 12, 29)
        fun snapshot(prevTiltPerSec: Int): UsageSnapshot {
            val days = (0 until 60).associate { i ->
                val d = today.minusDays(i.toLong())
                val recent = i < 30
                val tiltSum = if (recent) 0 else prevTiltPerSec * 1000
                val pose = PostureStats(
                    trackedSec = 1000,
                    downSec = 200,
                    tiltSec = if (recent) 0 else 400,
                    angles = PostureAngles(1000, if (recent) 0 else 400, 0, 12000, tiltSum),
                )
                d to DailyUsage(d, wearSec = 1800, posture = pose)
            }
            return UsageSnapshot(days, today = today)
        }
        val summaryState = mutableStateOf(summarizeUsage(snapshot(prevTiltPerSec = 0), UsagePeriod.MONTH))
        compose.setContent {
            PodsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PostureTrends(summaryState.value)
                }
            }
        }
        val res = compose.activity
        // 一直居中：完全不提及居中或夸奖
        val steadyExpected = res.getString(R.string.posture_month_same) +
            res.getString(R.string.posture_summary_sep_major) +
            res.getString(R.string.posture_down_rare) +
            res.getString(R.string.posture_summary_end)
        compose.onNodeWithText(steadyExpected).assertIsDisplayed()
        compose.onNodeWithText(res.getString(R.string.posture_tilt_straightened), substring = true).assertDoesNotExist()

        // 前 30 天偏左（5°），最近 30 天端正居中：夸一下
        compose.runOnIdle { summaryState.value = summarizeUsage(snapshot(prevTiltPerSec = 5), UsagePeriod.MONTH) }
        compose.onNodeWithText(res.getString(R.string.posture_tilt_straightened), substring = true).assertIsDisplayed()
    }
}
