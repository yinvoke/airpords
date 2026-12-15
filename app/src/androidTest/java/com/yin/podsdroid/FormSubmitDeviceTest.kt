package com.yin.podsdroid

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.yin.podsdroid.feedback.Delivery
import com.yin.podsdroid.feedback.Feedback
import com.yin.podsdroid.feedback.FeedbackImage
import com.yin.podsdroid.feedback.usesFormSubmit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class FormSubmitDeviceTest {
    // 仅显式指定参数才会产生真实的外部提交。图片来自测试包，绝不访问手机图库。
    @Test fun submitExample() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("sendExample") == "yes")
        check(usesFormSubmit)
        val runner = InstrumentationRegistry.getInstrumentation()
        val withImages = args.getString("images") == "yes"
        val images = if (!withImages) emptyList() else listOf("main", "audio", "gestures").map { name ->
            val bytes = runner.context.assets.open("$name.jpg").use { it.readBytes() }
            FeedbackImage(Uri.EMPTY, bytes, BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        }
        val id = UUID.randomUUID().toString()
        val contents = if (withImages) "3 张示例图与模拟日志同封发送" else "设备示例及模拟日志（见正文）"
        val demoLog = (1..119).joinToString("\n") { "+${it * 83}ms MODE_REPORTED 3" } +
            "\n+13000ms MODE_UNCONFIRMED 2"
        val report = Feedback(id, "【AirPords 手机测试】切换降噪未确认，$contents。无真实用户信息。",
            "AirPords Dev / Android Demo", demoLog, images,
            if (args.getString("contact") == "yes") "tester@example.com" else "")
        val start = android.os.SystemClock.elapsedRealtime()
        val result = runBlocking { report.submit() }
        runner.sendStatus(0, Bundle().apply {
            putString("stream", "Feedback #${id.take(8).uppercase()} result=${result.delivery} ${result.cause} elapsed=${android.os.SystemClock.elapsedRealtime()-start}ms\n")
        })
        assertEquals(Delivery.SENT, result.delivery)
    }
}
