package com.yin.podsdroid

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
 * 连上时只用缓存或网络定位。只在断开时短暂请求 GPS，不在使用期间跟踪位置。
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
        // 后到的事件取代上一次，立即停掉还在进行的定位。
        job?.cancel()
        job = null
        requestedAt = t
        requestedOnConnect = connected
        diagnostics.record(Event.PLACE_REQUEST, if (connected) 1 else 0)
        if (!canRecord(context)) {
            diagnostics.record(Event.PLACE_DENIED)
            log("记录位置：没有「始终允许」的位置权限")
            return null
        }
        return scope.launch {
            val request = if (connected) PlaceRequest.CONNECT else PlaceRequest.DISCONNECT
            val found = request.find(SystemClock::elapsedRealtimeNanos, ::cached, updates(request))
            val nowNs = SystemClock.elapsedRealtimeNanos()
            if (found == null || !request.accepts(found, nowNs)) {
                diagnostics.record(Event.PLACE_NONE)
                log("记录位置：没有取得符合要求的位置，保留上次记录")
                return@launch
            }
            val now = System.currentTimeMillis()
            val place = found.place(now, nowNs)
            // 立即重连时，不能用较早的缓存覆盖刚刚测到的断开位置。
            if (connected && _place.value?.at?.let { it in place.at..now } == true) return@launch
            val age = found.ageMs(nowNs)
            save(place)
            diagnostics.placeSaved(found.provider, age, found.meters.toInt())
            log("记录位置：${if (connected) "连上" else "断开"}时的已记下，来自 ${found.provider}，${age} 毫秒前，误差约 ${found.meters} 米")
        }.also { job = it }
    }

    fun clear() {
        job?.cancel()
        job = null
        save(null)
    }

    /** 控制通道关闭可能比蓝牙断开广播早几十毫秒。只等广播触发的那次定位，不自行发起请求。 */
    internal suspend fun awaitDisconnect() {
        if (requestedOnConnect || job == null) delay(250)
        if (!requestedOnConnect) job?.join()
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

    private fun Location.fix() = PlaceFix(latitude, longitude, elapsedRealtimeNanos, if (hasAccuracy()) accuracy else 0f, provider.orEmpty())

    @SuppressLint("MissingPermission")
    private suspend fun cached() = withContext(Dispatchers.IO) {
        val lm = context.getSystemService(LocationManager::class.java)
        listOf(LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it)?.fix() }.getOrNull() }
    }

    /** 单次查询也可能返回几分钟前的旧坐标。短暂监听，收到旧点后继续等，结束或取消时立即注销。 */
    @SuppressLint("MissingPermission")
    private fun updates(request: PlaceRequest) = callbackFlow {
        val lm = context.getSystemService(LocationManager::class.java)
        val listeners = request.providers.mapNotNull { provider ->
            val gps = provider == LocationManager.GPS_PROVIDER
            if (gps && !granted(context, Manifest.permission.ACCESS_FINE_LOCATION)) return@mapNotNull null
            val listener = LocationListener { location ->
                val fix = location.fix()
                val now = SystemClock.elapsedRealtimeNanos()
                if (!request.accepts(fix, now)) {
                    log("记录位置：忽略 ${fix.provider} 的定位，${fix.ageMs(now)} 毫秒前，误差约 ${fix.meters} 米")
                }
                trySend(fix)
            }
            runCatching {
                if (!lm.isProviderEnabled(provider)) return@mapNotNull null
                val options = LocationRequest.Builder(if (gps) 1_000L else 3_000L)
                    .setQuality(if (gps) LocationRequest.QUALITY_HIGH_ACCURACY else LocationRequest.QUALITY_LOW_POWER)
                    .setDurationMillis(request.timeoutMs)
                    .build()
                lm.requestLocationUpdates(provider, options, context.mainExecutor, listener)
                listener
            }.onFailure { log("定位失败（$provider）：$it") }.getOrNull()
        }
        if (listeners.isEmpty()) close()
        awaitClose {
            listeners.forEach { runCatching { lm.removeUpdates(it) } }
        }
    }

    companion object {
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
