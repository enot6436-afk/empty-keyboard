package com.example.emptykeyboard

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * BK-54: эмодзи-панель на клавиатуре.
 *
 * Проверяет вставку эмодзи из панели в обычном поле и блокировку в пароле.
 */
@RunWith(AndroidJUnit4::class)
class EmojiPanelTest : ImeTestBase() {

    private companion object {
        const val EMOJI_BUTTON = "Эмодзи"
        const val EMOJI_SAMPLE = "😀"
    }

    @Before
    fun showToolbar() {
        // Кнопка эмодзи живёт в верхней панели: панель должна быть развёрнута.
        setBoolPref(PREF_TOOLBAR_COLLAPSED, false)
    }

    @Test
    fun emojiPanelInsertsEmoji() {
        launchTestFields()
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        // Панель могла быть пересобрана: после открытия поля даём клавиатуре устояться.
        SystemClock.sleep(500)

        val emojiButton = findNodeByDescContaining(EMOJI_BUTTON)
        assertNotNull("Кнопка «Эмодзи» не найдена", emojiButton)
        clickNodeCenter(emojiButton!!)
        assertTrue("Панель эмодзи не открылась", waitForDesc(EMOJI_SAMPLE, 4000))

        val emojiNode = findNodeByDescContaining(EMOJI_SAMPLE)
        assertNotNull("Эмодзи $EMOJI_SAMPLE не найден в панели", emojiNode)
        clickNodeCenter(emojiNode!!)
        SystemClock.sleep(500)

        val text = fieldText(TestFieldActivity.FIELD_PLAIN)
        assertTrue("Эмодзи не вставился: «$text»", text.contains(EMOJI_SAMPLE))

        // Панель остаётся открытой после вставки.
        assertTrue("Панель закрылась после вставки", hasDesc(EMOJI_SAMPLE))

        // Повторный тап по кнопке закрывает панель.
        val emojiButtonAgain = findNodeByDescContaining(EMOJI_BUTTON)
        assertNotNull("Кнопка «Эмодзи» не найдена перед закрытием", emojiButtonAgain)
        clickNodeCenter(emojiButtonAgain!!)
        SystemClock.sleep(500)
        assertFalse("Панель эмодзи не закрылась", hasDesc(EMOJI_SAMPLE))
    }

    @Test
    fun emojiPanelBlockedInPasswordField() {
        launchTestFields()
        openField(TestFieldActivity.FIELD_PASSWORD)
        SystemClock.sleep(800)

        val emojiButton = findNodeByDescContaining(EMOJI_BUTTON)
        assertNotNull("Кнопка «Эмодзи» не найдена в поле пароля", emojiButton)
        assertFalse("Кнопка «Эмодзи» должна быть неактивна в поле пароля", emojiButton!!.isEnabled)

        clickNodeCenter(emojiButton)
        SystemClock.sleep(600)

        assertFalse("Панель эмодзи открылась в поле пароля", hasDesc(EMOJI_SAMPLE))
        val text = fieldText(TestFieldActivity.FIELD_PASSWORD)
        assertFalse("Эмодзи попал в поле пароля: «$text»", text.contains(EMOJI_SAMPLE))
    }

    private fun hasDesc(fragment: String): Boolean = findNodeByDescContaining(fragment) != null

    private fun waitForDesc(fragment: String, timeoutMs: Long): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (hasDesc(fragment)) return true
            SystemClock.sleep(150)
        }
        return false
    }

    private fun clickNodeCenter(node: AccessibilityNodeInfo) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        assertFalse("У узла пустые границы: ${node.contentDescription}", rect.isEmpty)
        device.click(rect.centerX(), rect.centerY())
    }
}
