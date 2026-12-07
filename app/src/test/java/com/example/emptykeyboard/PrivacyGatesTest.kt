package com.example.emptykeyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Гейты приватности P3: в парольном поле ни одна функция не работает,
 * даже если интерфейс её спрятал.
 *
 * Проверка двухслойная:
 *
 *  * предикат `SensitiveInput` — на настоящих константах Android;
 *  * исходники — что каждый метод-операция действительно спрашивает гейт.
 *
 * Если гейт удалить, тест падает: это заготовка мутационной проверки P4.
 */
class PrivacyGatesTest {

    private val text = InputType.TYPE_CLASS_TEXT
    private val password = text or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val noLearning = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    private val noSuggestions = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

    @Test
    fun learningIsOffForPasswordAndNoLearningFlag() {
        assertTrue(SensitiveInput.blocksLearning(password, 0))
        assertTrue(SensitiveInput.blocksLearning(text, noLearning))
        assertFalse(SensitiveInput.blocksLearning(text, 0))
        // Флаг «без подсказок» сам по себе обучение не запрещает.
        assertFalse(SensitiveInput.blocksLearning(text or noSuggestions, 0))
        assertBodyContains("SuggestionEngine.kt", "learningAllowed", "service.learningBlocked()")
    }

    @Test
    fun suggestionsAreOffForPasswordAndNoSuggestionsFlag() {
        assertTrue(SensitiveInput.blocksSuggestions(password, 0))
        assertTrue(SensitiveInput.blocksSuggestions(text or noSuggestions, 0))
        assertFalse("флаг «не учиться» не запрещает подсказки", SensitiveInput.blocksSuggestions(text, noLearning))
        for (function in listOf("requestUpdate", "requestSwipe", "scheduleTouchSearch")) {
            assertBodyContains("SuggestionPipeline.kt", function, "service.suggestionsBlocked()")
        }
    }

    @Test
    fun snippetPanelAndInsertionAreGated() {
        assertBodyContains("InputActions.kt", "expandSnippet", "service.isSensitiveInput()")
        assertBodyContains("InputActions.kt", "applySnippet", "service.isSensitiveInput()")
        assertBodyContains("SnippetPanel.kt", "findMatch", "service.isSensitiveInput()")
        assertBodyContains("SnippetPanel.kt", "expand", "service.isSensitiveInput()")
    }

    @Test
    fun textInsertionMethodsAreGated() {
        val gates = mapOf(
            "pasteText" to "service.isSensitiveInput()",
            "commitVoiceText" to "service.isSensitiveInput()",
            "applyReply" to "service.isSensitiveInput()",
            "applyTranslation" to "service.isSensitiveInput()",
            "textForTranslation" to "service.isSensitiveInput()"
        )
        for ((function, gate) in gates) {
            assertBodyContains("InputActions.kt", function, gate)
        }
    }

    @Test
    fun swipeAndAutocorrectAreGated() {
        assertBodyContains("InputActions.kt", "commitSwipeWord", "service.suggestionsBlocked()")
        assertBodyContains("SuggestionEngine.kt", "submitSwipe", "service.suggestionsBlocked()")
        assertBodyContains("InputActions.kt", "tryAutocorrect", "service.suggestionsBlocked()")
        assertTrue(
            "старт свайпа в касаниях должен учитывать гейт",
            SourceScan.source("KeyboardTouchHandler.kt").contains("!service.suggestionsBlocked()")
        )
    }

    @Test
    fun suggestionAndCalculatorMethodsAreGated() {
        for (function in listOf("applySuggestion", "insertExpressionResult", "replacePreviousWord")) {
            assertBodyContains("InputActions.kt", function, "service.suggestionsBlocked()")
        }
    }

    @Test
    fun clipboardHistoryDoesNotReadOrStoreInPasswordField() {
        assertTrue(
            "парольное поле должно проверяться единым предикатом",
            SourceScan.source("ClipboardHistory.kt")
                .contains("private fun isPasswordField(): Boolean = service.isSensitiveInput()")
        )
        assertBodyContains("ClipboardHistory.kt", "captureCurrentClip", "isPasswordField()")
        assertBodyContains("ClipboardHistory.kt", "freshClipText", "isPasswordField()")
    }

    @Test
    fun clipboardPanelHidesCapsuleAndScreenshotsInPasswordField() {
        for (function in listOf("shouldShowCapsule", "shouldShowScreenshot", "sendScreenshot", "onClipCaptured")) {
            assertBodyContains("ClipboardPanel.kt", function, "service.isSensitiveInput()")
        }
    }

    @Test
    fun voiceTranslationReplyAndScreenshotsAreGated() {
        assertBodyContains("VoiceInput.kt", "start", "service.isSensitiveInput()")
        assertBodyContains("VoiceInput.kt", "updateAvailability", "service.isSensitiveInput()")
        assertBodyContains("TranslationPanel.kt", "translateTo", "service.isSensitiveInput()")
        assertBodyContains("TranslationPanel.kt", "openList", "service.isSensitiveInput()")
        assertBodyContains("ReplyPanel.kt", "open", "service.isSensitiveInput()")
        assertBodyContains("ReplyPanel.kt", "send", "service.isSensitiveInput()")
        assertBodyContains("RecentScreenshot.kt", "fieldAcceptsImages", "service.isSensitiveInput()")
        assertBodyContains("RecentScreenshot.kt", "commitShot", "fieldAcceptsImages()")
    }

    @Test
    fun inputContextUsesSinglePasswordPredicate() {
        val source = SourceScan.source("InputContext.kt")
        assertTrue(source.contains("SensitiveInput.isPassword(inputType)"))
        assertFalse(
            "парольные варианты не должны дублироваться в классификаторе",
            source.contains("TYPE_TEXT_VARIATION_PASSWORD") ||
                source.contains("TYPE_NUMBER_VARIATION_PASSWORD")
        )
    }

    private fun assertBodyContains(file: String, function: String, gate: String) {
        val body = SourceScan.functionBody(file, function)
        assertNotNull("в $file нет функции $function", body)
        assertTrue(
            "$file#$function должен содержать гейт «$gate»",
            body!!.contains(gate)
        )
    }
}
