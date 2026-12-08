package com.example.emptykeyboard

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * BK-51: поле «Проверить ввод» на главном экране не должно исчезать вместе
 * с контейнером шагов после первого введённого символа.
 */
@RunWith(AndroidJUnit4::class)
class MainStepsTest : ImeTestBase() {

    @Test
    fun testFieldKeepsTextWhileTyping() {
        val intent = Intent(targetContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        targetContext.startActivity(intent)

        val step = device.wait(Until.findObject(By.res(pkg, "main_step_test")), 5000)
        assertNotNull(
            "main_step_test must be visible; windows=${dumpWindowInfo()}",
            step
        )
        step!!.click()
        // Клик по шагу только показывает поле и просит фокус; на этом
        // устройстве клавиатуру открывает именно касание поля.
        val shownField = device.wait(Until.findObject(By.res(pkg, "main_test_input")), 5000)
        assertNotNull(
            "main_test_input must appear after tapping main_step_test; windows=${dumpWindowInfo()}",
            shownField
        )
        shownField!!.click()
        waitForKeyboard()
        waitForImeWindow()
        waitForTestInputFocus()

        val marks = List(3) { tapImeLetterKey() }

        val steps = device.wait(Until.findObject(By.res(pkg, "main_steps")), 3000)
        assertNotNull(
            "main_steps must stay visible while typing; windows=${dumpWindowInfo()}",
            steps
        )
        assertTrue(
            "main_steps must stay visible while typing",
            !steps!!.visibleBounds.isEmpty
        )

        val field = device.wait(Until.findObject(By.res(pkg, "main_test_input")), 3000)
        assertNotNull(
            "main_test_input must stay visible while typing; windows=${dumpWindowInfo()}",
            field
        )
        assertTrue(
            "main_test_input must stay visible while typing",
            !field!!.visibleBounds.isEmpty
        )
        val text = field.text ?: ""
        assertTrue(
            "main_test_input must contain all typed letters $marks, got '$text'",
            marks.all { text.contains(it, ignoreCase = true) }
        )
        assertTrue(
            "main_test_input must keep at least three characters, got '$text'",
            text.length >= 3
        )

        val check = device.wait(Until.findObject(By.res(pkg, "main_step_test_check")), 3000)
        assertNotNull(
            "main_step_test_check must be visible; windows=${dumpWindowInfo()}",
            check
        )
        assertTrue(
            "main_step_test_check must be visible",
            !check!!.visibleBounds.isEmpty
        )
    }

    /**
     * Поле показывается по клику на шаг, но фокус на медленном устройстве
     * приходит позже клавиатуры. Без этой паузы первые нажатия уходят в
     * пустоту, и тест падает не по проверяемой причине.
     */
    private fun waitForTestInputFocus(timeoutMs: Long = 5000) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val field = device.findObject(By.res(pkg, "main_test_input"))
            if (field != null && field.isFocused) return
            SystemClock.sleep(100)
        }
        throw AssertionError(
            "main_test_input must be focused before typing; windows=${dumpWindowInfo()}"
        )
    }

    /**
     * На главном экране есть живое превью клавиатуры, поэтому общий
     * [waitForKeyboard] и [tapAnyLetterKey] видят клавиши превью. Ждём
     * именно окно IME, иначе нажатия уходят в активность.
     */
    private fun waitForImeWindow(timeoutMs: Long = 5000) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            val ime = InstrumentationRegistry.getInstrumentation().uiAutomation.windows
                .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            if (ime?.root != null) return
            SystemClock.sleep(100)
        }
        throw AssertionError("IME window not visible; windows=${dumpWindowInfo()}")
    }

    /**
     * На главном экране есть живое превью клавиатуры, поэтому общий
     * [tapAnyLetterKey] может нажать клавишу превью, а не настоящую
     * клавиатуру. Ищем букву только в окне IME.
     */
    private fun tapImeLetterKey(): String {
        val windows = InstrumentationRegistry.getInstrumentation().uiAutomation.windows
        for (window in windows) {
            if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            val root = window.root ?: continue
            val key = findImeLetterKey(root) ?: continue
            val bounds = Rect()
            key.getBoundsInScreen(bounds)
            val mark = key.text.toString()
            device.click(bounds.centerX(), bounds.centerY())
            SystemClock.sleep(350)
            return mark
        }
        throw AssertionError("No IME letter key found; windows=${dumpWindowInfo()}")
    }

    private fun findImeLetterKey(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val text = node.text?.toString()
        if (node.className?.toString() == "android.widget.Button" &&
            text?.length == 1 &&
            text.first().isLetter() &&
            (node.parent?.childCount ?: 0) >= 5
        ) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findImeLetterKey(child)
            if (found != null) return found
        }
        return null
    }
}
