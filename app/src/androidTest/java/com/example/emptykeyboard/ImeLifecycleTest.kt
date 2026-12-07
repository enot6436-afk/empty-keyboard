package com.example.emptykeyboard

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImeLifecycleTest : ImeTestBase() {

    @After
    fun resetOrientation() {
        try { device.unfreezeRotation() } catch (_: Throwable) {}
        try { device.setOrientationNatural() } catch (_: Throwable) {}
        try { device.unfreezeRotation() } catch (_: Throwable) {}
    }

    @Test
    fun imeShowsTypesAndHides() {
        launchTestFields()
        openField(TestFieldActivity.FIELD_PLAIN)
        assertKeyboardShown()
        clearField(TestFieldActivity.FIELD_PLAIN)

        // Type letters from the current layout (layout-agnostic, case-insensitive).
        val typed = StringBuilder()
        repeat(4) { typed.append(tapAnyLetterKey()) }
        SystemClock.sleep(300)
        val text = fieldText(TestFieldActivity.FIELD_PLAIN).lowercase()
        val last = typed.last().toString().lowercase()
        assertTrue("Expected typed text to contain '$last', got: '${fieldText(TestFieldActivity.FIELD_PLAIN)}'", text.contains(last))
        assertTrue("Expected non-empty text after typing", text.trim().isNotEmpty())

        pressBack()
        assertKeyboardHidden()

        openField(TestFieldActivity.FIELD_PLAIN)
        assertKeyboardShown()
        val extra = tapAnyLetterKey().lowercase()
        SystemClock.sleep(200)
        val text2 = fieldText(TestFieldActivity.FIELD_PLAIN).lowercase()
        assertTrue("Expected text after re-show to contain '$extra', got: '${fieldText(TestFieldActivity.FIELD_PLAIN)}'", text2.contains(extra))
    }

    @Test
    fun imeSurvivesRotation() {
        launchTestFields()
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        val a = tapAnyLetterKey()
        SystemClock.sleep(200)

        try {
            device.setOrientationLeft()
        } catch (_: Throwable) {
            // Rotation not supported on this device/emulator config; skip assertion.
            return
        }
        device.waitForIdle()
        waitForActiveWindow()
        SystemClock.sleep(500)
        openField(TestFieldActivity.FIELD_PLAIN)
        assertKeyboardShown()
        val b = tapAnyLetterKey()
        SystemClock.sleep(300)

        val text = fieldText(TestFieldActivity.FIELD_PLAIN).lowercase()
        assertTrue(
            "Expected text after rotation to contain '$a' and '$b', got: '${fieldText(TestFieldActivity.FIELD_PLAIN)}'",
            text.contains(a.lowercase()) && text.contains(b.lowercase())
        )

        try { device.setOrientationNatural() } catch (_: Throwable) {}
        device.waitForIdle()
        waitForActiveWindow()
        SystemClock.sleep(500)
        openField(TestFieldActivity.FIELD_PLAIN)
        assertKeyboardShown()
        val c = tapAnyLetterKey()
        SystemClock.sleep(300)
        val text2 = fieldText(TestFieldActivity.FIELD_PLAIN).lowercase()
        assertTrue(
            "Expected text after rotation back to contain '$c', got: '${fieldText(TestFieldActivity.FIELD_PLAIN)}'",
            text2.contains(c.lowercase())
        )
    }
}
