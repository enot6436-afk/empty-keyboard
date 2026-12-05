package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar

/**
 * Сниппеты: файл со списком, разбор JSON и подстановка переменных.
 */
class SnippetFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun sample(id: String = "sn_1", trigger: String = "адрес") =
        Snippet(id = id, trigger = trigger, text = "ул. Ленина, 1")

    @Test
    fun savedSnippetsAreReadBackUnchanged() {
        val dir = folder.newFolder("snippets")
        assertTrue(SnippetFiles.write(dir, listOf(sample(), sample("sn_2", "почта"))))

        val read = SnippetFiles.read(dir)
        assertEquals(2, read.size)
        assertEquals("адрес", read[0].trigger)
        assertEquals("ул. Ленина, 1", read[0].text)
        assertEquals("почта", read[1].trigger)
    }

    @Test
    fun brokenFileDoesNotBreakTheRest() {
        val dir = folder.newFolder("snippets")
        SnippetFiles.write(dir, listOf(sample()))
        File(dir, "broken.json").writeText("{ это не json", Charsets.UTF_8)

        // Чужой файл в папке не мешает: читается только snippets.json.
        assertEquals(1, SnippetFiles.read(dir).size)
    }

    @Test
    fun brokenSnippetFileGivesEmptyList() {
        val dir = folder.newFolder("snippets")
        File(dir, SnippetFiles.FILE_NAME).writeText("{ это не json", Charsets.UTF_8)

        // Битый файл не ломает клавиатуру: список просто пустой.
        assertTrue(SnippetFiles.read(dir).isEmpty())
    }

    @Test
    fun missingDirectoryHasNoSnippets() {
        val dir = File(folder.root, "missing")
        assertTrue(SnippetFiles.read(dir).isEmpty())
    }

    @Test
    fun jsonKeepsEveryField() {
        val json = SnippetFiles.toJson(listOf(sample()))
        assertTrue(json.contains("\"trigger\""))
        assertTrue(json.contains("\"text\""))
        assertTrue(json.contains("\"version\""))

        val parsed = SnippetFiles.parse(json)
        assertEquals(1, parsed.size)
        assertEquals("sn_1", parsed[0].id)
        assertEquals("адрес", parsed[0].trigger)
        assertEquals("ул. Ленина, 1", parsed[0].text)
    }

    @Test
    fun plainArrayIsAlsoRead() {
        val json = """
            [
              { "trigger": "почта", "text": "vasya@example.com" },
              { "trigger": "адрес", "text": "ул. Ленина, 1" }
            ]
        """.trimIndent()
        val parsed = SnippetFiles.parse(json)
        assertEquals(2, parsed.size)
        assertEquals("почта", parsed[0].trigger)
    }

    @Test
    fun brokenJsonGivesEmptyList() {
        assertTrue(SnippetFiles.parse("{ это не json").isEmpty())
        assertTrue(SnippetFiles.parse("").isEmpty())
        assertTrue(SnippetFiles.parse("42").isEmpty())
    }

    @Test
    fun snippetWithoutTriggerIsSkipped() {
        val json = """
            { "snippets": [ { "text": "без триггера" }, { "trigger": "", "text": "пусто" } ] }
        """.trimIndent()
        assertTrue(SnippetFiles.parse(json).isEmpty())
    }

    @Test
    fun triggerIsNormalized() {
        assertEquals("адрес", SnippetFiles.normalizeTrigger("адрес"))
        assertEquals("адрес", SnippetFiles.normalizeTrigger(";адрес"))
        assertEquals("адрес", SnippetFiles.normalizeTrigger("  ;адрес  "))
        assertEquals("", SnippetFiles.normalizeTrigger(";"))
    }
}

/**
 * Переменные в тексте сниппета: {дата}, {время}, {день недели}, {буфер}.
 */
class SnippetExpanderTest {

    private val moment: Calendar = Calendar.getInstance().apply {
        set(2026, Calendar.NOVEMBER, 12, 15, 30, 0)
        set(Calendar.MILLISECOND, 0)
    }

    private fun expander(clipboard: String? = null) = SnippetExpander(
        clock = { moment },
        clipboard = { clipboard }
    )

    @Test
    fun dateIsSubstituted() {
        assertEquals("Сегодня 12.11.2026", expander().expand("Сегодня {дата}"))
    }

    @Test
    fun timeIsSubstituted() {
        assertEquals("В 15:30", expander().expand("В {время}"))
    }

    @Test
    fun weekdayIsSubstituted() {
        assertEquals("День недели: Четверг", expander().expand("День недели: {день недели}"))
    }

    @Test
    fun clipboardIsSubstituted() {
        assertEquals("Скопировано: текст", expander("текст").expand("Скопировано: {буфер}"))
    }

    @Test
    fun emptyClipboardGivesEmptyValue() {
        assertEquals("Скопировано: ", expander(null).expand("Скопировано: {буфер}"))
    }

    @Test
    fun unknownVariableStaysAsIs() {
        assertEquals("Имя {имя} не знаю", expander().expand("Имя {имя} не знаю"))
    }

    @Test
    fun textWithoutVariablesIsNotChanged() {
        assertEquals("обычный текст", expander().expand("обычный текст"))
    }

    @Test
    fun severalVariablesAreSubstituted() {
        val text = expander("буфер").expand("{день недели}, {дата}, {время}, {буфер}")
        assertEquals("Четверг, 12.11.2026, 15:30, буфер", text)
    }
}

/**
 * Триггер сниппета: слово с «;» под курсором.
 */
class SnippetTriggerTest {

    private val snippets = listOf(
        Snippet("sn_1", "адрес", "ул. Ленина, 1"),
        Snippet("sn_2", "адрес работы", "ул. Тверская, 7"),
        Snippet("sn_3", "почта", "vasya@example.com")
    )

    @Test
    fun triggerIsFound() {
        assertEquals("адрес", SnippetTrigger.triggerOf(";адрес"))
        assertEquals("адрес", SnippetTrigger.triggerOf("Напиши ;адрес"))
    }

    @Test
    fun wordWithoutSemicolonIsNotATrigger() {
        assertNull(SnippetTrigger.triggerOf("адрес"))
    }

    @Test
    fun semicolonWithoutWordIsNotATrigger() {
        assertNull(SnippetTrigger.triggerOf(";"))
        assertNull(SnippetTrigger.triggerOf("текст ; "))
    }

    @Test
    fun triggerDoesNotCrossWordBoundary() {
        assertNull(SnippetTrigger.triggerOf(";адрес текст"))
    }

    @Test
    fun punctuationIsNotPartOfTrigger() {
        assertNull(SnippetTrigger.triggerOf(";адрес,"))
    }

    @Test
    fun exactMatchIsFoundIgnoringCase() {
        val found = SnippetTrigger.matches(snippets, "АДРЕС")
        assertNotNull(found)
        assertEquals("адрес", found!!.trigger)
    }

    @Test
    fun bestMatchPrefersExactOne() {
        val found = SnippetTrigger.bestMatch(snippets, "адрес")
        assertNotNull(found)
        assertEquals("адрес", found!!.trigger)
    }

    @Test
    fun bestMatchFindsShortestPrefix() {
        val found = SnippetTrigger.bestMatch(snippets, "ад")
        assertNotNull(found)
        assertEquals("адрес", found!!.trigger)
    }

    @Test
    fun unknownTriggerHasNoMatch() {
        assertNull(SnippetTrigger.bestMatch(snippets, "телефон"))
    }
}
