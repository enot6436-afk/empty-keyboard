package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Настройки обоев: запись, чтение, битый документ и уменьшение картинки.
 */
class WallpaperFilesTest {

    private fun sample() = WallpaperSettings(
        id = "wp_1",
        name = "Обои 1",
        scale = 1.5f,
        offsetX = 0.25f,
        offsetY = -0.5f,
        dim = 0.3f,
        blur = 0.2f,
        keyTransparency = 40
    )

    @Test
    fun settingsSurviveRoundTrip() {
        val settings = sample()
        val read = WallpaperFiles.readSettings(WallpaperFiles.toJson(settings), "fallback")
        assertNotNull(read)
        val stored = read!!
        assertEquals(settings.id, stored.id)
        assertEquals(settings.name, stored.name)
        assertEquals(settings.scale, stored.scale, 0.001f)
        assertEquals(settings.offsetX, stored.offsetX, 0.001f)
        assertEquals(settings.offsetY, stored.offsetY, 0.001f)
        assertEquals(settings.dim, stored.dim, 0.001f)
        assertEquals(settings.blur, stored.blur, 0.001f)
        assertEquals(settings.keyTransparency, stored.keyTransparency)
    }

    @Test
    fun brokenDocumentIsSkipped() {
        assertNull(WallpaperFiles.readSettings("{ это не json", "wp_1"))
    }

    @Test
    fun missingFieldsGetDefaultValues() {
        val read = WallpaperFiles.readSettings("""{"id":"wp_2"}""", "fallback")
        assertNotNull(read)
        val stored = read!!
        assertEquals("wp_2", stored.id)
        assertEquals("Обои", stored.name)
        assertEquals(1f, stored.scale, 0.001f)
        assertEquals(0f, stored.dim, 0.001f)
        assertEquals(0, stored.keyTransparency)
    }

    @Test
    fun nameIsTakenFromFileWhenMissingInDocument() {
        val read = WallpaperFiles.readSettings("{}", "wp_3")
        assertNotNull(read)
        assertEquals("wp_3", read!!.id)
    }

    @Test
    fun valuesOutOfRangeAreClamped() {
        val settings = WallpaperSettings(
            id = "wp_4",
            name = "Обои 4",
            scale = 99f,
            offsetX = -7f,
            offsetY = 7f,
            dim = 5f,
            blur = -1f,
            keyTransparency = 500
        )
        val stored = WallpaperFiles.readSettings(WallpaperFiles.toJson(settings), "fallback")!!
        assertEquals(WallpaperLimits.MAX_SCALE, stored.scale, 0.001f)
        assertEquals(-1f, stored.offsetX, 0.001f)
        assertEquals(1f, stored.offsetY, 0.001f)
        assertEquals(WallpaperLimits.MAX_DIM, stored.dim, 0.001f)
        assertEquals(0f, stored.blur, 0.001f)
        assertEquals(WallpaperLimits.MAX_KEY_TRANSPARENCY, stored.keyTransparency)
    }

    @Test
    fun fileNameIsSafe() {
        assertEquals("wp_1.json", WallpaperFiles.settingsFileName("wp_1"))
        assertEquals("a_b_c.json", WallpaperFiles.settingsFileName("a/b c"))
        assertEquals("wallpaper.json", WallpaperFiles.settingsFileName(""))
    }

    @Test
    fun pictureIsNotDecodedLargerThanNeeded() {
        // Картинка меньше нужного размера остаётся как есть.
        assertEquals(1, wallpaperSampleSize(800, 600, 1280))
        // 4000x3000 уменьшается вдвое: 2000x1500 — ещё не меньше цели.
        assertEquals(2, wallpaperSampleSize(4000, 3000, 1000))
        // 3000x2000 тоже вдвое: 1500x1000.
        assertEquals(2, wallpaperSampleSize(3000, 2000, 1000))
        // Квадратная картинка уменьшается вчетверо.
        assertEquals(4, wallpaperSampleSize(4000, 4000, 1000))
        assertEquals(1, wallpaperSampleSize(1000, 1000, 1000))
    }

    @Test
    fun limitOfWallpapersIsThirty() {
        assertEquals(30, WallpaperLimits.MAX_WALLPAPERS)
    }
}
