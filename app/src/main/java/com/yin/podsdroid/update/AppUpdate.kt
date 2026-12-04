package com.yin.podsdroid.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 检查 App 自己的新版本：看 GitHub 仓库里最新的一个 Release */
object AppUpdate {
    /** 发布安装包的 GitHub 仓库（owner/name） */
    const val REPO = "yinvoke/airpords"
    const val RELEASES_URL = "https://github.com/$REPO/releases"

    sealed interface Result {
        /** 已经是最新 */
        data class UpToDate(val latest: String) : Result
        /** @param downloadUrl 安装包的直接下载地址；Release 里没有 apk 时是 Release 页面 */
        data class Available(val version: String, val notes: String, val downloadUrl: String) : Result
        /** 仓库里还没有发布过版本 */
        data object NoRelease : Result
        data class Failed(val reason: String) : Result
    }

    suspend fun check(current: String): Result = withContext(Dispatchers.IO) {
        when (val r = get("releases/latest")) {
            is Http.Ok -> parse(r.body, current)
            Http.NotFound -> Result.NoRelease
            is Http.Error -> Result.Failed(r.reason)
        }
    }

    private sealed interface Http {
        data class Ok(val body: String) : Http
        data object NotFound : Http
        data class Error(val reason: String) : Http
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
                403, 429 -> Http.Error("GitHub 暂时限制了访问，请稍后再试")
                else -> Http.Error("GitHub 返回 $code")
            }
        } finally {
            c.disconnect()
        }
    }.getOrElse { Http.Error("无法连接 GitHub，请检查网络") }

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
        fun parts(v: String) = v.removePrefix("v").split('.', '-').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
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
