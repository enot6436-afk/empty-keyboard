package com.example.emptykeyboard

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReplyKeyFieldTest : ImeTestBase() {

    private val secret = "sk-test-secret-123"
    private val maxAttempts = 3
    private val retryDelayMs = 300L

    @Test
    fun apiKeyDialogMasksInput() {
        launchReplySettingsDialog()

        // Wait for dialog EditText (API key field is an EditText in AlertDialog).
        var field = waitForApiKeyField()
        if (field == null) {
            // Retry once: activity may have been resumed without onNewIntent path.
            launchReplySettingsDialog()
            field = waitForApiKeyField()
        }
        assertTrue("API key EditText should be shown. windows=${dumpWindowInfo()}", field != null)

        // Dialog may be redrawn between interactions, so always re-find the node.
        withFreshField { it.click() }
        SystemClock.sleep(300)
        withFreshField { it.text = secret }
        SystemClock.sleep(300)

        var shown = ""
        withFreshField { shown = it.text ?: "" }
        // Masked password field should not expose the raw secret as readable text.
        assertTrue("API key field should mask input (shown='$shown')", !shown.contains(secret))

        device.pressBack()
        SystemClock.sleep(200)
    }

    /**
     * Re-find the API key field and run [block] on a fresh node, retrying a
     * bounded number of times if the node becomes stale between lookup and use.
     * A missing node is a failure, not a skip.
     */
    private fun withFreshField(block: (UiObject2) -> Unit) {
        var last: Throwable? = null
        repeat(maxAttempts) {
            val field = waitForApiKeyField()
            if (field == null) {
                last = AssertionError("API key EditText not found")
                SystemClock.sleep(retryDelayMs)
                return@repeat
            }
            try {
                block(field)
                return
            } catch (e: StaleObjectException) {
                last = e
                SystemClock.sleep(retryDelayMs)
            }
        }
        throw AssertionError("API key EditText was not usable after $maxAttempts attempts", last)
    }

    private fun waitForApiKeyField(): UiObject2? =
        device.wait(Until.findObject(By.clazz("android.widget.EditText")), 8000)

    private fun launchReplySettingsDialog() {
        val intent = Intent(targetContext, MainActivity::class.java).apply {
            action = ReplySettings.ACTION_OPEN_SETTINGS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        targetContext.startActivity(intent)
        SystemClock.sleep(1200)
    }
}
