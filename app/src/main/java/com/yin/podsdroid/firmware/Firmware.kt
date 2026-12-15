package com.yin.podsdroid.firmware

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * 查苹果公开的固件清单，看耳机有没有新版本。
 *
 * 苹果给每个型号系列放了一份清单：
 * https://mesu.apple.com/assets/com_apple_MobileAsset_UARP_<型号>/com_apple_MobileAsset_UARP_<型号>.xml
 * 里面的 Build 就是 iPhone / Mac 上显示的版本号（例如 9B47）。一个系列里只有一个型号编号有清单，
 * 所以把同系列的编号都试一遍。请求里只带型号，不带任何个人信息。
 *
 * 安卓没法给 AirPods 升级固件，这里只负责提示。
 */
object Firmware {
    /** 同一款耳机的几个型号编号（左耳 / 右耳 / 充电盒），其中一个有清单 */
    private val families = listOf(
        listOf("A3440", "A3439", "A3441"),          // AirPods 5（无线充电盒）
        listOf("A3532", "A3531", "A3533"),          // AirPods 5
        listOf("A3053", "A3050", "A3054"),          // AirPods 4
        listOf("A3056", "A3055", "A3057"),          // AirPods 4（主动降噪）
        listOf("A3064", "A3063", "A3065"),          // AirPods Pro 3
        listOf("A3048", "A3047", "A3049", "A2968"), // AirPods Pro 2（USB-C）
        listOf("A2618", "A2931", "A2699", "A2698"), // AirPods Pro 2（Lightning）
    )

    fun candidates(model: String): List<String> =
        families.firstOrNull { model in it } ?: listOf(model)

    private val buildKey = Regex("<key>Build</key>\\s*<string>([^<]+)</string>")

    /** 清单里列出的所有版本号 */
    fun parseBuilds(xml: String): List<String> = buildKey.findAll(xml).map { it.groupValues[1].trim() }.toList()

    private val buildFormat = Regex("(\\d+)([A-Z])(\\d+)([a-z]?)")

    /** 比较两个苹果版本号（如 9A350 和 9B47）；格式不认识时返回 null */
    fun compare(a: String, b: String): Int? {
        val x = buildFormat.matchEntire(a) ?: return null
        val y = buildFormat.matchEntire(b) ?: return null
        fun key(m: MatchResult) = listOf(m.groupValues[1].toInt(), m.groupValues[2][0].code, m.groupValues[3].toInt(), m.groupValues[4].firstOrNull()?.code ?: 0)
        return key(x).zip(key(y)).map { (p, q) -> p.compareTo(q) }.firstOrNull { it != 0 } ?: 0
    }

    /** latest 比 current 新才算有更新 */
    fun isNewer(latest: String?, current: String?): Boolean {
        if (latest == null || current == null) return false
        return (compare(latest, current) ?: 0) > 0
    }

    fun newest(builds: List<String>): String? =
        builds.filter { buildFormat.matches(it) }.maxWithOrNull { a, b -> compare(a, b) ?: 0 }

    private const val DAY_MS = 24 * 60 * 60 * 1000L
    /** 连续查不到时，下一次隔多久再查：15 分钟、1 小时，之后都是 6 小时 */
    private val retryAfterMs = longArrayOf(15 * 60_000L, 60 * 60_000L, 6 * 60 * 60_000L)

    /**
     * 现在要不要联网查：查到过的一天最多查一次；查不到（没网、没有清单）的隔一段时间再试，越失败隔得越久。
     * 时间用的是系统时钟，被往回调过（算出来是负数）就当作该查了。
     * @param successAt 上次查到的时间，没查到过为 0
     * @param failedAt 上次查不到的时间
     * @param failures 已经连续查不到几次
     */
    fun shouldQuery(now: Long, successAt: Long, failedAt: Long, failures: Int): Boolean {
        if (successAt > 0 && now - successAt in 0 until DAY_MS) return false
        if (failures <= 0) return true
        val wait = retryAfterMs[minOf(failures, retryAfterMs.size) - 1]
        return now - failedAt !in 0 until wait
    }

    /** 联网查这个型号的最新版本；查不到（没有清单、没网）返回 null */
    suspend fun fetchLatest(model: String, log: (String) -> Unit): String? = withContext(Dispatchers.IO) {
        if (!model.matches(Regex("A\\d{4}"))) return@withContext null
        val found = candidates(model).mapNotNull { m ->
            runCatching {
                val url = URL("https://mesu.apple.com/assets/com_apple_MobileAsset_UARP_$m/com_apple_MobileAsset_UARP_$m.xml")
                val c = url.openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 8000
                try {
                    if (c.responseCode != 200) null
                    else newest(parseBuilds(c.inputStream.bufferedReader().use { it.readText() }))
                } finally {
                    c.disconnect()
                }
            }.onFailure { log("查询固件清单 $m 失败: $it") }.getOrNull()
        }
        newest(found).also { log("苹果固件清单：$model 最新版本 ${it ?: "未知"}") }
    }
}
