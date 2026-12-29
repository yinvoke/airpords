package com.yin.podsdroid

import android.location.LocationManager.GPS_PROVIDER
import android.location.LocationManager.NETWORK_PROVIDER
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

/** 用开机以来的时间判断新旧，避免手机校时影响定位。 */
internal data class PlaceFix(
    val lat: Double, val lon: Double, val measuredNs: Long, val meters: Float, val provider: String,
) {
    fun ageMs(nowNs: Long) = (nowNs - measuredNs) / 1_000_000

    /** 记录采样时刻，避免把从缓存读到的点标成刚刚测得。 */
    fun place(nowMs: Long, nowNs: Long) = Place(lat, lon, nowMs - ageMs(nowNs))
}

internal enum class PlaceRequest(
    val providers: List<String>,
    val timeoutMs: Long,
    private val maxAgeNs: Long,
    private val maxMeters: Float,
) {
    CONNECT(listOf(NETWORK_PROVIDER), 5_000, 120_000_000_000, 200f),
    DISCONNECT(listOf(GPS_PROVIDER, NETWORK_PROVIDER), 8_000, 10_000_000_000, 35f);

    fun accepts(fix: PlaceFix, nowNs: Long): Boolean =
        fix.measuredNs > 0 && nowNs - fix.measuredNs in 0..maxAgeNs &&
            fix.meters > 0 && fix.meters <= maxMeters &&
            fix.lat in -90.0..90.0 && fix.lon in -180.0..180.0

    private fun best(fixes: List<PlaceFix>, nowNs: Long, startedNs: Long = 0) =
        fixes.filter { accepts(it, nowNs) }.minWithOrNull(
            compareBy<PlaceFix> { it.measuredNs < startedNs }.thenBy { it.meters }.thenByDescending { it.measuredNs }
        )

    /** 只在连上时读缓存。断开时两个来源共用一个短窗口，室内等不到 GPS 也能用同期网络定位。 */
    suspend fun find(
        nowNs: () -> Long,
        cached: suspend () -> List<PlaceFix>,
        updates: Flow<PlaceFix>,
    ): PlaceFix? {
        if (this == CONNECT) best(cached(), nowNs())?.let { return it }
        val startedNs = nowNs()
        val candidates = mutableListOf<PlaceFix>()
        withTimeoutOrNull(timeoutMs) {
            updates.firstOrNull { fix ->
                if (!accepts(fix, nowNs())) return@firstOrNull false
                candidates.add(fix)
                // 断开后新测的点达到 10 米就提前关 GPS。系统回放的旧点不能让请求提前结束。
                this@PlaceRequest == CONNECT || (fix.measuredNs >= startedNs && fix.meters <= 10f)
            }
        }
        // 等 GPS 时先到的点可能已经过期。重新筛一次，优先选请求之后新测的点。
        return best(candidates, nowNs(), startedNs)
    }
}
