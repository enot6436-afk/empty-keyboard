package com.example.emptykeyboard.privacy

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.example.emptykeyboard.EmptyKeyboardService
import com.example.emptykeyboard.InputContextClassifier
import com.example.emptykeyboard.InputContextType
import com.example.emptykeyboard.SensitiveInput
import com.example.emptykeyboard.SourceScan
import com.example.emptykeyboard.UserModel
import com.example.emptykeyboard.EmptyKeyboardService.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4: пароли не попадают в словарь и в обучение.
 *
 * Проверка двухслойная: предикат и тип контекста — на настоящих константах
 * Android, а запись в модель — на настоящем `UserModel` (для запрещённых
 * типов `train` выходит до чтения файла и устройства не требует).
 */
class LearningPrivacyTest {

    private val text = InputType.TYPE_CLASS_TEXT
    private val password = text or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val noLearning = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

    @Test
    fun passwordAndNoLearningFieldsBlockLearning() {
        assertTrue(SensitiveInput.blocksLearning(password, 0))
        assertTrue(SensitiveInput.blocksLearning(text, noLearning))
        assertFalse(SensitiveInput.blocksLearning(text, 0))
    }

    @Test
    fun passwordFieldMapsToNonLearningContext() {
        val contexts = listOf(
            text or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        )
        for (type in contexts) {
            val context = InputContextClassifier.context(
                packageName = "com.example.chat",
                inputType = type,
                imeOptions = 0,
                hintText = "",
                fieldName = "",
                useApp = true
            )
            assertEquals("пароль должен давать тип PASSWORD: $type", InputContextType.PASSWORD, context.type)
            assertFalse("на пароле модель не учится", context.learns)
        }
    }

    @Test
    fun userModelIgnoresAllNonLearningContexts() {
        val model = UserModel(EmptyKeyboardService(), Language.RU)
        val secret = "hunter2-password"
        for (type in InputContextType.entries.filter { !it.learns }) {
            model.train(listOf(secret, "second"), 0, type) { true }
            assertEquals("на типе $type модель не должна учиться", 0.0, model.eventCount(type), 0.0)
            assertFalse("слово не должно попасть в словарь типа $type", model.isUserWord(secret, type))
        }
    }

    @Test
    fun allLearningEntriesPassThroughTheSingleGate() {
        val source = SourceScan.source("SuggestionEngine.kt")
        for (entry in listOf("learnWordCompleted", "learnSentenceCompleted")) {
            val body = SourceScan.functionBody("SuggestionEngine.kt", entry)
                ?: error("нет $entry")
            assertTrue("$entry должен идти через trainBoundary", body.contains("trainBoundary("))
        }
        val boundary = SourceScan.functionBody("SuggestionEngine.kt", "trainBoundary")
            ?: error("нет trainBoundary")
        assertTrue("trainBoundary обязан начинаться с гейта", boundary.contains("if (!learningAllowed()) return"))

        val allowed = SourceScan.functionBody("SuggestionEngine.kt", "learningAllowed")
            ?: error("нет learningAllowed")
        assertTrue("гейт пароля/«не учиться»", allowed.contains("service.learningBlocked()"))
        assertTrue("приватный режим запрещает обучение", allowed.contains("service.incognitoMode"))
        assertTrue("числовые поля не учат", allowed.contains("isNumericInput()"))
        assertTrue("подсказки выключены — обучения нет", allowed.contains("service.suggestionsEnabled"))
        assertTrue(
            "у контекста есть собственный признак обучения",
            source.contains("service.currentInputContext.learns")
        )
    }

    @Test
    fun baseDictionaryIsReadOnlyAndLearningGoesToUserModel() {
        val dictionary = SourceScan.source("WordDictionary.kt")
        assertTrue("словарь открывается только для чтения", dictionary.contains("MapMode.READ_ONLY"))
        assertFalse("словарь не переписывается", dictionary.contains("FileOutputStream"))
        assertFalse("словарь не открывается на запись", dictionary.contains("READ_WRITE"))

        assertTrue(
            "обучение хранится в usermodel_*.bin",
            Regex("""fun\s+modelFile\b[\s\S]{0,200}?usermodel_""")
                .containsMatchIn(SourceScan.source("UserModel.kt"))
        )
        for (name in listOf("SuggestionEngine.kt", "UserModel.kt")) {
            assertFalse(
                "$name не должен писать в словарные ассеты",
                SourceScan.source(name).contains("FileOutputStream(\"dict_")
            )
        }
    }
}
