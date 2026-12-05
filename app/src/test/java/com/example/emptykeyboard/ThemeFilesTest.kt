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

/**
 * Темы пользователя на диске: запись, чтение, битый файл.
 */
class ThemeFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun sample(id: String = "user_1", name: String = "Своя") = KeyboardTheme(
        id = id,
        name = name,
        category = ThemeDefaults.USER_CATEGORY,
        author = "Автор",
        colors = ThemeDefaults.colors,
        background = ThemeDefaults.background,
        key = ThemeDefaults.key,
        font = ThemeDefaults.font,
        hints = ThemeDefaults.hints,
        effects = ThemeDefaults.effects,
        sound = ThemeDefaults.sound,
        space = ThemeDefaults.space,
        toolbar = ThemeDefaults.toolbar,
        isCustom = true
    )

    @Test
    fun savedThemeIsReadBackUnchanged() {
        val dir = folder.newFolder("themes")
        val theme = sample()
        assertTrue(ThemeFiles.write(dir, theme))

        val read = ThemeFiles.readAll(dir)
        assertEquals(1, read.size)
        val stored = read.first()
        assertEquals(theme.id, stored.id)
        assertEquals(theme.name, stored.name)
        assertEquals(theme.category, stored.category)
        assertEquals(theme.author, stored.author)
        assertEquals(theme.colors.keyFill, stored.colors.keyFill)
        assertEquals(theme.colors.suggestionText, stored.colors.suggestionText)
        assertEquals(theme.key.radius, stored.key.radius, 0.001f)
        assertEquals(theme.font.caps, stored.font.caps)
        assertEquals(theme.effects.durationMs, stored.effects.durationMs)
        assertEquals(theme.space.label, stored.space.label)
        assertTrue(stored.isCustom)
    }

    @Test
    fun brokenFileDoesNotBreakTheRest() {
        val dir = folder.newFolder("themes")
        ThemeFiles.write(dir, sample("user_1", "Первая"))
        ThemeFiles.write(dir, sample("user_2", "Вторая"))
        File(dir, "broken.json").writeText("{ это не json", Charsets.UTF_8)

        val read = ThemeFiles.readAll(dir)
        assertEquals(2, read.size)
        assertEquals(listOf("user_1", "user_2"), read.map { it.id })
    }

    @Test
    fun identicalThemesCollapseToTheNewest() {
        val dir = folder.newFolder("themes")
        ThemeFiles.write(dir, sample("user_old"))
        ThemeFiles.write(dir, sample("user_new"))
        val old = File(dir, ThemeFiles.fileName("user_old"))
        val new = File(dir, ThemeFiles.fileName("user_new"))
        old.setLastModified(1_000_000L)
        new.setLastModified(2_000_000L)

        val read = ThemeFiles.readAll(dir)
        assertEquals(1, read.size)
        assertEquals("user_new", read.first().id)
        // Дубликат убран с диска, а не просто скрыт.
        assertFalse(old.exists())
        assertTrue(new.exists())
    }

    @Test
    fun emptyDirectoryHasNoThemes() {
        val dir = folder.newFolder("empty")
        assertTrue(ThemeFiles.readAll(dir).isEmpty())
    }

    @Test
    fun missingDirectoryHasNoThemes() {
        val dir = File(folder.root, "missing")
        assertTrue(ThemeFiles.readAll(dir).isEmpty())
    }

    @Test
    fun themeIsDeletedById() {
        val dir = folder.newFolder("themes")
        ThemeFiles.write(dir, sample("user_1"))
        assertTrue(ThemeFiles.delete(dir, "user_1"))
        assertTrue(ThemeFiles.readAll(dir).isEmpty())
        // Удаление отсутствующей темы не считается ошибкой.
        assertTrue(ThemeFiles.delete(dir, "user_1"))
    }

    @Test
    fun fileNameIsSafe() {
        assertEquals("user_1.json", ThemeFiles.fileName("user_1"))
        assertEquals("a_b_c.json", ThemeFiles.fileName("a/b c"))
        assertEquals("theme.json", ThemeFiles.fileName(""))
    }
}

/**
 * Перенос тем прежней версии в новый формат.
 *
 * Прежняя версия держала темы в настройках в плоском виде; теперь
 * они становятся обычными пакетами в приватной папке.
 */
class ThemeMigrationTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val legacyTheme = """
        {
          "id": "user_42",
          "name": "Старая тема",
          "backgroundColor": "#101010",
          "letterKeyColor": "#202020",
          "digitKeyColor": "#303030",
          "serviceKeyColor": "#404040",
          "pressedColor": "#505050",
          "accentColor": "#606060",
          "textColor": "#707070",
          "serviceTextColor": "#808080",
          "suggestionBarColor": "#909090",
          "outlineColor": "#A0A0A0",
          "cornerRadius": 7,
          "shape": "circle",
          "gap": 4
        }
    """.trimIndent()

    @Test
    fun legacyThemeBecomesPackage() {
        val theme = ThemeJson.parseLegacy(Json.parseObject(legacyTheme)!!)
        assertNotNull(theme)
        assertEquals("user_42", theme!!.id)
        assertEquals("Старая тема", theme.name)
        assertEquals(ThemeDefaults.USER_CATEGORY, theme.category)
        assertEquals(0xFF202020.toInt(), theme.colors.keyFill)
        assertEquals(0xFFA0A0A0.toInt(), theme.colors.border)
        assertEquals(7f, theme.key.radius, 0.001f)
        assertEquals("circle", theme.key.shape)
        assertEquals(4f, theme.key.gap, 0.001f)
    }

    @Test
    fun legacyThemeKeepsWorkingAfterMigration() {
        val theme = ThemeJson.parseLegacy(Json.parseObject(legacyTheme)!!)!!
        val dir = folder.newFolder("themes")
        assertTrue(ThemeFiles.write(dir, theme))

        val migrated = ThemeFiles.readAll(dir).first()
        assertEquals(theme.id, migrated.id)
        assertEquals(theme.colors.keyFill, migrated.colors.keyFill)
        assertEquals(theme.colors.border, migrated.colors.border)
        assertEquals(theme.key.shape, migrated.key.shape)
        assertEquals(theme.key.radius, migrated.key.radius, 0.001f)
    }

    @Test
    fun brokenLegacyThemeIsSkipped() {
        val broken = ThemeJson.parseLegacy(mapOf("name" to "Без идентификатора"))
        assertNull(broken)
    }

    @Test
    fun oldSelectionBecomesNewFormat() {
        // Прежняя версия: встроенная тема — просто по идентификатору,
        // своя — с префиксом `custom:`.
        assertEquals("builtin:dark", ThemeStore.migrateSelection("dark", emptyMap()))
        assertEquals("user:user_42", ThemeStore.migrateSelection("custom:user_42", emptyMap()))
        // Уже переведённый выбор остаётся как есть.
        assertEquals("builtin:dark", ThemeStore.migrateSelection("builtin:dark", emptyMap()))
        assertEquals("user:user_42", ThemeStore.migrateSelection("user:user_42", emptyMap()))
    }

    @Test
    fun renamedThemeKeepsBeingSelected() {
        val renamed = mapOf("brown" to "brown_1a2b")
        assertEquals("user:brown_1a2b", ThemeStore.migrateSelection("custom:brown", renamed))
        assertEquals("user:brown_1a2b", ThemeStore.migrateSelection("user:brown", renamed))
        // Темы, которых не было при переносе, остаются как были.
        assertEquals("user:missing", ThemeStore.migrateSelection("custom:missing", renamed))
    }
}
