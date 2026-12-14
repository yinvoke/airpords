package com.yin.podsdroid.feedback

import com.yin.podsdroid.BuildConfig
import com.yin.podsdroid.update.AppUpdate
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

// 保持与本地收件箱的主题规则一致。主题只使用固定分类和随机编号。
private val categories = listOf(
    "闪退卡顿" to Regex("""闪退|崩溃|卡死|应用无响应|打不开应用|\b(crash(?:es|ed|ing)?|freez(?:e|es|ing)|hangs?|anr)\b""", RegexOption.IGNORE_CASE),
    "功能建议" to Regex("""建议|希望增加|希望支持|能否增加|能不能加|功能请求|feature request|suggestion|please add""", RegexOption.IGNORE_CASE),
    "降噪模式" to Regex("""降噪|通透|自适应|切换模式|模式切换|识别模式|模式识别|\b(anc|transparency|adaptive|modes?)\b|noise cancel""", RegexOption.IGNORE_CASE),
    "弹窗通知" to Regex("""弹窗|通知|后台|自启动|悬浮窗|pop[- ]?up|notification|background""", RegexOption.IGNORE_CASE),
    "电量显示" to Regex("""电量|电池|充电盒|充电仓|充电舱|battery|batteries|charging case""", RegexOption.IGNORE_CASE),
    "连接识别" to Regex("""连接|未连|连不上|没连|断连|断开|配对|蓝牙|识别|找不到耳机|connect|pairing|bluetooth|not detected""", RegexOption.IGNORE_CASE),
)
private val failure = Regex("""\+\d+ms (MODE_UNCONFIRMED|MODE_UNAVAILABLE|STRENGTH_UNCONFIRMED|STRENGTH_WRITE_FAILED|SOCKET_FAILED|SOCKET_TIMEOUT|NO_SOCKET|CONNECT_FAILED|NO_DEVICE_DATA|BLE_SCAN_FAILED|SERVICE_BLOCKED|SERVICE_START_FAILED|POPUP_FAILED|NOTIFICATION_BLOCKED|LOW_BATTERY_BLOCKED)(?: \d+)?""")

internal fun Feedback.category(): String {
    categories.firstOrNull { it.second.containsMatchIn(description) }?.let { return it.first }
    val event = logs.lineSequence().mapNotNull { failure.matchEntire(it)?.groupValues?.get(1) }.lastOrNull()
        ?: return "其他"
    return when (event.substringBefore('_')) {
        "MODE", "STRENGTH" -> "降噪模式"
        "SERVICE", "POPUP", "NOTIFICATION", "LOW" -> "弹窗通知"
        "BLE" -> "电量显示"
        else -> "连接识别"
    }
}

internal val usesFormSubmit get() = BuildConfig.FEEDBACK_URL.isEmpty() && BuildConfig.FORM_ID.isNotEmpty()

private const val PROJECT = "https://github.com/${AppUpdate.REPO}"

// 文字反馈使用 AJAX。带图时将所有内容装入同一个普通表单，文件字段连续编号。
private fun Feedback.combinedMessage() = buildString {
    append("问题描述\n$description")
    if (device.isNotEmpty()) append("\n\n设备信息\n$device")
    if (logs.isNotEmpty()) append("\n\n诊断日志见 TXT 附件。")
}

internal fun Feedback.multipart(boundary: String, pictures: List<ByteArray> = images.map { it.jpeg }): ByteArray {
    require(description.isNotBlank() && validContact(contact))
    require(pictures.size <= MAX_IMAGES)
    val ref = UUID.fromString(id).toString().take(8).uppercase()
    val out = ByteArrayOutputStream()
    fun line(s: String) = out.write((s + "\r\n").toByteArray())
    fun field(name: String, value: String) {
        line("--$boundary")
        line("Content-Disposition: form-data; name=\"$name\"")
        line("")
        line(value)
    }
    fun file(name: String, filename: String, mime: String, data: ByteArray) {
        line("--$boundary")
        line("Content-Disposition: form-data; name=\"$name\"; filename=\"$filename\"")
        line("Content-Type: $mime")
        line("")
        out.write(data)
        line("")
    }
    field("_url", PROJECT)
    if (pictures.isNotEmpty()) field("_captcha", "false")
    field("_subject", "[AirPords][${category()}] #$ref")
    field("reference", ref)
    if (pictures.isEmpty()) {
        field("message", description)
        if (device.isNotEmpty()) field("device", device)
        if (logs.isNotEmpty()) field("diagnostics", logs)
    } else {
        field("message", combinedMessage())
    }
    if (contact.isNotEmpty()) field("email", contact)
    pictures.forEachIndexed { index, bytes ->
        file("attachment${index + 1}", "AirPords-$ref-${index + 1}.jpg", "image/jpeg", bytes)
    }
    if (pictures.isNotEmpty() && logs.isNotEmpty()) {
        file("attachment${pictures.size + 1}", "AirPords-$ref.txt", "text/plain", logs.toByteArray())
    }
    line("--$boundary--")
    return out.toByteArray()
}

internal fun acceptedForm(status: Int, html: String) = status == 200 &&
    html.contains("<h1>Thanks!</h1>") && html.contains("The form was submitted successfully.")

private fun acceptedText(json: String): Boolean = try {
    // FormSubmit 也会以 HTTP 200 返回 success="false"，例如表单尚未激活。
    JSONObject(json).optBoolean("success", false)
} catch (_: JSONException) {
    false
}

// 一份反馈只发一个请求。响应丢失时不自动补发，以免出现两封同编号的邮件。
internal fun Feedback.sendForm(): Boolean {
    val boundary = "AirPords-${UUID.randomUUID()}"
    val body = multipart(boundary)
    val textOnly = images.isEmpty()
    val path = if (textOnly) "ajax/" else ""
    val connection = URL("https://formsubmit.co/$path${BuildConfig.FORM_ID}").openConnection() as HttpURLConnection
    return try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 12000
        connection.readTimeout = 45000
        connection.instanceFollowRedirects = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        connection.setRequestProperty("Accept", if (textOnly) "application/json" else "text/html")
        connection.setRequestProperty("Referer", PROJECT)
        connection.setFixedLengthStreamingMode(body.size)
        connection.outputStream.use { it.write(body) }
        val status = connection.responseCode
        if (status != 200) return false
        val response = connection.inputStream.bufferedReader().use { it.readText() }
        if (textOnly) acceptedText(response) else acceptedForm(status, response)
    } catch (_: IOException) {
        false
    } finally {
        connection.disconnect()
    }
}
