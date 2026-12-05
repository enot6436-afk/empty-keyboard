package com.example.emptykeyboard

/**
 * Стили фона, которые выбираются на экране «Сгенерировать фон».
 *
 * Стиль — это подсказка для сетевого генератора и палитра для офлайн-узоров.
 * Список один на оба случая, поэтому подписи на экране всегда совпадают.
 *
 * `prompt` — подробная подсказка для сильной модели (FLUX по своему ключу).
 * `short` — короткая для бесплатной модели Sana: длинные хвосты вроде
 * «no text, high quality» она не понимает и рисует хуже.
 */
internal data class WallpaperStyle(
    val id: String,
    val label: String,
    val prompt: String,
    val short: String
)

internal object WallpaperStyles {

    val all: List<WallpaperStyle> = listOf(
        WallpaperStyle(
            id = "anime",
            label = "Аниме",
            prompt = "anime style illustration, vibrant colors, clean line art, detailed background, no text",
            short = "anime illustration"
        ),
        WallpaperStyle(
            id = "realism",
            label = "Реализм",
            prompt = "photorealistic, natural lighting, realistic textures, high detail, no text",
            short = "photo, realistic"
        ),
        WallpaperStyle(
            id = "art",
            label = "Арт",
            prompt = "expressive digital painting, bold brush strokes, artistic composition, no text",
            short = "digital painting, artistic"
        ),
        WallpaperStyle(
            id = "minimalism",
            label = "Минимализм",
            prompt = "minimalist composition, simple shapes, flat colors, lots of negative space, no text",
            short = "minimalist, simple shapes"
        ),
        WallpaperStyle(
            id = "neon",
            label = "Неон",
            prompt = "neon lights, glowing edges, cyberpunk atmosphere, dark background, no text",
            short = "neon lights, cyberpunk"
        ),
        WallpaperStyle(
            id = "nature",
            label = "Природа",
            prompt = "natural landscape, plants, soft daylight, organic textures, no text",
            short = "nature landscape"
        ),
        WallpaperStyle(
            id = "space",
            label = "Космос",
            prompt = "deep space, stars, nebula, cosmic colors, no text",
            short = "space, stars, nebula"
        ),
        WallpaperStyle(
            id = "horror",
            label = "Хоррор",
            prompt = "dark horror atmosphere, eerie shadows, muted colors, unsettling mood, no text",
            short = "dark horror, moody"
        )
    )

    fun byId(id: String?): WallpaperStyle =
        all.firstOrNull { it.id == id } ?: all.first()

    /**
     * Полная подсказка: описание пользователя плюс стиль.
     *
     * Для бесплатной Sana [detailed] = false: короткий текст без отрицаний
     * и служебных хвостов она понимает заметно лучше. Для FLUX по ключу
     * остаётся подробный вариант с качеством и запретом текста.
     */
    fun buildPrompt(description: String, styleId: String, detailed: Boolean = true): String {
        val subject = description.trim().ifEmpty { "abstract wallpaper background" }
        val style = byId(styleId)
        return if (detailed) {
            "$subject, ${style.prompt}, vertical mobile wallpaper, centered composition, high quality"
        } else {
            "$subject, ${style.short}, vertical wallpaper"
        }
    }
}
