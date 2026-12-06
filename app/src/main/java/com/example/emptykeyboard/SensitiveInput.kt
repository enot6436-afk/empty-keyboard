package com.example.emptykeyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Единый предикат чувствительности поля ввода (этап P3).
 *
 * Здесь живёт вся логика распознавания полей, где нельзя учиться, подсказывать
 * или читать текст. Раньше она была размазана по сервису и классификатору
 * контекста; теперь сервис, конвейер и панели спрашивают один объект.
 *
 * Три ограничения намеренно разделены:
 *
 *  * пароль (`PASSWORD`, `VISIBLE_PASSWORD`, `WEB_PASSWORD`,
 *    `NUMBER_VARIATION_PASSWORD`) — жёсткая приватность: в таком поле
 *    отключаются текст, подсказки, обучение, буфер, сниппеты, голос,
 *    перевод, ответ, скриншоты, свайп, калькулятор и перевод раскладки;
 *  * `IME_FLAG_NO_PERSONALIZED_LEARNING` — запрет обучения, но подсказки
 *    остаются;
 *  * `TYPE_TEXT_FLAG_NO_SUGGESTIONS` — запрет подсказок, но обучение не
 *    запрещается.
 *
 * Смешивать два последних флага нельзя: приложение может попросить «не
 * запоминай меня», продолжая показывать подсказки, или наоборот.
 */
internal object SensitiveInput {

    /** Поле-пароль любого поддерживаемого класса и варианта. */
    fun isPassword(inputType: Int): Boolean {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputClass) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /**
     * Чувствительное поле: с текстом нельзя работать ни одной функции.
     *
     * Это ровно поле-пароль. Флаги «не учиться» и «без подсказок» сюда не
     * входят: у них свои, более узкие запреты ([blocksLearning] и
     * [blocksSuggestions]). Параметр [imeOptions] оставлен в сигнатуре,
     * чтобы вызывающий код передавал поле целиком и не заводил вторую
     * проверку рядом.
     */
    fun isSensitive(inputType: Int, imeOptions: Int): Boolean = isPassword(inputType)

    /** Поле просит не запоминать ввод (флаг редактора). */
    fun noPersonalizedLearning(imeOptions: Int): Boolean =
        imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0

    /** Поле просит не показывать подсказки (флаг типа текста). */
    fun noSuggestions(inputType: Int): Boolean {
        if (inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        return inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
    }

    /** Можно ли учиться на этом поле. */
    fun blocksLearning(inputType: Int, imeOptions: Int): Boolean =
        isPassword(inputType) || noPersonalizedLearning(imeOptions)

    /** Можно ли показывать подсказки и всё, что на них опирается. */
    fun blocksSuggestions(inputType: Int, imeOptions: Int): Boolean =
        isPassword(inputType) || noSuggestions(inputType)
}
