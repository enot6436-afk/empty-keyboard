package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Разбор ответа сервиса, который пишет варианты ответа.
 *
 * Сервисы отвечают по-разному: кто-то оборачивает объект в блок кода, кто-то
 * добавляет свои слова вокруг, кто-то называет поля по-своему. Разбор должен
 * терпеть это, а не ронять панель.
 */
class ReplyProviderTest {

    @Test
    fun readsThreeVariantsFromJson() {
        val variants = parseReplyVariants(
            """{"short":"Ок","polite":"Спасибо, договорились","friendly":"Отлично, скоро увидимся"}"""
        )
        assertEquals("Ок", variants.short)
        assertEquals("Спасибо, договорились", variants.polite)
        assertEquals("Отлично, скоро увидимся", variants.friendly)
    }

    @Test
    fun readsVariantsFromCodeBlock() {
        val variants = parseReplyVariants(
            """
            ```json
            {"short":"Да","polite":"Хорошо, благодарю","friendly":"Класс, договорились"}
            ```
            """.trimIndent()
        )
        assertEquals("Да", variants.short)
        assertEquals("Хорошо, благодарю", variants.polite)
        assertEquals("Класс, договорились", variants.friendly)
    }

    @Test
    fun readsVariantsFromTextAroundJson() {
        val variants = parseReplyVariants(
            "Вот варианты: {\"short\":\"Да\",\"polite\":\"Спасибо\",\"friendly\":\"Супер\"} — выбирай."
        )
        assertEquals("Да", variants.short)
        assertEquals("Спасибо", variants.polite)
        assertEquals("Супер", variants.friendly)
    }

    @Test
    fun acceptsAlternativeFieldNames() {
        val variants = parseReplyVariants(
            """{"brief":"Ок","formal":"Благодарю","casual":"Принято"}"""
        )
        assertEquals("Ок", variants.short)
        assertEquals("Благодарю", variants.polite)
        assertEquals("Принято", variants.friendly)
    }

    @Test
    fun missingVariantIsFilledWithAnotherOne() {
        val variants = parseReplyVariants("""{"short":"Ок","polite":"","friendly":""}""")
        assertEquals("Ок", variants.short)
        assertEquals("Ок", variants.polite)
        assertEquals("Ок", variants.friendly)
    }

    @Test
    fun brokenAnswerIsReportedAsProviderError() {
        var failed = false
        try {
            parseReplyVariants("извините, не получилось")
        } catch (t: ReplyProviderException) {
            failed = true
            assertTrue(t.userMessage.isNotEmpty())
        }
        assertTrue("битый ответ должен быть понятной ошибкой", failed)
    }
}
