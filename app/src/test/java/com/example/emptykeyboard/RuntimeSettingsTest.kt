package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7: снимок настроек клавиатуры читается одним `all` и сохраняет прежние
 * значения по умолчанию и границы.
 */
class RuntimeSettingsTest {

    @Test
    fun defaultsMatchKeyboardDefaults() {
        val snapshot = RuntimeSettings.read(FakePreferences())

        assertTrue(snapshot.vibrationEnabled)
        assertTrue(snapshot.soundEnabled)
        assertEquals(KeySoundSets.normalize(null), snapshot.soundSet)
        assertEquals(KeySoundPrefs.DEFAULT_VOLUME, snapshot.soundVolumePercent)
        assertFalse(snapshot.soundLettersOnly)
        assertTrue(snapshot.autocorrectEnabled)
        assertTrue(snapshot.profanitySuggestionsEnabled)
        assertTrue(snapshot.neuralSuggestionsEnabled)
        assertTrue(snapshot.suggestionsEnabled)
        assertTrue(snapshot.clipboardCapsuleEnabled)
        assertEquals(
            ClipboardPanel.CAPSULE_DEFAULT_SECONDS,
            snapshot.clipboardCapsuleSeconds
        )
        assertTrue(snapshot.recentScreenshotsEnabled)
        assertEquals(
            RecentScreenshots.CAPSULE_DEFAULT_SECONDS,
            snapshot.screenshotCapsuleSeconds
        )
        assertFalse(snapshot.swipeTypingEnabled)
        assertTrue(snapshot.swipeTrailEnabled)
        assertFalse(snapshot.globeKeyEnabled)
        assertTrue(snapshot.spaceSwipeLanguageEnabled)
        assertTrue(snapshot.keySymbolsEnabled)
        assertFalse(snapshot.toolbarCollapsed)
        assertEquals(DEFAULT_LONG_PRESS_DELAY_MS.toLong(), snapshot.longPressDelayMs)
        assertTrue(snapshot.calculatorEnabled)
        assertFalse(snapshot.calculatorShowsExpression)
        assertFalse(snapshot.incognitoMode)
        assertTrue(snapshot.appContextEnabled)
        assertEquals(KeyboardAnimationStyles.POPUP, snapshot.animationStyle)
        assertEquals(KeyboardPopupSizes.MEDIUM, snapshot.popupSize)
        assertEquals(KeyboardAnimationStyles.TUNABLE.size, snapshot.fxIntensity.size)
        assertEquals(KeyboardAnimationStyles.TUNABLE.size, snapshot.fxColor.size)
        assertTrue(
            snapshot.fxIntensity.values.all { it == DEFAULT_FX_INTENSITY }
        )
        assertTrue(snapshot.fxColor.values.all { it == 0 })
        assertFalse(snapshot.animatedWallpaperEnabled)
        assertEquals(AnimatedWallpaperStyles.GRADIENT, snapshot.animatedWallpaperStyle)
        assertFalse(snapshot.animatedWallpaperBatterySaver)
    }

    @Test
    fun storedValuesAreReadAndClamped() {
        val prefs = FakePreferences()
        prefs.edit()
            .putBoolean("sound", false)
            .putString(KeySoundPrefs.SET, "typewriter")
            .putInt(KeySoundPrefs.VOLUME, 250)
            .putBoolean(KeySoundPrefs.LETTERS_ONLY, true)
            .putInt(PREF_CLIPBOARD_CAPSULE_SECONDS, 1)
            .putInt(PREF_SCREENSHOT_CAPSULE_SECONDS, 10_000)
            .putInt(PREF_LONG_PRESS_DELAY, 1)
            .putString(PREF_ANIMATION_STYLE, KeyboardAnimationStyles.WAVE)
            .putString(PREF_POPUP_SIZE, KeyboardPopupSizes.LARGE)
            .putBoolean(PREF_ANIMATED_WALLPAPER, true)
            .putString(PREF_ANIMATED_WALLPAPER_STYLE, "snow")
            .apply()

        val snapshot = RuntimeSettings.read(prefs)

        assertFalse(snapshot.soundEnabled)
        assertEquals("typewriter", snapshot.soundSet)
        assertEquals(100, snapshot.soundVolumePercent)
        assertTrue(snapshot.soundLettersOnly)
        assertEquals(ClipboardPanel.CAPSULE_MIN_SECONDS, snapshot.clipboardCapsuleSeconds)
        assertEquals(RecentScreenshots.CAPSULE_MAX_SECONDS, snapshot.screenshotCapsuleSeconds)
        assertEquals(MIN_LONG_PRESS_DELAY_MS.toLong(), snapshot.longPressDelayMs)
        assertEquals(KeyboardAnimationStyles.WAVE, snapshot.animationStyle)
        assertEquals(KeyboardPopupSizes.LARGE, snapshot.popupSize)
        assertTrue(snapshot.animatedWallpaperEnabled)
        assertEquals(
            AnimatedWallpaperStyles.normalize("snow"),
            snapshot.animatedWallpaperStyle
        )
    }

    @Test
    fun onlyStyleFieldsAreReportedAsStyleChanges() {
        val base = RuntimeSettings.read(FakePreferences())
        val same = base.copy(soundEnabled = false, autocorrectEnabled = false)
        assertFalse(base.hasStyleChanges(same))

        assertTrue(base.hasStyleChanges(base.copy(animationStyle = KeyboardAnimationStyles.WAVE)))
        assertTrue(base.hasStyleChanges(base.copy(popupSize = KeyboardPopupSizes.LARGE)))
        assertTrue(base.hasStyleChanges(base.copy(animatedWallpaperEnabled = true)))
        assertTrue(base.hasStyleChanges(base.copy(animatedWallpaperStyle = "rain")))
        assertTrue(base.hasStyleChanges(base.copy(animatedWallpaperBatterySaver = true)))
        assertTrue(
            base.hasStyleChanges(
                base.copy(fxIntensity = base.fxIntensity + ("wave" to 1))
            )
        )
        assertTrue(
            base.hasStyleChanges(
                base.copy(fxColor = base.fxColor + ("wave" to 0xFF00FF00.toInt()))
            )
        )
    }
}
