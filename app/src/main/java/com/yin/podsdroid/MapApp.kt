package com.yin.podsdroid

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 能打开上次位置的地图 App。包名在 AndroidManifest 的 queries 里声明过才检测得到，不用另外申请权限。
 * 记下的是国际坐标（WGS-84），国内地图用的是偏移过的坐标：高德、百度的链接能注明坐标类型，由它们换算。
 * 腾讯、Google 地图不能注明，它们在内地的街道图又是偏移过的，要先换算好再给。
 */
enum class MapApp(val pkg: String, @StringRes val label: Int) {
    AMAP("com.autonavi.minimap", R.string.map_amap),
    BAIDU("com.baidu.BaiduMap", R.string.map_baidu),
    TENCENT("com.tencent.map", R.string.map_tencent),
    GOOGLE("com.google.android.apps.maps", R.string.map_google);

    /** @param name 地图上那个点的名字，已经转成能放进链接的样子 */
    internal fun link(p: Place, name: String): String = when (this) {
        AMAP -> "androidamap://viewMap?sourceApplication=AirPords&poiname=$name&lat=${p.lat}&lon=${p.lon}&dev=1"
        BAIDU -> "baidumap://map/marker?location=${p.lat},${p.lon}&title=$name&content=$name&coord_type=wgs84&src=andr.yin.AirPords"
        TENCENT -> "qqmap://map/marker?marker=coord:${shifted(p)};title:$name;addr:$name&referer=${BuildConfig.TENCENT_MAP_KEY.ifEmpty { "AirPords" }}"
        GOOGLE -> "geo:0,0?q=${shifted(p)}($name)"
    }

    private fun shifted(p: Place) = streetMapPoint(p.lat, p.lon).let { (lat, lon) -> String.format(Locale.ROOT, "%.6f,%.6f", lat, lon) }

    companion object {
        /** 装了而且没有停用的 */
        fun installed(context: Context): List<MapApp> =
            entries.filter { context.packageManager.getLaunchIntentForPackage(it.pkg) != null }

        /** 用 [app] 打开；它打不开，或者一个都没装（null）时交给系统选 */
        fun open(context: Context, app: MapApp?, p: Place, label: String): Boolean {
            val name = Uri.encode(label)
            fun start(uri: String, pkg: String?) = runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            return (app != null && start(app.link(p, name), app.pkg)) ||
                start("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}($name)", null)
        }
    }
}

/** 国际坐标 → 内地街道图上对应的点（GCJ-02）。内地以外的街道图没有偏移，原样返回 */
internal fun streetMapPoint(lat: Double, lon: Double): Pair<Double, Double> {
    if (!inMainlandChina(lat, lon)) return lat to lon
    val x = lon - 105
    val y = lat - 35
    val wave = 20 * sin(6 * x * PI) + 20 * sin(2 * x * PI)
    val north = -100 + 2 * x + 3 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x)) +
        (wave + 20 * sin(y * PI) + 40 * sin(y / 3 * PI) + 160 * sin(y / 12 * PI) + 320 * sin(y / 30 * PI)) * 2 / 3
    val east = 300 + x + 2 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x)) +
        (wave + 20 * sin(x * PI) + 40 * sin(x / 3 * PI) + 150 * sin(x / 12 * PI) + 300 * sin(x / 30 * PI)) * 2 / 3
    // 米换成度，用的是 GCJ-02 规定的椭球
    val rad = lat / 180 * PI
    val m = 1 - 0.00669342162296594323 * sin(rad) * sin(rad)
    val a = 6378245.0
    return lat + north * 180 / (a * (1 - 0.00669342162296594323) / (m * sqrt(m)) * PI) to
        lon + east * 180 / (a / sqrt(m) * cos(rad) * PI)
}

private class Area(val north: Double, val west: Double, val south: Double, val east: Double) {
    fun has(lat: Double, lon: Double) = lat in south..north && lon in west..east
}

/** 用几个方块大致拼出内地的范围，边境附近不准；差的只是地图上几百米 */
private val MAINLAND = listOf(
    Area(49.22, 79.45, 42.89, 96.33), Area(54.14, 109.69, 39.37, 135.00), Area(42.89, 73.12, 29.53, 124.14),
    Area(29.53, 82.97, 27.95, 97.04), Area(29.53, 97.03, 20.41, 124.37), Area(20.41, 107.98, 17.87, 111.74),
)
private val NOT_MAINLAND = listOf(
    // 台湾、香港、澳门
    Area(25.40, 119.92, 21.79, 122.50), Area(22.49, 113.82, 22.10, 114.45), Area(22.22, 113.53, 22.10, 113.60),
    // 越南、老挝和缅甸
    Area(22.28, 101.87, 20.10, 106.67), Area(21.54, 106.45, 20.49, 108.05), Area(23.90, 97.03, 20.41, 98.70), Area(21.10, 98.70, 20.41, 101.87),
    // 蒙古和俄罗斯
    Area(55.82, 109.03, 50.33, 119.13), Area(50.33, 109.03, 46.80, 115.40), Area(55.82, 127.46, 49.56, 137.02), Area(44.89, 131.27, 42.57, 137.02),
    // 印度和巴基斯坦、中亚、朝鲜半岛
    Area(35.50, 73.12, 29.53, 78.60), Area(43.90, 73.12, 40.60, 79.80), Area(40.00, 124.40, 33.00, 135.00), Area(41.60, 126.90, 39.37, 135.00),
)

internal fun inMainlandChina(lat: Double, lon: Double) =
    MAINLAND.any { it.has(lat, lon) } && NOT_MAINLAND.none { it.has(lat, lon) }
