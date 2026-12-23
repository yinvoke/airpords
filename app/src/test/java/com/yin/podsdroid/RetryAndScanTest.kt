package com.yin.podsdroid

import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.PendingControls
import com.yin.podsdroid.aap.Renew
import com.yin.podsdroid.aap.Handshakes
import com.yin.podsdroid.aap.RenewBudget
import com.yin.podsdroid.aap.micModeToReapply
import com.yin.podsdroid.ble.ScanBudget
import com.yin.podsdroid.ble.advertsHidden
import com.yin.podsdroid.firmware.Firmware
import com.yin.podsdroid.update.AppUpdate
import org.junit.Assert.*
import org.junit.Test

class RetryAndScanTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val now = 1_800_000_000_000L

    @Test fun silentChannelIsRenewedTwiceBeforeYielding() {
        val budget = RenewBudget()
        // 两个程序同时连上：第一次换会撞上对方的重试，第二次才接得通，之后必须停下来
        assertTrue(budget.take(Renew.SILENT))
        assertTrue(budget.take(Renew.SILENT))
        assertFalse(budget.take(Renew.SILENT))
        assertFalse(budget.take(Renew.SILENT))
    }

    @Test fun renewReasonsAreCountedSeparatelyAndResetTogether() {
        val budget = RenewBudget()
        assertTrue(budget.take(Renew.SILENT))
        // 没有应答用掉的次数不影响被接管后接回来一次
        assertTrue(budget.take(Renew.TAKEN))
        assertFalse(budget.take(Renew.TAKEN))
        assertTrue(budget.take(Renew.NO_BATTERY))
        assertFalse(budget.take(Renew.NO_BATTERY))
        repeat(20) { assertTrue(budget.take(Renew.USER)) }
        budget.reset()
        for (why in Renew.entries) assertTrue(budget.take(why))
    }

    @Test fun earlyConfirmationAndQuickToggleLeaveNothingToRetry() {
        val pending = PendingControls()
        val on = AapMessage.Control(Aap.Ctl.CONVERSATION_DETECT, 1, 0)
        val off = on.copy(value = 2)
        pending.register(on)
        pending.acknowledge(on.id)
        assertFalse(pending.needsRetry(on))
        pending.register(off)
        pending.acknowledge(off.id)
        assertFalse(pending.needsRetry(on))
        assertFalse(pending.needsRetry(off))
    }

    @Test fun onlyTheLatestUnconfirmedWriteCanRetry() {
        val pending = PendingControls()
        val first = AapMessage.Control(Aap.Ctl.CONVERSATION_DETECT, 1, 0)
        pending.register(first)
        assertTrue(pending.needsRetry(first))
        val newer = first.copy()
        pending.register(newer)
        pending.discard(first)
        assertFalse(pending.needsRetry(first))
        assertTrue(pending.needsRetry(newer))
        pending.discard(newer)
        assertFalse(pending.needsRetry(newer))
    }

    @Test fun choosingAutomaticDuringHandshakeOverridesSavedMic() {
        assertNull(micModeToReapply(2, 0, manuallyChanged = true))
    }

    @Test fun choosingOtherSideDuringHandshakeOverridesSavedMicEvenWithoutEcho() {
        assertNull(micModeToReapply(2, null, manuallyChanged = true))
    }

    @Test fun untouchedMicIsRestoredDuringHandshake() {
        assertEquals(2, micModeToReapply(2, 0, manuallyChanged = false))
    }

    @Test fun batterySavingScanIsOnByDefaultButNeverInCompatibilityMode() {
        assertTrue(UiState(oldSystem = false).smartScan)
        assertFalse(UiState(oldSystem = false, settings = Settings(smartScan = false)).smartScan)
        // 兼容模式的电量全靠广播：之前打开过也不算
        assertFalse(UiState(oldSystem = true, settings = Settings(smartScan = true)).smartScan)
    }

    @Test fun firmwareQueriedOnceADayAfterSuccess() {
        assertTrue(Firmware.shouldQuery(now, successAt = 0, failedAt = 0, failures = 0))
        assertFalse(Firmware.shouldQuery(now, successAt = now - 23 * hour, failedAt = 0, failures = 0))
        assertTrue(Firmware.shouldQuery(now, successAt = now - 24 * hour, failedAt = 0, failures = 0))
        // 一天内查到过：就算之前失败过也不用再查
        assertFalse(Firmware.shouldQuery(now, successAt = now - hour, failedAt = now - 2 * hour, failures = 3))
    }

    @Test fun firmwareFailuresBackOff() {
        fun due(failures: Int, ago: Long) = Firmware.shouldQuery(now, successAt = 0, failedAt = now - ago, failures = failures)
        assertFalse(due(1, 14 * minute))
        assertTrue(due(1, 15 * minute))
        assertFalse(due(2, 59 * minute))
        assertTrue(due(2, hour))
        assertFalse(due(3, 5 * hour))
        assertTrue(due(3, 6 * hour))
        // 再多次也不会超过 6 小时
        assertFalse(due(50, 5 * hour))
        assertTrue(due(50, 6 * hour))
    }

    @Test fun clockSetBackDoesNotBlockQueries() {
        assertTrue(Firmware.shouldQuery(now, successAt = now + hour, failedAt = 0, failures = 0))
        assertTrue(Firmware.shouldQuery(now, successAt = 0, failedAt = now + hour, failures = 2))
        assertFalse(AppUpdate.isFresh(now, now + hour, 12 * hour))
    }

    @Test fun updateCheckFreshness() {
        assertFalse(AppUpdate.isFresh(now, 0, 12 * hour))
        assertTrue(AppUpdate.isFresh(now, now - 11 * hour, 12 * hour))
        assertFalse(AppUpdate.isFresh(now, now - 12 * hour, 12 * hour))
    }

    @Test fun cachedUpdateIsComparedWithInstalledVersion() {
        val url = "https://example.org/app.apk"
        assertEquals(AppUpdate.Result.Available("0.6.1", "notes", url), AppUpdate.fromCache("0.6.1", "notes", url, "0.6.0"))
        assertEquals("0.6.1", AppUpdate.fromCache("0.6.1", "", url, "0.6.0-alpha")?.version)
        // 已经装上这个版本了，或者当时查到的就是"已是最新"（没有下载地址）
        assertNull(AppUpdate.fromCache("0.6.1", "notes", url, "0.6.1"))
        assertNull(AppUpdate.fromCache("0.6.1", "", "", "0.6.0"))
    }

    @Test fun onlySilentShortConnectionsCountAsDrops() {
        assertTrue(earlyDrop(gotData = false, lastedMs = 600))
        assertFalse(earlyDrop(gotData = true, lastedMs = 600))
        assertFalse(earlyDrop(gotData = false, lastedMs = EARLY_DROP_MS))
        assertFalse(earlyDrop(gotData = false, lastedMs = -1))
    }

    @Test fun scanStartsStayUnderTheSystemLimit() {
        val budget = ScanBudget(max = 4, windowMs = 30_000)
        repeat(4) { i ->
            assertEquals(0, budget.waitMs(i * 1000L))
            budget.mark(i * 1000L)
        }
        // 第 5 次要等到第 1 次满 30 秒
        assertEquals(26_000, budget.waitMs(4_000))
        assertEquals(1, budget.waitMs(29_999))
        assertEquals(0, budget.waitMs(30_000))
        budget.mark(30_000)
        assertEquals(1_000, budget.waitMs(30_000))
    }

    @Test fun advertsCountAsHiddenOnlyWhenScanningWorks() {
        // 小米 10（HyperOS 1）实测：普通扫描收到上千条 Apple 广播，耳机广播 0 条
        assertTrue(advertsHidden(appleSeen = 2600, proximitySeen = 0))
        // 一条 Apple 广播都没有：扫描本身没在工作，不是系统藏了
        assertFalse(advertsHidden(appleSeen = 0, proximitySeen = 0))
        assertFalse(advertsHidden(appleSeen = 150, proximitySeen = 3))
    }

    @Test fun repeatedHandshakeOnWorkingChannelIsNotRefusal() {
        val handshakes = Handshakes<Any>()
        val working = Any()
        handshakes.reply(working, 0)
        handshakes.reply(working, 0x85)
        assertFalse(handshakes.isRefused(working))

        val lost = Any()
        handshakes.reply(lost, 0x85)
        assertTrue(handshakes.isRefused(lost))
        assertFalse(handshakes.isRefused(working))
        handshakes.clear()
        assertFalse(handshakes.isRefused(lost))
    }
}
