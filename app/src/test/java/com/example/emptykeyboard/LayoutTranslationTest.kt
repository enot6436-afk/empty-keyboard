package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Перевод слова по таблице раскладок: QWERTY ↔ ЙЦУКЕН.
 *
 * Пользователь печатает не в той раскладке: «ghbdtn» вместо «привет» или
 * «руддщ» вместо «hello». Если перевод есть в словаре другой раскладки, он
 * занимает первый слот строки подсказок, нажатие заменяет слово, а пробел
 * заменяет его по настройке автопоправки.
 *
 * Проверка идёт по настоящим словарям из assets и по тому же конвейеру, что и
 * в приложении.
 */
class LayoutTranslationTest {

    private lateinit var keyboard: TestKeyboard

    @Before
    fun setUp() {
        keyboard = TestKeyboard(EmptyKeyboardService.Language.EN)
        keyboard.openDictionary(EmptyKeyboardService.Language.RU)
        keyboard.openDictionary(EmptyKeyboardService.Language.EN)
    }

    // --- таблица раскладок ----------------------------------------------------

    @Test
    fun латинскоеСловоПереводитсяВКириллицу() {
        assertEquals("привет", LayoutTranslation.translate("ghbdtn"))
        assertEquals("мир", LayoutTranslation.translate("vbh"))
    }

    @Test
    fun русскоеСловоПереводитсяВЛатиницу() {
        assertEquals("hello", LayoutTranslation.translate("руддщ"))
        assertEquals("ghbdtn", LayoutTranslation.translate("привет"))
    }

    @Test
    fun короткиеСловаНеПереводятся() {
        assertNull(LayoutTranslation.translate("gh"))
        assertNull(LayoutTranslation.translate("ру"))
    }

    @Test
    fun буквыБезПарыНеПереводятся() {
        // «ё», «ж», «э», «б» и «ю» стоят в русской раскладке на клавишах,
        // которых в QWERTY нет.
        assertNull(LayoutTranslation.translate("приёт"))
        assertNull(LayoutTranslation.translate("жизнь"))
    }

    @Test
    fun смешанныеСловаНеПереводятся() {
        assertNull(LayoutTranslation.translate("ghbdtn1"))
        assertNull(LayoutTranslation.translate("ghbдtn"))
        assertNull(LayoutTranslation.translate("ghbdtn.ru"))
    }

    // --- строка подсказок -----------------------------------------------------

    @Test
    fun переводЗанимаетПервыйСлот() {
        val slots = keyboard.slots("ghbdtn")
        assertEquals("привет", slots[0])
    }

    @Test
    fun переводОбратнойРаскладкиТожеПоказывается() {
        val russian = TestKeyboard(EmptyKeyboardService.Language.RU)
        russian.openDictionary(EmptyKeyboardService.Language.RU)
        russian.openDictionary(EmptyKeyboardService.Language.EN)
        val slots = russian.slots("руддщ")
        assertEquals("hello", slots[0])
    }

    @Test
    fun настоящееСловоНеПереводится() {
        // «the» есть в английском словаре: переводить нечего.
        val slots = keyboard.slots("the")
        assertTrue("«the» переведён: $slots", !slots.contains("тхе"))
    }

    @Test
    fun вСсылкиИПочтеПереводаНет() {
        val link = keyboard.slotsFor("example.com/ghbdtn")
        assertTrue("в ссылке есть перевод: $link", !link.contains("привет"))
        val mail = keyboard.slotsFor("ghbdtn@example.com")
        assertTrue("в почте есть перевод: $mail", !mail.contains("привет"))
    }

    // --- автопоправка ----------------------------------------------------------

    @Test
    fun пробелЗаменяетСловоПереводом() {
        val decision = keyboard.autocorrect("ghbdtn")
        assertNotNull("автопоправки нет", decision)
        assertEquals("привет", decision?.word)
    }
}
