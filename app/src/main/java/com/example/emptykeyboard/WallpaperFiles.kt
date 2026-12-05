package com.example.emptykeyboard

/**
 * Простые правила обоев без android-зависимостей: имена файлов, разбор
 * и запись настроек, расчёт уменьшения картинки.
 *
 * Отдельный файл без android-классов: всё это проверяется обычным
 * юнит-тестом на JVM, как и темы.
 */
internal object WallpaperFiles {

    /** Имя файла настроек по идентификатору обоев. */
    fun settingsFileName(id: String): String = "${safeId(id)}.json"

    /** Идентификатор, пригодный для имени файла. */
    fun safeId(id: String): String {
        val safe = id.map { ch ->
            if (ch.isLetterOrDigit() || ch == '_' || ch == '-') ch else '_'
        }.joinToString("")
        return if (safe.isEmpty()) "wallpaper" else safe
    }

    /** Настройки обоев в JSON. */
    fun toJson(settings: WallpaperSettings): String = Json.write(
        linkedMapOf(
            "id" to settings.id,
            "name" to settings.name,
            "scale" to settings.safeScale(),
            "offsetX" to settings.safeOffsetX(),
            "offsetY" to settings.safeOffsetY(),
            "dim" to settings.safeDim(),
            "blur" to settings.safeBlur(),
            "keyTransparency" to settings.safeKeyTransparency()
        )
    )

    /**
     * Настройки обоев из JSON.
     *
     * Битый документ даёт `null`: обои пропускаются, остальные остаются.
     */
    fun readSettings(text: String, fallbackId: String): WallpaperSettings? {
        val map = try {
            Json.parseObject(text)
        } catch (t: Throwable) {
            null
        } ?: return null
        return WallpaperSettings(
            id = map["id"]?.toString()?.trim().orEmpty().ifEmpty { fallbackId },
            name = map["name"]?.toString()?.trim().orEmpty().ifEmpty { "Обои" },
            scale = number(map, "scale") ?: 1f,
            offsetX = number(map, "offsetX") ?: 0f,
            offsetY = number(map, "offsetY") ?: 0f,
            dim = number(map, "dim") ?: 0f,
            blur = number(map, "blur") ?: 0f,
            keyTransparency = number(map, "keyTransparency")?.toInt() ?: 0
        )
    }

    /** Число из разобранного JSON: разбор отдаёт числа как Double. */
    private fun number(map: Map<String, Any?>, key: String): Float? = when (val value = map[key]) {
        is Number -> value.toFloat()
        is String -> value.toFloatOrNull()
        else -> null
    }
}

/**
 * Степень уменьшения картинки.
 *
 * Берётся наибольшая степень двойки, при которой картинка ещё больше
 * нужного размера: так декодирование идёт сразу с нужным качеством и
 * память не тратится впустую.
 */
internal fun wallpaperSampleSize(width: Int, height: Int, target: Int): Int {
    var sample = 1
    var w = width
    var h = height
    while (w / 2 >= target && h / 2 >= target) {
        w /= 2
        h /= 2
        sample *= 2
    }
    return sample
}
