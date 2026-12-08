package com.example.emptykeyboard

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PasswordPrivacyTest : ImeTestBase() {

    @Test
    fun passwordFieldBlocksClipboardCapsuleAndKeepsTyping() {
        setClipboard("P5CLIPMARKER")
        launchTestFields()

        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        SystemClock.sleep(500)

        openField(TestFieldActivity.FIELD_PASSWORD)
        clearField(TestFieldActivity.FIELD_PASSWORD)
        assertKeyboardShown()
        SystemClock.sleep(500)
        assertFalse(
            "Clipboard capsule must NOT be visible in password field",
            hasClipboardCapsuleVisible()
        )
        // Clipboard panel must not open in password field.
        assertFalse("Clipboard panel must NOT open in password field", openClipboardPanel())

        // Typing still works in password field (layout-agnostic).
        tapAnyLetterKey()
        tapAnyLetterKey()
        tapAnyLetterKey()
        SystemClock.sleep(400)
        val pwd = fieldText(TestFieldActivity.FIELD_PASSWORD)
        // Password field may expose masked/empty text to accessibility; assert no leak and that
        // the field was not replaced by the clipboard marker. Also verify keyboard still works
        // by typing in a normal field afterwards.
        assertFalse("Clipboard marker must not leak into password field", pwd.contains("P5CLIPMARKER"))

        // Switch back to normal field: keyboard still works.
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        val z = tapAnyLetterKey()
        SystemClock.sleep(300)
        val plain = fieldText(TestFieldActivity.FIELD_PLAIN)
        assertTrue("Keyboard should still type in normal field after password field, got '$plain'", plain.lowercase().contains(z.lowercase()))
    }

    @Test
    fun visiblePasswordFieldBlocksClipboard() {
        val marker = "EKP5VIS" + (SystemClock.uptimeMillis() % 100000)
        setClipboard(marker)
        launchTestFields()

        // Положительный контроль: в обычном поле панель буфера открывается.
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        assertTrue(
            "Панель буфера должна открываться в обычном поле",
            openClipboardPanel()
        )

        openField(TestFieldActivity.FIELD_VISIBLE_PASSWORD)
        clearField(TestFieldActivity.FIELD_VISIBLE_PASSWORD)
        SystemClock.sleep(750)
        assertKeyboardShown()
        assertFalse(
            "Капсула буфера не должна быть видна в visible_password",
            hasClipboardCapsuleVisible()
        )
        assertFalse(
            "Панель буфера не должна открываться в visible_password",
            openClipboardPanel()
        )

        tapAnyLetterKey()
        tapAnyLetterKey()
        tapAnyLetterKey()
        SystemClock.sleep(500)
        assertFalse(
            "Маркер не должен попадать в visible_password",
            fieldText(TestFieldActivity.FIELD_VISIBLE_PASSWORD).contains(marker)
        )
    }

    private fun hasClipboardCapsuleVisible(): Boolean {
        return findNode { n ->
            val t = n.text?.toString().orEmpty().lowercase()
            t == "вставить" || t == "paste" || t.contains("p5clipmarker")
        } != null
    }

    private fun openClipboardPanel(): Boolean {
        val node = findNodeByDescContaining("Буфер") ?: findNodeByDescContaining("Clipboard")
            ?: return false
        val r = android.graphics.Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        device.click(r.centerX(), r.centerY())
        SystemClock.sleep(400)
        return hasClipboardPanelVisible()
    }

    private fun hasClipboardPanelVisible(): Boolean {
        return findNode { n ->
            val t = n.text?.toString().orEmpty().lowercase()
            t.contains("очистить") || t.contains("вставить текущее") || t.contains("clear") || t.contains("paste current")
        } != null
    }
}
