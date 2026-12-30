package com.yin.podsdroid.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 检查 App 自己的新版本：看 GitHub 仓库里最新的一个 Release。
 *
 * 先问 GitHub 的接口（能拿到更新说明和安装包地址）。这个接口不登录时按出口 IP 限流，每小时 60 次，
 * 和别人共用出口（代理、公司网络、运营商）时经常早就被用光了，跟本 App 查得多不多没关系。
 * 被限流时改看网页版「最新 Release」跳到哪个版本，那条路不走接口的限额，只是拿不到更新说明。
 */
object AppUpdate {
    /** 发布安装包的 GitHub 仓库（owner/name） */
    const val REPO = "yinvoke/airpords"
    const val RELEASES_URL = "https://github.com/$REPO/releases"
    const val LANZOU_URL = "https://wwbou.lanzouq.com/b00oeeydyf"
    const val LANZOU_CODE = "4z4x"

    sealed interface Result {
        /** 已经是最新 */
        data class UpToDate(val latest: String) : Result
        /** @param downloadUrl 安装包的直接下载地址；Release 里没有 apk 时是 Release 页面 */
        data class Available(val version: String, val notes: String, val downloadUrl: String) : Result
        /** 仓库里还没有发布过版本 */
        data object NoRelease : Result
        /** @param code [Failure.HTTP] 时 GitHub 返回的状态码 */
        data class Failed(val reason: Failure, val code: Int = 0) : Result
    }

    /** 检查失败的原因；给人看的文字由界面按当前语言显示 */
    enum class Failure { RATE_LIMITED, HTTP, NETWORK }

    /** 静默检查失败时只在「其他」页提供备用下载，保留之前已查到的新版。 */
    fun visibleResult(previous: Result?, result: Result, silent: Boolean): Result? = when {
        !silent || result is Result.Available -> result
        result is Result.Failed -> previous as? Result.Available ?: result
        else -> null
    }

    /** 上次成功检查到现在还不到 [maxAgeMs]。系统时钟被往回调过（算出来是负数）不算 */
    fun isFresh(now: Long, checkedAt: Long, maxAgeMs: Long): Boolean = checkedAt > 0 && now - checkedAt in 0 until maxAgeMs

    /** 上次查到的版本拿来和现在装的再比一次：App 可能已经升级过了。地址不对的（存坏了）不用 */
    fun fromCache(version: String, notes: String, downloadUrl: String, current: String): Result.Available? =
        if (isNewer(version, current) && downloadUrl.startsWith("https://")) Result.Available(version, notes, downloadUrl) else null

    suspend fun check(current: String): Result = withContext(Dispatchers.IO) {
        when (val r = get("releases/latest")) {
            is Http.Ok -> try {
                parse(r.body, current)
            } catch (_: org.json.JSONException) {
                Result.Failed(Failure.NETWORK)
            }
            Http.NotFound -> Result.NoRelease
            Http.RateLimited -> viaWebPage(current) ?: Result.Failed(Failure.RATE_LIMITED)
            is Http.Error -> if (r.code == null) Result.Failed(Failure.NETWORK) else Result.Failed(Failure.HTTP, r.code)
        }
    }

    /** 接口被限流时的后备：网页版的 releases/latest 会跳转到最新版本的页面，从跳转地址里读版本号 */
    private fun viaWebPage(current: String): Result? {
        val location = redirectOf("$RELEASES_URL/latest") ?: return null
        val r = fromRedirect(location, current)
        if (r !is Result.Available) return r
        // 安装包按约定的名字放在 Release 里；万一这次没按约定来，就退回到 Release 页面让用户自己点
        val apk = apkUrl(r.version, location)
        return if (redirectOf(apk) != null) r.copy(downloadUrl = apk) else r
    }

    /** @param location releases/latest 跳转到的地址，如 https://github.com/owner/repo/releases/tag/v0.5.2 */
    fun fromRedirect(location: String, current: String): Result? {
        if (!location.startsWith("https://github.com/$REPO/releases")) return null
        val tag = location.substringAfter("/releases/tag/", "").substringBefore('?').substringBefore('#')
        // 一个 Release 都没有时会跳回 Release 列表页
        if (tag.isEmpty()) return Result.NoRelease
        val version = tag.removePrefix("v").removePrefix("V").trim()
        if (!isNewer(version, current)) return Result.UpToDate(version)
        return Result.Available(version, notes = "", downloadUrl = location)
    }

    fun apkUrl(version: String, releasePage: String): String =
        releasePage.replace("/releases/tag/", "/releases/download/").substringBefore('?') + "/AirPords-$version.apk"

    /** 只看这个地址会不会跳转、跳到哪：不跟着跳，也不下载内容 */
    private fun redirectOf(url: String): String? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.instanceFollowRedirects = false
        c.requestMethod = "HEAD"
        c.setRequestProperty("User-Agent", "android-app")
        try {
            if (c.responseCode in 301..308) c.getHeaderField("Location") else null
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    private sealed interface Http {
        data class Ok(val body: String) : Http
        data object NotFound : Http
        data object RateLimited : Http
        /** @param code HTTP 状态码；连不上时为 null */
        data class Error(val code: Int?) : Http
    }

    private fun get(path: String): Http = runCatching {
        val c = URL("https://api.github.com/repos/$REPO/$path").openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "android-app")
        try {
            when (val code = c.responseCode) {
                200 -> Http.Ok(c.inputStream.bufferedReader().use { it.readText() })
                404 -> Http.NotFound
                403, 429 -> Http.RateLimited
                else -> Http.Error(code)
            }
        } finally {
            c.disconnect()
        }
    }.getOrElse<Http, Http> { Http.Error(null) }

    private fun parse(json: String, current: String): Result {
        val o = JSONObject(json)
        val version = o.optString("tag_name").removePrefix("v").removePrefix("V").trim()
        if (version.isEmpty()) return Result.NoRelease
        if (!isNewer(version, current)) return Result.UpToDate(version)
        val assets = o.optJSONArray("assets")
        var apk: String? = null
        if (assets != null) for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk", ignoreCase = true)) { apk = a.optString("browser_download_url"); break }
        }
        return Result.Available(version, o.optString("body").trim(), apk?.takeIf { it.startsWith("https://") } ?: o.optString("html_url", RELEASES_URL))
    }

    /** 按点分的数字逐段比较：0.10.0 比 0.9.1 新；段里的非数字部分忽略 */
    fun isNewer(latest: String, current: String): Boolean {
        fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}
