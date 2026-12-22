package com.yin.podsdroid.feedback

import com.yin.podsdroid.BuildConfig
import com.yin.podsdroid.update.AppUpdate
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.UUID

// 主题只使用固定分类和随机编号。
private val categories = listOf(
    "闪退卡顿" to Regex("""闪退|崩溃|卡死|应用无响应|打不开应用|\b(crash(?:es|ed|ing)?|freez(?:e|es|ing)|hangs?|anr)\b""", RegexOption.IGNORE_CASE),
    "功能建议" to Regex("""建议|希望增加|希望支持|能否增加|能不能加|功能请求|feature request|suggestion|please add""", RegexOption.IGNORE_CASE),
    "降噪模式" to Regex("""降噪|通透|自适应|切换模式|模式切换|识别模式|模式识别|\b(anc|transparency|adaptive|modes?)\b|noise cancel""", RegexOption.IGNORE_CASE),
    "弹窗通知" to Regex("""弹窗|通知|后台|自启动|悬浮窗|pop[- ]?up|notification|background""", RegexOption.IGNORE_CASE),
    "电量显示" to Regex("""电量|电池|充电盒|充电仓|充电舱|battery|batteries|charging case""", RegexOption.IGNORE_CASE),
    "连接识别" to Regex("""连接|未连|连不上|没连|断连|断开|配对|蓝牙|识别|找不到耳机|connect|pairing|bluetooth|not detected""", RegexOption.IGNORE_CASE),
)
private val failure = Regex("""\+\d+ms (MODE_UNCONFIRMED|MODE_UNAVAILABLE|STRENGTH_UNCONFIRMED|STRENGTH_WRITE_FAILED|SOCKET_FAILED|SOCKET_TIMEOUT|NO_SOCKET|CONNECT_FAILED|NO_DEVICE_DATA|NO_BATTERY|SESSION_TAKEN|SESSION_YIELDED|CHANNEL_SILENT|BLE_SCAN_FAILED|SERVICE_BLOCKED|SERVICE_START_FAILED|POPUP_FAILED|NOTIFICATION_BLOCKED|LOW_BATTERY_BLOCKED)(?: \d+)?""")

private val limitedMode = Regex("""\+\d+ms LIMITED_MODE""")

internal fun Feedback.category(): String {
    // 旧系统打不开控制通道是已知限制，和真正的连接故障分开归类。闪退和建议仍按描述归类。
    categories.take(2).firstOrNull { it.second.containsMatchIn(description) }?.let { return it.first }
    if (limitedMode.containsMatchIn(logs)) return "系统兼容"
    categories.firstOrNull { it.second.containsMatchIn(description) }?.let { return it.first }
    val event = logs.lineSequence().mapNotNull { failure.matchEntire(it)?.groupValues?.get(1) }.lastOrNull()
        ?: return "其他"
    if (event == "NO_BATTERY") return "电量显示"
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

/**
 * NOT_SENT：服务器没有收下，界面提示重试。
 * UNCONFIRMED：正文已完整发出，只是应答没等到（超时、连接中断、跳转）。服务器收完正文就会转发邮件，
 * 所以界面按已提交显示，不让用户重发出第二封。
 */
enum class Delivery { SENT, NOT_SENT, UNCONFIRMED }

val SendResult.accepted get() = delivery != Delivery.NOT_SENT

/** cause 只取固定标记（如 TIMEOUT、HTTP_302），可随重试写入设备信息。 */
data class SendResult(val delivery: Delivery, val cause: String = "")

internal fun acceptedForm(status: Int, html: String) = status == 200 &&
    html.contains("<h1>Thanks!</h1>") && html.contains("The form was submitted successfully.")

private fun acceptedText(json: String): Boolean? = try {
    // FormSubmit 也会以 HTTP 200 返回 success="false"，例如表单尚未激活。
    JSONObject(json).optBoolean("success", false)
} catch (_: JSONException) {
    null
}

// 跳转是提交后转去感谢页。4xx、5xx 和认不出的页面（验证码、表单未激活）都按没收下处理。
internal fun formResult(textOnly: Boolean, status: Int, body: () -> String): SendResult = when {
    status in 300..399 -> SendResult(Delivery.UNCONFIRMED, "HTTP_$status")
    status != 200 -> SendResult(Delivery.NOT_SENT, "HTTP_$status")
    !textOnly -> if (acceptedForm(status, body())) SendResult(Delivery.SENT) else SendResult(Delivery.NOT_SENT, "PAGE")
    else -> when (acceptedText(body())) {
        true -> SendResult(Delivery.SENT)
        false -> SendResult(Delivery.NOT_SENT, "REJECTED")
        null -> SendResult(Delivery.NOT_SENT, "PAGE")
    }
}

private const val FORM_HOST = "https://formsubmit.co/"
// 带附件时服务器转发完邮件才应答，慢网络下超过 45 秒也会送达。
private const val TEXT_READ_MS = 45_000
private const val FILE_READ_MS = 90_000

// 一份反馈只发一个请求。响应丢失时不自动补发，以免出现两封同编号的邮件。
internal fun Feedback.sendForm(
    host: String = FORM_HOST,
    pictures: List<ByteArray> = images.map { it.jpeg },
    readTimeoutMs: Int = if (pictures.isEmpty()) TEXT_READ_MS else FILE_READ_MS,
): SendResult {
    val boundary = "AirPords-${UUID.randomUUID()}"
    val body = multipart(boundary, pictures)
    val textOnly = pictures.isEmpty()
    val path = if (textOnly) "ajax/" else ""
    val connection = URL("$host$path${BuildConfig.FORM_ID}").openConnection() as HttpURLConnection
    try {
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 12000
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            connection.setRequestProperty("Accept", if (textOnly) "application/json" else "text/html")
            connection.setRequestProperty("Referer", PROJECT)
            connection.setFixedLengthStreamingMode(body.size)
            connection.connect()
        } catch (_: IOException) {
            return SendResult(Delivery.NOT_SENT, "CONNECT")
        }
        try {
            connection.outputStream.use { it.write(body) }
        } catch (_: IOException) {
            // 正文不完整，服务器不会处理。
            return SendResult(Delivery.NOT_SENT, "UPLOAD")
        }
        return try {
            formResult(textOnly, connection.responseCode) {
                connection.inputStream.bufferedReader().use { it.readText() }
            }
        } catch (_: SocketTimeoutException) {
            SendResult(Delivery.UNCONFIRMED, "TIMEOUT")
        } catch (_: IOException) {
            SendResult(Delivery.UNCONFIRMED, "IO")
        }
    } finally {
        connection.disconnect()
    }
}
