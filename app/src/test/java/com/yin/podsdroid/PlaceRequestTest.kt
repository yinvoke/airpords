package com.yin.podsdroid

import android.location.LocationManager.GPS_PROVIDER
import android.location.LocationManager.NETWORK_PROVIDER
import com.yin.podsdroid.feedback.Diagnostics
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaceRequestTest {
    private val connect = PlaceRequest.CONNECT
    private val disconnect = PlaceRequest.DISCONNECT

    private fun TestScope.nowNs() = (600_000L + currentTime) * 1_000_000

    private fun TestScope.fix(meters: Float, ageMs: Long = 0, provider: String = NETWORK_PROVIDER) =
        PlaceFix(12.0, 34.0, nowNs() - ageMs * 1_000_000, meters, provider)

    private suspend fun TestScope.disconnected(updates: Flow<PlaceFix>) =
        disconnect.find({ nowNs() }, { error("断开时不能走缓存捷径") }, updates)

    @Test fun onlyDisconnectRequestsGpsAndItDoesSoOnce() {
        assertEquals(listOf(NETWORK_PROVIDER), connect.providers)
        assertEquals(listOf(GPS_PROVIDER, NETWORK_PROVIDER), disconnect.providers)
    }

    @Test fun connectionUsesCacheBeforeNetworkAndValidatesBoth() = runTest {
        val recent = fix(35f, 90_000)
        val stale = fix(5f, 419_000)
        assertEquals(recent, connect.find({ nowNs() }, { listOf(stale, recent) }, flow { error("有缓存时不定位") }))
        val network = fix(30f)
        assertEquals(network, connect.find({ nowNs() }, { listOf(stale) }, flowOf(stale, fix(300f), network)))
        assertNull(connect.find({ nowNs() }, { emptyList() }, flowOf(stale)))
    }

    @Test fun staleSubwayPointDoesNotEndRequestAndAccurateGpsStopsItEarly() = runTest {
        var stopped = false
        val result = disconnected(flow {
            try {
                // 真机的融合定位在断开后立即回放了约 419 秒前的网络位置，标称精度 35 米。
                emit(fix(35f, 419_000, "fused"))
                emit(fix(30f))
                delay(1_200)
                emit(fix(7f, provider = GPS_PROVIDER))
                awaitCancellation()
            } finally {
                stopped = true
            }
        })
        assertEquals(fix(7f, provider = GPS_PROVIDER), result)
        assertEquals(1_200L, currentTime)
        assertTrue(stopped)
    }

    @Test fun disconnectChecksTenSecondsAndAccuracyIndependently() = runTest {
        val edge = fix(35f, 10_000)
        assertTrue(disconnect.accepts(edge, nowNs()))
        assertFalse(disconnect.accepts(edge.copy(measuredNs = edge.measuredNs - 1, meters = 1f), nowNs()))
        assertFalse(disconnect.accepts(fix(1f, -1), nowNs()))
        for (meters in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, 35.1f, 200f)) {
            assertFalse(disconnect.accepts(fix(meters), nowNs()))
        }
    }

    @Test fun newGpsWinsOverAnApparentlyMoreAccurateCachedPoint() = runTest {
        val fresh = fix(8f, provider = GPS_PROVIDER)
        assertEquals(fresh, disconnected(flowOf(fix(3f, 9_000, GPS_PROVIDER), fresh)))
    }

    @Test fun savedTimeIsMeasurementTimeAndDiagnosticsExcludeLocationDetails() = runTest {
        val cached = fix(30f, ageMs = 65_000)
        assertEquals(935_000L, cached.place(nowMs = 1_000_000, nowNs = nowNs()).at)
        val diagnostics = Diagnostics()
        diagnostics.placeSaved(cached.provider, cached.ageMs(nowNs()), cached.meters.toInt())
        diagnostics.placeSaved("private detail", 50, 5)
        val text = diagnostics.snapshot()
        assertTrue("PLACE_SAVED 30 source=network ageMs=65000" in text)
        assertTrue("PLACE_SAVED 5 source=other ageMs=50" in text)
        assertFalse("private detail" in text)
    }

    @Test fun waitingForGpsCannotMakeAnExpiredPointLookCurrent() = runTest {
        val result = disconnected(flow {
            emit(fix(4f, ageMs = 5_000, provider = GPS_PROVIDER))
            emit(fix(35f))
            delay(2_000)
            emit(fix(30f))
            awaitCancellation()
        })
        assertEquals(8_000L, currentTime)
        assertEquals(fix(30f, ageMs = 6_000), result)
    }

    @Test fun noAcceptableFixByDeadlineLeavesPreviousRecordAlone() = runTest {
        val result = disconnected(flow {
            emit(fix(35f, 419_000))
            emit(fix(100f))
            delay(8_001)
            emit(fix(3f, provider = GPS_PROVIDER))
        })
        assertNull(result)
        assertEquals(8_000L, currentTime)
    }

    @Test fun cancellingDisconnectStopsUpdatesAndDoesNotReturnFallback() = runTest {
        var stopped = false
        val job = async {
            disconnected(flow {
                try {
                    emit(fix(30f))
                    awaitCancellation()
                } finally {
                    stopped = true
                }
            })
            fail("取消后不能保存任何位置")
        }
        runCurrent()
        job.cancelAndJoin()
        assertTrue(stopped)
    }
}
