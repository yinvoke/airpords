package com.yin.podsdroid.feedback

import android.util.Base64
import com.yin.podsdroid.BuildConfig
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private val localPart = Regex("""[A-Za-z0-9_%+-]+(?:\.[A-Za-z0-9_%+-]+)*""")
private val domainLabel = Regex("""[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?""")

internal fun validContact(address: String): Boolean {
    if (address.isEmpty()) return true
    if (address.length > 254) return false
    val local = address.substringBefore('@')
    val domain = address.substringAfter('@', "")
    return local.length <= 64 && localPart.matches(local) && '.' in domain &&
        domain.split('.').all(domainLabel::matches)
}

/** 仅上传用户在预览中看到的内容。同一份报告重试使用同一个随机编号。 */
data class Feedback(
    val id: String,
    val description: String,
    val device: String,
    val logs: String,
    val images: List<FeedbackImage> = emptyList(),
    val contact: String = "",
) {
    // 复制文字可能用于公开讨论，联系邮箱仅随私密表单发送。
    fun preview() = listOf(description, device, logs).filter { it.isNotBlank() }.joinToString("\n\n")

    suspend fun submit(): SendResult = withContext(Dispatchers.IO) {
        when {
            description.isBlank() || !validContact(contact) -> SendResult(Delivery.NOT_SENT, "INVALID")
            usesFormSubmit -> sendForm()
            BuildConfig.FEEDBACK_URL.isNotEmpty() ->
                if (sendToEndpoint()) SendResult(Delivery.SENT) else SendResult(Delivery.NOT_SENT, "ENDPOINT")
            else -> SendResult(Delivery.NOT_SENT, "UNCONFIGURED")
        }
    }

    private fun sendToEndpoint(): Boolean {
        val payload = JSONObject().put("id", id).put("description", description)
            .put("device", device).put("logs", logs)
        if (contact.isNotEmpty()) payload.put("contact", contact)
        if (images.isNotEmpty()) {
            val encoded = JSONArray()
            for (image in images) encoded.put(Base64.encodeToString(image.jpeg, Base64.NO_WRAP))
            payload.put("images", encoded)
        }
        val body = payload.toString().toByteArray()
        return try {
            val c = URL(BuildConfig.FEEDBACK_URL).openConnection() as HttpURLConnection
            try {
                c.requestMethod = "POST"
                c.connectTimeout = 8000
                c.readTimeout = if (images.isEmpty()) 10000 else 30000
                c.instanceFollowRedirects = false
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body) }
                c.responseCode in 200..201 && c.getHeaderField("X-Feedback-Id") == id
            } finally {
                c.disconnect()
            }
        } catch (_: IOException) {
            false
        }
    }
}
