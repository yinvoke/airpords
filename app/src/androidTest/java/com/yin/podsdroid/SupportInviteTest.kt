package com.yin.podsdroid

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class SupportInviteTest {
    @Test fun firstHomeStartsTimerAndInviteSurvivesRestart() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val file = "support_invite_test"
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(file, mode)
        }
        app.deleteSharedPreferences(file)
        try {
            val start = 123456L
            val due = start + TimeUnit.DAYS.toMillis(2)
            val prefs = Prefs(context)
            prefs.setUsageAnalysis(false)
            assertFalse(prefs.takeSupportInvite(start))
            assertFalse(Prefs(context).takeSupportInvite(due - 1))
            assertTrue(Prefs(context).takeSupportInvite(due))
            val saved = app.getSharedPreferences(file, 0)
            assertTrue(saved.getBoolean("sponsor-01", false))
            assertFalse(prefs.takeSupportInvite(due))
            assertFalse(Prefs(context).takeSupportInvite(due + TimeUnit.DAYS.toMillis(30)))

            // 模拟从只保存了旧标记的版本升级。
            saved.edit().remove("sponsor-01").putBoolean("support_invited", true).apply()
            assertFalse(Prefs(context).takeSupportInvite(due))
            assertTrue(saved.getBoolean("sponsor-01", false))
        } finally {
            app.deleteSharedPreferences(file)
        }
    }
}
