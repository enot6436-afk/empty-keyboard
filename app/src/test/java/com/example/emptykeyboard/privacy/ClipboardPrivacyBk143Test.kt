package com.example.emptykeyboard.privacy

import com.example.emptykeyboard.SourceScan
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardPrivacyBk143Test {
    @Test
    fun clipboardPanelClosesOnSensitiveInputStart() {
        val onStart = SourceScan.functionBody("ClipboardPanel.kt", "onInputViewStarted")
            ?: error("нет onInputViewStarted")
        assertTrue(
            "onInputViewStarted должен закрывать/не показывать панель в чувствительном поле",
            onStart.contains("isSensitiveInput()") &&
                (onStart.contains("closeAll()") || onStart.contains("hide("))
        )

        val serviceStart = SourceScan.functionBody("EmptyKeyboardService.kt", "onStartInputView")
            ?: error("нет onStartInputView")
        val sensitiveGate = serviceStart.indexOf("isSensitiveInput()")
        val close = serviceStart.indexOf("clipboardPanel.closeAll()")
        assertTrue("onStartInputView должен проверять sensitive-поле", sensitiveGate >= 0)
        assertTrue("onStartInputView должен закрывать панель буфера в sensitive-поле", close > sensitiveGate)
    }

    @Test
    fun normalFieldStillUpdatesClipboardPanel() {
        val onStart = SourceScan.functionBody("ClipboardPanel.kt", "onInputViewStarted")
            ?: error("нет onInputViewStarted")
        assertTrue("обычный путь должен обновлять строки/панель", onStart.contains("updateRows()"))
    }
}
