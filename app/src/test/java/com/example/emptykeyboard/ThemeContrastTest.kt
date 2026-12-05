package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Темы, входящие в приложение: файлы `assets/themes/<файл>.json`.
 *
 * Файлы читаются с диска — так проверяются именно те темы, что
 * поедут в сборке.
 */
object BuiltInThemes {

    /** Папка со встроенными темами: ищется от рабочего каталога модуля. */
    fun dir(): File {
        val candidates = listOf(
            File("src/main/assets/themes"),
            File("app/src/main/assets/themes"),
            File("../app/src/main/assets/themes")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Папка со встроенными темами не найдена: ${candidates.joinToString()}")
    }

    /** Все встроенные темы, прочитанные из файлов. */
    fun all(): List<KeyboardTheme> {
        val files = dir().listFiles { file -> file.isFile && file.name.endsWith(".json") }
            ?: error("Нет файлов со встроенными темами")
        return files.sortedBy { it.name }.mapNotNull { file ->
            val theme = ThemeJson.parse(file.readText())
            assertNotNull("Тема ${file.name} не читается", theme)
            theme!!
        }
    }
}

/**
 * Контраст текста и фона во встроенных темах.
 *
 * Текст на фоне должен читаться: контраст не ниже 4.5. Иначе в теме, где
 * цвет подписи совпадает с цветом фона (например, бирюза на бирюзе), подсказка
 * или подпись клавиши пропадает.
 */
class ThemeContrastTest {

    @Test
    fun everyPresetKeepsTextReadableOnEverySurface() {
        for (theme in BuiltInThemes.all()) {
            for (surface in ThemeSurfaces.all(theme)) {
                val ratio = Contrast.contrastRatio(surface.text, surface.background)
                assertTrue(
                    "тема ${theme.id}: ${surface.name} — контраст $ratio ниже ${Contrast.MIN_RATIO}",
                    ratio >= Contrast.MIN_RATIO
                )
            }
        }
    }

    @Test
    fun middleSuggestionSlotIsReadableOnAccent() {
        for (theme in BuiltInThemes.all()) {
            val surface = ThemeSurfaces.suggestionCenter(theme)
            val ratio = Contrast.contrastRatio(surface.text, surface.background)
            assertTrue(
                "тема ${theme.id}: средняя подсказка — контраст $ratio",
                ratio >= Contrast.MIN_RATIO
            )
        }
    }

    @Test
    fun contrastRatioOfKnownColors() {
        assertEquals(21.0, Contrast.contrastRatio(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.001)
        assertEquals(1.0, Contrast.contrastRatio(0xFF123456.toInt(), 0xFF123456.toInt()), 0.001)
    }

    @Test
    fun readableOnKeepsPreferredColorWhenItIsReadable() {
        val bg = 0xFF000000.toInt()
        val preferred = 0xFFFFFFFF.toInt()
        assertEquals(preferred, Contrast.readableOn(bg, preferred))
    }

    @Test
    fun readableOnFallsBackToBlackOrWhite() {
        // Бирюза на бирюзе: контраста нет, текстом станет чёрный.
        val turquoise = 0xFF03DAC6.toInt()
        val result = Contrast.readableOn(turquoise, turquoise)
        assertTrue(
            "цвет $result не читается на бирюзовом",
            Contrast.contrastRatio(result, turquoise) >= Contrast.MIN_RATIO
        )
        assertTrue(result == Contrast.BLACK || result == Contrast.WHITE)
    }
}
