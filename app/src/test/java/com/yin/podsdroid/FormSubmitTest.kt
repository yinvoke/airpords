package com.yin.podsdroid

import com.sun.net.httpserver.HttpServer
import com.yin.podsdroid.feedback.*
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket

class FormSubmitTest {
    private val sample = Feedback("abcdef01-1122-43aa-bbcc-0123456789ab",
        "切换降噪失败\r\nBcc: other@example.test", "Android 16",
        "+3010ms MODE_UNCONFIRMED 2", contact = "tester+pods@example.test")

    @Test fun photosAndLogInOneMultipartRequest() {
        val files = listOf("first", "second", "third").map { it.toByteArray() }
        val form = sample.multipart("test-boundary", files).decodeToString()
        assertTrue(form.contains("[AirPords][降噪模式] #ABCDEF01\r\n"))
        for (detail in listOf(sample.contact, sample.device, sample.description, sample.logs)) {
            assertEquals(1, form.split(detail).size - 1)
        }
        for (i in 1..3) {
            assertTrue(form.contains("name=\"attachment$i\"; filename=\"AirPords-ABCDEF01-$i.jpg\""))
            assertTrue(form.contains("image/jpeg\r\n\r\n" + files[i - 1].decodeToString()))
        }
        assertTrue(form.contains("name=\"message\"\r\n\r\n问题描述\n" + sample.description +
            "\n\n设备信息\n" + sample.device))
        assertTrue(form.contains("name=\"email\"\r\n\r\n" + sample.contact))
        assertTrue(form.contains("name=\"attachment4\"; filename=\"AirPords-ABCDEF01.txt\"\r\n" +
            "Content-Type: text/plain\r\n\r\n" + sample.logs + "\r\n"))
        assertEquals(4, form.split("filename=").size - 1)
        assertEquals(1, form.split("name=\"_subject\"").size - 1)
        assertEquals(1, form.split("--test-boundary--").size - 1)
        assertTrue(form.endsWith("--test-boundary--\r\n"))
        assertFalse(form.contains("name=\"_cc\""))
    }

    @Test fun excludedFieldsAndInvalidContact() {
        val minimum = sample.copy(description = "Bluetooth", device = "", logs = "", contact = "")
        val form = minimum.multipart("test-boundary").decodeToString()
        assertTrue(form.contains("[AirPords][连接识别] #ABCDEF01"))
        for (key in listOf("email", "device", "logfile", "diagnostics", "attachment1")) {
            assertFalse(form.contains("name=\"$key\""))
        }
        val photo = minimum.multipart("test-boundary", listOf(byteArrayOf(42))).decodeToString()
        assertTrue(photo.contains("name=\"attachment1\""))
        for (detail in listOf("name=\"email\"", "设备信息", "诊断日志", ".txt", "attachment2")) {
            assertFalse(photo.contains(detail))
        }
        assertEquals("降噪模式", sample.copy(description = "?").category())
        assertEquals("其他", minimum.copy(description = "?").category())
        assertThrows(IllegalArgumentException::class.java) {
            sample.copy(contact = "a@b.c\r\nBcc: x@y.z").multipart("test-boundary")
        }
    }

    @Test fun ajaxIncludesLogAsTextOnly() {
        val form = sample.multipart("test-boundary").decodeToString()
        assertTrue(form.contains("name=\"diagnostics\"\r\n\r\n" + sample.logs))
        assertFalse(form.contains("filename="))
        assertFalse(form.contains("_captcha"))
    }

    @Test fun configurationFollowsDeviceSelectionIndependentlyOfLogsAndPictures() {
        val config = Settings().settingsSummary(smartScanActive = true, widgetGlass = false)
        val deviceOnly = sample.copy(device = config, logs = "")
        val logsOnly = sample.copy(device = "")
        for (pictures in listOf(emptyList(), listOf(byteArrayOf(42)))) {
            val withDevice = deviceOnly.multipart("b", pictures).decodeToString()
            assertTrue(config in withDevice)
            assertFalse(sample.logs in withDevice)
            val withoutDevice = logsOnly.multipart("b", pictures).decodeToString()
            assertTrue(sample.logs in withoutDevice)
            assertFalse("smartScanPreference" in withoutDevice)
        }
    }

    @Test fun binaryImagesAreIntactAndLogComesLast() {
        val jpeg = byteArrayOf(-1, -40, 0, 13, 10, -1, -39)
        for (count in 1..3) {
            val form = sample.multipart("b", List(count) { jpeg }).toString(Charsets.ISO_8859_1)
            assertEquals(count, form.split(jpeg.toString(Charsets.ISO_8859_1)).size - 1)
            assertTrue(form.contains("name=\"attachment${count + 1}\"; filename=\"AirPords-ABCDEF01.txt\""))
        }
        assertThrows(IllegalArgumentException::class.java) {
            sample.multipart("b", List(4) { jpeg })
        }
    }

    @Test fun a200ResponseAloneIsNotAReceipt() {
        val success = "<h1>Thanks!</h1>\n<p>The form was submitted successfully.</p>"
        assertTrue(acceptedForm(200, success))
        assertFalse(acceptedForm(302, success))
        assertFalse(acceptedForm(200, "This form needs activation"))
        assertFalse(acceptedForm(200, "<h1>Thanks!</h1>"))
        assertFalse(acceptedForm(200, """{"success":"false"}"""))
    }

    @Test fun oldSystemConnectionFailuresGetTheirOwnCategory() {
        // 只有应用确实进入了兼容模式才这样归类。已修好的旧系统偶然连不上仍算连接问题
        val old = sample.copy(description = "耳机能播放音乐，但是显示连接失败",
            device = "Xiaomi 23127PN0CC · Android 16 (API 36) · OS3",
            logs = "+27098ms CONNECT_FAILED 4\n+27100ms LIMITED_MODE")
        assertEquals("系统兼容", old.category())
        assertEquals("连接识别", old.copy(logs = "+27098ms CONNECT_FAILED 4").category())
        assertEquals("闪退卡顿", old.copy(description = "打开就闪退").category())
    }

    private val thanks = "<h1>Thanks!</h1>\n<p>The form was submitted successfully.</p>"

    @Test fun responsesMapToSentOrNotSent() {
        assertEquals(SendResult(Delivery.SENT), formResult(false, 200) { thanks })
        assertEquals(SendResult(Delivery.NOT_SENT, "PAGE"), formResult(false, 200) { "Verify you are human" })
        for (textOnly in listOf(true, false)) {
            val unread = { error("只在 200 时读取正文") }
            assertEquals(SendResult(Delivery.UNCONFIRMED, "HTTP_302"), formResult(textOnly, 302, unread))
            assertEquals(SendResult(Delivery.NOT_SENT, "HTTP_502"), formResult(textOnly, 502, unread))
            assertEquals(SendResult(Delivery.NOT_SENT, "HTTP_429"), formResult(textOnly, 429, unread))
        }
        // 界面只分两种：正文发完的都算已提交，其余提示重试
        assertTrue(SendResult(Delivery.SENT).accepted)
        assertTrue(SendResult(Delivery.UNCONFIRMED, "TIMEOUT").accepted)
        assertFalse(SendResult(Delivery.NOT_SENT, "CONNECT").accepted)
    }

    // 本地服务器收完正文才应答，对应邮件已发出、确认却没回来的情形。
    private fun send(status: Int, page: String = "", delayMs: Long = 0): SendResult {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var received = 0
        server.createContext("/") { exchange ->
            received = exchange.requestBody.use { it.readBytes() }.size
            Thread.sleep(delayMs)
            val bytes = page.toByteArray()
            runCatching {
                exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.start()
        try {
            val photo = ByteArray(40_000) { it.toByte() }
            val result = sample.sendForm("http://127.0.0.1:${server.address.port}/", listOf(photo), readTimeoutMs = 300)
            assertTrue(received > photo.size)
            return result
        } finally {
            server.stop(0)
        }
    }

    @Test fun lostConfirmationAfterUploadIsNotAFailure() {
        assertEquals(SendResult(Delivery.SENT), send(200, thanks))
        assertEquals(SendResult(Delivery.UNCONFIRMED, "TIMEOUT"), send(200, thanks, delayMs = 900))
        assertEquals(SendResult(Delivery.UNCONFIRMED, "HTTP_302"), send(302))
        assertEquals(SendResult(Delivery.NOT_SENT, "HTTP_403"), send(403, "blocked"))
    }

    @Test fun unreachableServerIsNotSent() {
        val port = ServerSocket(0).use { it.localPort }
        val result = sample.sendForm("http://127.0.0.1:$port/", listOf(byteArrayOf(1)), readTimeoutMs = 300)
        assertEquals(SendResult(Delivery.NOT_SENT, "CONNECT"), result)
    }
}
