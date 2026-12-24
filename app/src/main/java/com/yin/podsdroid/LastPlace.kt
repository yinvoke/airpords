package com.yin.podsdroid

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 上次用耳机时手机在哪。[at] 是当时的时间（毫秒），[name] 是查到的地名 */
data class Place(val lat: Double, val lon: Double, val at: Long, val name: String? = null) {
    fun coordinates(): String = String.format(Locale.ROOT, "%.5f, %.5f", lat, lon)

    fun encode(): String = "$lat,$lon,$at"

    companion object {
        fun decode(s: String?, name: String?): Place? {
            val p = s?.split(',') ?: return null
            if (p.size != 3) return null
            val lat = p[0].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
            val lon = p[1].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
            return Place(lat, lon, p[2].toLongOrNull() ?: return null, name)
        }
    }
}

/**
 * 记下上次用耳机的地方：耳机连上手机时记一次，断开时再记一次，后一次盖掉前一次。
 * 断开那次可能取不到位置，或者 App 已经被系统清掉，这时至少还有连上时的。
 * 只在这两个时刻各取一次，不持续定位，也不开 GPS：
 * 先用系统里现成的，没有再用 Wi-Fi 和基站定位一次。
 */
class LastPlace(
    private val context: Context,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val diagnostics: Diagnostics,
) {
    private val _place = MutableStateFlow(prefs.place())
    val place: StateFlow<Place?> = _place.asStateFlow()

    private var job: Job? = null
    private var requestedAt = 0L
    private var requestedOnConnect = false

    /**
     * 连上（[connected]）或断开时调用。同一个消息会从两条路过来（见 BluetoothReceiver），
     * 后到的那条拿到同一个任务，不重复定位
     */
    fun record(connected: Boolean): Job? {
        if (!prefs.settings.value.recordPlace) return null
        val t = SystemClock.elapsedRealtime()
        if (job != null && samePlaceEvent(requestedOnConnect, requestedAt, connected, t)) return job
        requestedAt = t
        requestedOnConnect = connected
        diagnostics.record(Event.PLACE_REQUEST, if (connected) 1 else 0)
        if (!canRecord(context)) {
            diagnostics.record(Event.PLACE_DENIED)
            log("记录位置：没有「始终允许」的位置权限")
            return null
        }
        // 刚连上就断开：连上那次还没定位完的话不要了，免得它后写进去，盖掉断开的
        job?.cancel()
        return scope.launch {
            val at = System.currentTimeMillis()
            val found = withContext(Dispatchers.IO) { recent() } ?: withTimeoutOrNull(LOCATE_MS) { locate() }
            if (found == null) {
                // 取不到就保留上一次的：界面上带着时间，不会被当成这一次的
                diagnostics.record(Event.PLACE_NONE)
                log("记录位置：这次没取到位置")
                return@launch
            }
            diagnostics.record(Event.PLACE_SAVED, if (found.hasAccuracy()) found.accuracy.toInt() else null)
            log("记录位置：${if (connected) "连上" else "断开"}时的已记下，误差约 ${found.accuracy.toInt()} 米，来自 ${found.provider}")
            save(Place(found.latitude, found.longitude, at))
        }.also { job = it }
    }

    fun clear() {
        job?.cancel()
        save(null)
    }

    private fun save(p: Place?) {
        prefs.savePlace(p)
        _place.value = p
    }

    /** 还没有地名时查一次，用的是手机系统自带的地名服务。主页和「查找」页要显示时才查 */
    fun resolveName() {
        val p = _place.value ?: return
        if (p.name != null || !Geocoder.isPresent()) return
        scope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    @Suppress("DEPRECATION") // 新接口要 Android 13，这里已经在后台线程
                    Geocoder(context, Locale.getDefault()).getFromLocation(p.lat, p.lon, 1)?.firstOrNull()?.let(::placeName)
                }.onFailure { log("查地名失败: $it") }.getOrNull()
            } ?: return@launch
            if (_place.value == p) save(p.copy(name = name))
        }
    }

    @SuppressLint("MissingPermission")
    private fun recent(): Location? {
        val lm = context.getSystemService(LocationManager::class.java)
        val now = SystemClock.elapsedRealtimeNanos()
        return runCatching {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }
                .filter { now - it.elapsedRealtimeNanos < RECENT_NS && it.hasAccuracy() && it.accuracy <= GOOD_METERS }
                .minByOrNull { it.accuracy }
        }.getOrNull()
    }

    private suspend fun locate(): Location? {
        val lm = context.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        return providers.firstNotNullOfOrNull { locate(lm, it) }
    }

    @SuppressLint("MissingPermission")
    private suspend fun locate(lm: LocationManager, provider: String): Location? = suspendCancellableCoroutine { c ->
        val signal = CancellationSignal()
        c.invokeOnCancellation { signal.cancel() }
        val request = LocationRequest.Builder(0).setQuality(LocationRequest.QUALITY_LOW_POWER).setDurationMillis(PROVIDER_MS).build()
        runCatching {
            lm.getCurrentLocation(provider, request, signal, context.mainExecutor) { if (c.isActive) c.resume(it) }
        }.onFailure {
            log("定位失败（$provider）: $it")
            if (c.isActive) c.resume(null)
        }
    }

    companion object {
        private const val LOCATE_MS = 8_000L
        private const val PROVIDER_MS = 5_000L
        private const val RECENT_NS = 120_000_000_000L
        private const val GOOD_METERS = 200f

        fun hasForeground(context: Context) =
            granted(context, Manifest.permission.ACCESS_FINE_LOCATION) || granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

        /** 耳机连上、断开时 App 多半在后台，要「始终允许」才取得到位置 */
        fun canRecord(context: Context) =
            hasForeground(context) && granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

        private fun granted(context: Context, permission: String) =
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

        /** 地名服务给的整行地址；国家和邮编对找耳机没用，去掉 */
        internal fun placeName(a: Address): String? = shortAddress(
            a.getAddressLine(0) ?: listOfNotNull(a.locality, a.subLocality, a.thoroughfare).joinToString(""),
            a.countryName, a.postalCode,
        )

        /**
         * 在手机上的地图 App 里打开。记下的是国际坐标（WGS-84），国内地图用的是偏移过的坐标，
         * 所以高德、百度用它们自己的链接，注明坐标类型，由它们换算；都没装再交给系统选。
         */
        fun openMap(context: Context, p: Place, label: String): Boolean {
            val name = Uri.encode(label)
            return listOf(
                "androidamap://viewMap?sourceApplication=AirPords&poiname=$name&lat=${p.lat}&lon=${p.lon}&dev=1",
                "baidumap://map/marker?location=${p.lat},${p.lon}&title=$name&content=$name&coord_type=wgs84&src=com.yin.podsdroid",
                "geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}($name)",
            ).any { uri ->
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            }
        }
    }
}

private const val SAME_EVENT_MS = 15_000L

/** 是不是同一次连上或断开报了两遍。连上之后紧跟着断开是两件事，都要记 */
internal fun samePlaceEvent(lastConnected: Boolean, lastAt: Long, connected: Boolean, now: Long): Boolean =
    lastConnected == connected && now - lastAt < SAME_EVENT_MS

/** 紧挨着重复的一段。至少四个字才算，免得误伤「宝宝」「88 88」这类 */
private val REPEATED = Regex("""(\D{4,})\1""")

internal fun shortAddress(line: String, country: String?, postalCode: String?): String? {
    var s = line
    if (!postalCode.isNullOrBlank()) s = s.replace(postalCode, "")
    // 谷歌的中文地址末尾写着「邮政编码: 123456」，号码去掉后这几个字也不留
    s = s.replace(Regex("""\s*邮政编码[:：]?\s*"""), "")
    if (!country.isNullOrBlank()) s = s.replace(country, "")
    // 小米的地名服务会把园区名连写两遍：「示例科技园示例科技园4期」
    s = s.replace(REPEATED, "$1")
    return s.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }
}
