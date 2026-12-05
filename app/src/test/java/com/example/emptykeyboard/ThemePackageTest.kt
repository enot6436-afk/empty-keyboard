package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Пакет темы: разбор JSON, значения по умолчанию и битые файлы.
 *
 * Формат пакета проверяется на JVM: android-классы тут не нужны.
 */
class ThemePackageTest {

    @Test
    fun minimalPackageGetsDefaultValues() {
        val theme = ThemeJson.parse("""{"id":"min","name":"Минимальная"}""")
        assertNotNull(theme)
        assertEquals("min", theme!!.id)
        assertEquals("Минимальная", theme.name)
        assertEquals(ThemeDefaults.colors.background, theme.colors.background)
        assertEquals(ThemeDefaults.colors.keyFill, theme.colors.keyFill)
        assertEquals(ThemeDefaults.key.shape, theme.key.shape)
        assertEquals(ThemeDefaults.key.radius, theme.key.radius, 0.001f)
        assertEquals(ThemeDefaults.font.family, theme.font.family)
        assertEquals(ThemeDefaults.effects.press, theme.effects.press)
        assertEquals(ThemeDefaults.space.label, theme.space.label)
        assertEquals(ThemeDefaults.sound.set, theme.sound.set)
    }

    @Test
    fun brokenJsonDoesNotProduceTheme() {
        assertNull(ThemeJson.parse("{"))
        assertNull(ThemeJson.parse("не json"))
        assertNull(ThemeJson.parse("[1, 2, 3]"))
        assertNull(ThemeJson.parse(""))
    }

    @Test
    fun brokenJsonLeavesFallbackTheme() {
        val fallback = ThemeDefaults.fallback
        assertNotNull(fallback)
        assertTrue("у запасной темы должны быть цвета", fallback.colors.background != 0)
        assertTrue(fallback.colors.text != 0)
    }

    @Test
    fun unknownValuesFallBackToDefaults() {
        val theme = ThemeJson.parse(
            """
            {
              "id": "x",
              "colors": { "text": "не цвет" },
              "key": { "shape": "blend" },
              "background": { "type": "volcano" },
              "font": { "family": "comic" },
              "effects": { "press": "explode" }
            }
            """.trimIndent()
        )
        assertNotNull(theme)
        assertEquals(ThemeDefaults.colors.text, theme!!.colors.text)
        assertEquals(ThemeDefaults.key.shape, theme.key.shape)
        assertEquals(ThemeDefaults.background.type, theme.background.type)
        assertEquals(ThemeDefaults.font.family, theme.font.family)
        assertEquals(ThemeDefaults.effects.press, theme.effects.press)
    }

    @Test
    fun outOfRangeValuesAreClamped() {
        val theme = ThemeJson.parse(
            """
            {
              "id": "x",
              "key": { "glassAlpha": 500, "radius": 900 },
              "effects": { "durationMs": 5000 }
            }
            """.trimIndent()
        )
        assertNotNull(theme)
        assertEquals(ThemeDefaults.MAX_GLASS_ALPHA, theme!!.key.glassAlpha)
        assertEquals(40f, theme.key.radius, 0.001f)
        assertEquals(ThemeDefaults.MAX_EFFECT_DURATION_MS, theme.effects.durationMs)
    }

    @Test
    fun packageSurvivesRoundTrip() {
        val original = ThemeJson.parse(BuiltInThemes.dir().resolve("01_brown.json").readText())
        assertNotNull(original)
        val again = ThemeJson.parse(ThemeJson.toJson(original!!))
        assertNotNull(again)
        assertEquals(original.id, again!!.id)
        assertEquals(original.name, again.name)
        assertEquals(original.category, again.category)
        assertEquals(original.author, again.author)
        assertEquals(original.colors.background, again.colors.background)
        assertEquals(original.colors.keyFill, again.colors.keyFill)
        assertEquals(original.colors.border, again.colors.border)
        assertEquals(original.key.shape, again.key.shape)
        assertEquals(original.key.radius, again.key.radius, 0.001f)
        assertEquals(original.key.gap, again.key.gap, 0.001f)
        assertEquals(original.font.family, again.font.family)
        assertEquals(original.font.caps, again.font.caps)
        assertEquals(original.hints.show, again.hints.show)
        assertEquals(original.effects.press, again.effects.press)
        assertEquals(original.space.label, again.space.label)
        assertEquals(original.toolbar.style, again.toolbar.style)
    }

    @Test
    fun legacyThemeKeepsItsColors() {
        val legacy = """
            {
              "id": "user_1",
              "name": "Старая",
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
              "cornerRadius": 9,
              "shape": "circle",
              "gap": 5
            }
        """.trimIndent()
        val theme = ThemeJson.parseLegacy(Json.parseObject(legacy)!!)
        assertNotNull(theme)
        assertEquals("user_1", theme!!.id)
        assertEquals(0xFF101010.toInt(), theme.colors.background)
        assertEquals(0xFF202020.toInt(), theme.colors.keyFill)
        assertEquals(0xFF303030.toInt(), theme.colors.digitFill)
        assertEquals(0xFF404040.toInt(), theme.colors.specialFill)
        assertEquals(0xFF505050.toInt(), theme.colors.keyFillPressed)
        assertEquals(0xFF606060.toInt(), theme.colors.accent)
        assertEquals(0xFF707070.toInt(), theme.colors.text)
        assertEquals(0xFF808080.toInt(), theme.colors.specialText)
        assertEquals(0xFF909090.toInt(), theme.colors.suggestionBar)
        assertEquals(0xFFA0A0A0.toInt(), theme.colors.border)
        assertEquals(9f, theme.key.radius, 0.001f)
        assertEquals("circle", theme.key.shape)
        assertEquals(5f, theme.key.gap, 0.001f)
    }
}
