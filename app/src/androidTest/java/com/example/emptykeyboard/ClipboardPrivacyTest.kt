package com.example.emptykeyboard

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClipboardPrivacyTest : ImeTestBase() {

    @Test
    fun clipboardPasteWorksInNormalFieldButNotInPasswordField() {
        val marker = "EKP5CLIP" + (SystemClock.uptimeMillis() % 100000)
        setClipboard(marker)
        launchTestFields()

        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        assertTrue("Clipboard panel button should be present in normal field", openClipboardPanel())
        assertTrue("Clipboard item with marker should be visible in panel", tapClipboardItemContaining(marker))
        SystemClock.sleep(400)
        val normalText = fieldText(TestFieldActivity.FIELD_PLAIN)
        assertTrue("Marker should be pasted in normal field, got '$normalText'", normalText.contains(marker))

        openField(TestFieldActivity.FIELD_PASSWORD)
        clearField(TestFieldActivity.FIELD_PASSWORD)
        SystemClock.sleep(400)
        assertFalse("Clipboard panel must not open in password field", openClipboardPanel())
        val pwdText = fieldText(TestFieldActivity.FIELD_PASSWORD)
        assertFalse("Marker must not be pasted into password field, got '$pwdText'", pwdText.contains(marker))
    }

    @Test
    fun clipboardPanelClosesWhenSwitchingToPasswordField() {
        val marker = "EKP5CLOSE" + (SystemClock.uptimeMillis() % 100000)
        setClipboard(marker)
        launchTestFields()

        // Обычное поле: панель буфера должна открываться.
        openField(TestFieldActivity.FIELD_PLAIN)
        clearField(TestFieldActivity.FIELD_PLAIN)
        assertTrue("Clipboard panel should open in normal field", openClipboardPanel())

        // Переход в парольное поле: открытая панель обязана закрыться,
        // а содержимое буфера — не попасть в поле.
        openField(TestFieldActivity.FIELD_PASSWORD)
        SystemClock.sleep(750)
        assertFalse(
            "Clipboard panel must close when switching to password field; windows=${dumpWindowInfo()}",
            hasClipboardPanelVisible()
        )
        val pwdText = fieldText(TestFieldActivity.FIELD_PASSWORD)
        assertFalse("Marker must not appear in password field, got '$pwdText'", pwdText.contains(marker))

        // Положительный контроль: в обычном поле панель снова открывается,
        // иначе тест проходил бы и на полностью сломанной панели.
        openField(TestFieldActivity.FIELD_PLAIN)
        assertTrue("Clipboard panel should open again in normal field", openClipboardPanel())
    }

    private fun openClipboardPanel(): Boolean {
        var node = findNodeByDescContaining("Буфер") ?: findNodeByDescContaining("Clipboard")
        if (node == null) {
            // В ландшафте верхняя панель по умолчанию свёрнута (BK-69):
            // раскрываем её стрелкой и ищем кнопку буфера снова.
            val chevron = findNodeByDescContaining("Показать панель")
                ?: findNodeByDescContaining("Show toolbar")
            if (chevron != null) {
                val cr = android.graphics.Rect()
                chevron.getBoundsInScreen(cr)
                if (!cr.isEmpty) {
                    device.click(cr.centerX(), cr.centerY())
                    SystemClock.sleep(400)
                }
            }
            node = findNodeByDescContaining("Буфер") ?: findNodeByDescContaining("Clipboard")
        }
        if (node == null) return false
        val r = android.graphics.Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        // In password fields panel should refuse to show; click and then detect panel by "Очистить всё"/"Вставить текущее".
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

    private fun tapClipboardItemContaining(marker: String): Boolean {
        val deadline = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < deadline) {
            val node = findNode { n ->
                (n.text?.toString() ?: "").contains(marker)
            }
            if (node != null) {
                val r = android.graphics.Rect()
                node.getBoundsInScreen(r)
                device.click(r.centerX(), r.centerY())
                return true
            }
            SystemClock.sleep(200)
        }
        return false
    }
}
