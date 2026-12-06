package com.example.emptykeyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Матрица `inputType` × `imeOptions` для единого предиката P3.
 *
 * Проверяется, что пароль распознаётся во всех вариантах, а флаги «не
 * учиться» и «без подсказок» не смешиваются: каждый запрещает только своё.
 */
class SensitiveInputTest {

    private val text = InputType.TYPE_CLASS_TEXT
    private val number = InputType.TYPE_CLASS_NUMBER
    private val phone = InputType.TYPE_CLASS_PHONE
    private val textPassword = text or InputType.TYPE_TEXT_VARIATION_PASSWORD
    private val visiblePassword = text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    private val webPassword = text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
    private val numberPassword = number or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    private val noLearning = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    private val noSuggestionsFlag = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

    @Test
    fun textPasswordVariantsAreSensitive() {
        for (type in listOf(textPassword, visiblePassword, webPassword)) {
            assertTrue("пароль должен распознаваться: $type", SensitiveInput.isPassword(type))
            assertTrue(SensitiveInput.isSensitive(type, 0))
            assertTrue(SensitiveInput.blocksLearning(type, 0))
            assertTrue(SensitiveInput.blocksSuggestions(type, 0))
        }
    }

    @Test
    fun numberPasswordIsSensitiveRegardlessOfClassBits() {
        assertTrue(SensitiveInput.isPassword(numberPassword))
        assertTrue(SensitiveInput.isSensitive(numberPassword, 0))
        assertTrue(SensitiveInput.blocksLearning(numberPassword, 0))
        assertTrue(SensitiveInput.blocksSuggestions(numberPassword, 0))
    }

    @Test
    fun ordinaryFieldsAreNotSensitive() {
        for (type in listOf(text, number, phone)) {
            assertFalse("обычное поле не пароль: $type", SensitiveInput.isPassword(type))
            assertFalse(SensitiveInput.isSensitive(type, 0))
            assertFalse(SensitiveInput.blocksLearning(type, 0))
            assertFalse(SensitiveInput.blocksSuggestions(type, 0))
        }
        // Парольный вариант чужого класса паролем не считается.
        assertFalse(SensitiveInput.isPassword(phone or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
    }

    @Test
    fun noPersonalizedLearningBlocksOnlyLearning() {
        assertFalse(SensitiveInput.isSensitive(text, noLearning))
        assertTrue(SensitiveInput.blocksLearning(text, noLearning))
        assertFalse("подсказки при «не учиться» остаются", SensitiveInput.blocksSuggestions(text, noLearning))
        assertFalse(SensitiveInput.noSuggestions(text or noLearning))
    }

    @Test
    fun noSuggestionsBlocksOnlySuggestions() {
        val type = text or noSuggestionsFlag
        assertFalse(SensitiveInput.isSensitive(type, 0))
        assertFalse("обучение не запрещено одним лишь флагом подсказок", SensitiveInput.blocksLearning(type, 0))
        assertTrue(SensitiveInput.blocksSuggestions(type, 0))
        assertFalse(SensitiveInput.noPersonalizedLearning(0))
    }

    @Test
    fun bothFlagsKeepTheirOwnMeaningAndAreBothBlocked() {
        val type = text or noSuggestionsFlag
        assertTrue(SensitiveInput.blocksLearning(text, noLearning))
        assertTrue(SensitiveInput.blocksSuggestions(type, noLearning))
        assertTrue(SensitiveInput.blocksLearning(type, noLearning))
    }

    @Test
    fun passwordPlusFlagsStillSensitive() {
        assertTrue(SensitiveInput.isSensitive(textPassword, noLearning))
        assertTrue(SensitiveInput.isSensitive(textPassword or noSuggestionsFlag, 0))
        assertTrue(SensitiveInput.blocksLearning(textPassword, noLearning))
        assertTrue(SensitiveInput.blocksSuggestions(textPassword or noSuggestionsFlag, 0))
    }

    @Test
    fun noSuggestionsFlagIgnoredForNonTextClasses() {
        assertFalse(SensitiveInput.noSuggestions(number or noSuggestionsFlag))
        assertFalse(SensitiveInput.noSuggestions(phone or noSuggestionsFlag))
        assertTrue(SensitiveInput.noSuggestions(text or noSuggestionsFlag))
    }
}
