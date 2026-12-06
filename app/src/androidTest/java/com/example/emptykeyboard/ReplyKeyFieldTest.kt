package com.example.emptykeyboard

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReplyKeyFieldTest : ImeTestBase() {

    @Test
    fun apiKeyDialogMasksInput() {
        launchReplySettingsDialog()

        // Wait for dialog EditText (API key field is an EditText in AlertDialog).
        var field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 8000)
        if (field == null) {
            // Retry once: activity may have been resumed without onNewIntent path.
            launchReplySettingsDialog()
            field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 8000)
        }
        assertTrue("API key EditText should be shown. windows=${dumpWindowInfo()}", field != null)
        field!!.click()
        SystemClock.sleep(300)
        field.text = "sk-test-secret-123"
        SystemClock.sleep(300)

        val refreshed = device.findObject(By.clazz("android.widget.EditText"))
        val shown = refreshed?.text ?: ""
        // Masked password field should not expose the raw secret as readable text.
        assertTrue("API key field should mask input (shown='$shown')", refreshed != null && !shown.contains("sk-test-secret-123"))

        device.pressBack()
        SystemClock.sleep(200)
    }

    private fun launchReplySettingsDialog() {
        val intent = Intent(targetContext, MainActivity::class.java).apply {
            action = ReplySettings.ACTION_OPEN_SETTINGS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        targetContext.startActivity(intent)
        SystemClock.sleep(1200)
    }
}
