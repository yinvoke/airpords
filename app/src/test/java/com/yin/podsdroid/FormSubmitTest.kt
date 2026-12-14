package com.yin.podsdroid

import com.yin.podsdroid.feedback.*
import org.junit.Assert.*
import org.junit.Test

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
}
