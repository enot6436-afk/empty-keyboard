package com.example.emptykeyboard

import android.content.Context
import java.io.File

/**
 * Настройки обоев: как картинка ложится на клавиатуру.
 *
 * Сама картинка лежит в приватной папке приложения отдельным файлом, а
 * здесь — только параметры её показа: масштаб, смещение, затемнение,
 * размытие и прозрачность клавиш поверх неё.
 *
 * `keyTransparency` — насколько клавиши прозрачные: 0 — клавиши обычные,
 * 100 — клавиши совсем не видно и видна одна картинка.
 */
data class WallpaperSettings(
    val id: String,
    val name: String,
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val dim: Float = 0f,
    val blur: Float = 0f,
    val keyTransparency: Int = 0
) {

    /** Масштаб в допустимых пределах. */
    fun safeScale(): Float = scale.coerceIn(WallpaperLimits.MIN_SCALE, WallpaperLimits.MAX_SCALE)

    /** Смещение по горизонтали в допустимых пределах. */
    fun safeOffsetX(): Float = offsetX.coerceIn(-1f, 1f)

    /** Смещение по вертикали в допустимых пределах. */
    fun safeOffsetY(): Float = offsetY.coerceIn(-1f, 1f)

    /** Затемнение в допустимых пределах. */
    fun safeDim(): Float = dim.coerceIn(0f, WallpaperLimits.MAX_DIM)

    /** Размытие в допустимых пределах. */
    fun safeBlur(): Float = blur.coerceIn(0f, WallpaperLimits.MAX_BLUR)

    /** Прозрачность клавиш в допустимых пределах. */
    fun safeKeyTransparency(): Int =
        keyTransparency.coerceIn(0, WallpaperLimits.MAX_KEY_TRANSPARENCY)
}

/**
 * Пределы раздела «Обои».
 *
 * Обои хранятся в приватной папке приложения, их число ограничено:
 * иначе список разрастался бы без нужды, а картинки занимали бы место.
 */
internal object WallpaperLimits {

    /** Сколько обоев может быть у пользователя. */
    const val MAX_WALLPAPERS = 30

    /** Минимальный масштаб картинки: она всегда закрывает клавиатуру целиком. */
    const val MIN_SCALE = 1f

    /** Максимальный масштаб картинки. */
    const val MAX_SCALE = 3f

    /** Максимальное затемнение. */
    const val MAX_DIM = 0.9f

    /** Максимальное размытие. */
    const val MAX_BLUR = 1f

    /** Максимальная прозрачность клавиш, проценты. */
    const val MAX_KEY_TRANSPARENCY = 100
}

/**
 * Хранилище обоев.
 *
 * Обои лежат в приватной папке приложения (`filesDir/wallpapers`): рядом
 * с картинкой — файл настроек в JSON. Всё, что здесь происходит, живёт
 * на устройстве: сети приложение не касается.
 *
 * Выбранные обои запоминаются в приватных настройках. Клавиатура читает
 * их оттуда же, поэтому фон у неё и в приложении всегда одинаковый.
 */
internal object WallpaperStore {

    private const val PREFS_NAME = "keyboard_wallpaper"
    private const val KEY_ACTIVE_ID = "active_wallpaper_id"

    /** Папка обоев в приватном хранилище. */
    private const val WALLPAPER_DIR = "wallpapers"

    private const val IMAGE_EXT = ".webp"

    /** Сгенерированные фоны лежат в PNG: узор жмётся хорошо и без потерь. */
    private const val GENERATED_IMAGE_EXT = ".png"

    /** Прежний формат картинок: файлы остаются на месте, просто читаются. */
    private const val LEGACY_IMAGE_EXT = ".jpg"

    private const val SETTINGS_EXT = ".json"

    /**
     * Все обои пользователя: файлы настроек из приватной папки.
     *
     * Битый файл пропускается: остальные обои остаются в списке.
     */
    fun list(context: Context): List<WallpaperSettings> {
        val dir = dir(context)
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(SETTINGS_EXT) }
            .orEmpty()
        return files.sortedBy { it.name }.mapNotNull { file -> readSettings(file) }
    }

    /** Сколько обоев уже загружено. */
    fun count(context: Context): Int = list(context).size

    /** Можно ли добавить ещё одни обои. */
    fun canAdd(context: Context): Boolean = count(context) < WallpaperLimits.MAX_WALLPAPERS

    /**
     * Обои, которые выбраны сейчас.
     *
     * Если выбранных обоев нет или файл картинки пропал, обои считаются
     * неснятыми: клавиатура остаётся с обычным фоном темы.
     */
    fun current(context: Context): WallpaperSettings? {
        val id = prefs(context).getString(KEY_ACTIVE_ID, null)?.trim()
        if (id.isNullOrEmpty()) return null
        val settings = list(context).firstOrNull { it.id == id } ?: return null
        if (!imageFile(context, id).isFile) return null
        return settings
    }

    /** Выбрать обои. */
    fun select(context: Context, id: String) {
        prefs(context).edit().putString(KEY_ACTIVE_ID, id).apply()
        Diag.d("WALLPAPER", "selected wallpaper", "wallpaper" to id)
    }

    /** Убрать обои: фоном снова становится цвет темы. */
    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_ACTIVE_ID).apply()
        Diag.d("WALLPAPER", "wallpaper removed")
    }

    /**
     * Сохранить настройки обоев.
     *
     * Настройки пишутся рядом с картинкой, поэтому обои не теряются при
     * перезапуске приложения и после перезагрузки устройства.
     */
    fun save(context: Context, settings: WallpaperSettings): Boolean = try {
        val dir = dir(context)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, WallpaperFiles.settingsFileName(settings.id))
        file.writeText(WallpaperFiles.toJson(settings), Charsets.UTF_8)
        true
    } catch (t: Throwable) {
        Diag.e("WALLPAPER", "cannot save wallpaper", t, "wallpaper" to settings.id)
        false
    }

    /** Удалить обои: и картинку, и настройки. */
    fun delete(context: Context, id: String): Boolean = try {
        val dir = dir(context)
        val settings = File(dir, WallpaperFiles.settingsFileName(id))
        val settingsGone = !settings.exists() || settings.delete()
        // Картинка могла остаться в прежнем формате: убираем оба файла.
        val images = imageFiles(context, id)
        val imagesGone = images.all { !it.exists() || it.delete() }
        if (prefs(context).getString(KEY_ACTIVE_ID, null) == id) clear(context)
        settingsGone && imagesGone
    } catch (t: Throwable) {
        Diag.e("WALLPAPER", "cannot delete wallpaper", t, "wallpaper" to id)
        false
    }

    /**
     * Файл картинки обоев.
     *
     * Новые картинки лежат в webp: он жмёт фотографии лучше jpeg при том же
     * качестве. Картинки, сохранённые прежней версией, лежат в jpg — они
     * читаются наравне со свежими.
     */
    fun imageFile(context: Context, id: String): File {
        val files = imageFiles(context, id)
        for (file in files) {
            if (file.exists()) return file
        }
        return files.first()
    }

    /** Файл картинки, куда кладут новую обои: всегда webp. */
    fun newImageFile(context: Context, id: String): File =
        File(dir(context), WallpaperFiles.safeId(id) + IMAGE_EXT)

    /** Файл картинки сгенерированного фона: всегда PNG. */
    fun newGeneratedImageFile(context: Context, id: String): File =
        File(dir(context), WallpaperFiles.safeId(id) + GENERATED_IMAGE_EXT)

    /** Все возможные файлы картинки: новый, сгенерированный и прежний. */
    private fun imageFiles(context: Context, id: String): List<File> {
        val name = WallpaperFiles.safeId(id)
        val dir = dir(context)
        return listOf(
            File(dir, name + IMAGE_EXT),
            File(dir, name + GENERATED_IMAGE_EXT),
            File(dir, name + LEGACY_IMAGE_EXT)
        )
    }

    /**
     * Имя для новых обоев: «Обои 1», «Обои 2» и так далее.
     *
     * Номер не повторяется: уже занятые имена пропускаются.
     */
    fun nextName(context: Context): String {
        val taken = list(context).map { it.name }.toSet()
        var index = list(context).size + 1
        while (taken.contains("Обои $index")) index++
        return "Обои $index"
    }

    // ---------- Файлы ----------

    private fun dir(context: Context): File = File(context.filesDir, WALLPAPER_DIR)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readSettings(file: File): WallpaperSettings? {
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (t: Throwable) {
            Diag.e("WALLPAPER", "cannot read wallpaper", t, "file" to file.name)
            return null
        }
        val settings = WallpaperFiles.readSettings(text, file.name.removeSuffix(SETTINGS_EXT))
        if (settings == null) Diag.e("WALLPAPER", "broken wallpaper file", "file" to file.name)
        return settings
    }
}
