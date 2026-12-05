package com.example.emptykeyboard

/**
 * Чтение и запись пакета темы в JSON.
 *
 * Файл темы — плоский документ с разделами:
 * `id`, `name`, `category`, `author`, `colors`, `background`, `key`,
 * `font`, `hints`, `effects`, `sound`, `space`, `toolbar`.
 *
 * Любое отсутствующее поле берётся из [ThemeDefaults], поэтому тема
 * с неполым файлом остаётся рабочей. Битый JSON даёт `null`: вызывающий
 * код подставляет запасную тему.
 */
internal object ThemeJson {

    /**
     * Разбирает тему из JSON.
     *
     * Возвращает `null`, если документ битый или это не объект.
     */
    fun parse(text: String): KeyboardTheme? {
        val root = try {
            Json.parseObject(text)
        } catch (t: Throwable) {
            null
        } ?: return null
        return fromMap(root)
    }

    /** Собирает тему из разобранного объекта. */
    fun fromMap(root: Map<String, Any?>): KeyboardTheme {
        val colors = root.obj("colors")
        val background = root.obj("background")
        val key = root.obj("key")
        val font = root.obj("font")
        val hints = root.obj("hints")
        val effects = root.obj("effects")
        val sound = root.obj("sound")
        val space = root.obj("space")
        val toolbar = root.obj("toolbar")

        return KeyboardTheme(
            id = root.str("id", "").ifBlank { "theme" },
            name = root.str("name", "").ifBlank { "Своя" },
            category = root.str("category", "").ifBlank { ThemeDefaults.USER_CATEGORY },
            author = root.str("author", ""),
            colors = ThemeColors(
                background = colors.color("background", ThemeDefaults.colors.background),
                keyFill = colors.color("keyFill", ThemeDefaults.colors.keyFill),
                keyFillPressed = colors.color("keyFillPressed", ThemeDefaults.colors.keyFillPressed),
                specialFill = colors.color("specialFill", ThemeDefaults.colors.specialFill),
                digitFill = colors.color("digitFill", ThemeDefaults.colors.digitFill),
                text = colors.color("text", ThemeDefaults.colors.text),
                specialText = colors.color("specialText", ThemeDefaults.colors.specialText),
                accent = colors.color("accent", ThemeDefaults.colors.accent),
                suggestionBar = colors.color("suggestionBar", ThemeDefaults.colors.suggestionBar),
                // Подсказки наследуют цвет текста темы, если он не задан.
                suggestionText = colors.color(
                    "suggestionText",
                    colors.color("text", ThemeDefaults.colors.text)
                ),
                // Подсказка — тот же цвет, что и текст подсказок.
                hint = colors.color(
                    "hint",
                    colors.color("suggestionText", ThemeDefaults.colors.hint)
                ),
                border = colors.color("border", ThemeDefaults.colors.border)
            ),
            background = ThemeBackground(
                type = background.str("type", ThemeDefaults.background.type)
                    .takeIf { it in ThemeDefaults.BACKGROUND_TYPES }
                    ?: ThemeDefaults.background.type,
                colors = background.colorList("colors", ThemeDefaults.background.colors),
                angle = background.int("angle", ThemeDefaults.background.angle),
                imageFile = background.str("imageFile", ThemeDefaults.background.imageFile),
                dim = background.float("dim", ThemeDefaults.background.dim).coerceIn(0f, 1f),
                blur = background.float("blur", ThemeDefaults.background.blur).coerceIn(0f, 1f),
                scale = background.float("scale", ThemeDefaults.background.scale).coerceAtLeast(0.1f),
                offsetX = background.float("offsetX", ThemeDefaults.background.offsetX),
                offsetY = background.float("offsetY", ThemeDefaults.background.offsetY)
            ),
            key = ThemeKey(
                shape = key.str("shape", ThemeDefaults.key.shape)
                    .takeIf { it in ThemeDefaults.KEY_SHAPES }
                    ?: ThemeDefaults.key.shape,
                radius = key.float("radius", ThemeDefaults.key.radius).coerceIn(0f, 40f),
                gap = key.float("gap", ThemeDefaults.key.gap).coerceIn(0f, 16f),
                heightScale = key.float("heightScale", ThemeDefaults.key.heightScale).coerceAtLeast(0.5f),
                borderWidth = key.float("borderWidth", ThemeDefaults.key.borderWidth).coerceAtLeast(0f),
                shadow = key.float("shadow", ThemeDefaults.key.shadow).coerceIn(0f, 1f),
                glow = key.float("glow", ThemeDefaults.key.glow).coerceIn(0f, 1f),
                glassAlpha = key.int("glassAlpha", ThemeDefaults.key.glassAlpha)
                    .coerceIn(0, ThemeDefaults.MAX_GLASS_ALPHA),
                gradientStrength = key.float("gradientStrength", ThemeDefaults.key.gradientStrength)
                    .coerceIn(0f, 1f)
            ),
            font = ThemeFont(
                family = font.str("family", ThemeDefaults.font.family)
                    .takeIf { it in ThemeDefaults.FONT_FAMILIES }
                    ?: ThemeDefaults.font.family,
                weight = font.int("weight", ThemeDefaults.font.weight).coerceIn(100, 900),
                sizeScale = font.float("sizeScale", ThemeDefaults.font.sizeScale).coerceIn(0.5f, 2f),
                caps = font.str("caps", ThemeDefaults.font.caps)
                    .takeIf { it in ThemeDefaults.CAPS_MODES }
                    ?: ThemeDefaults.font.caps
            ),
            hints = ThemeHints(
                show = hints.bool("show", ThemeDefaults.hints.show),
                size = hints.float("size", ThemeDefaults.hints.size).coerceIn(8f, 32f),
                color = hints.color("color", ThemeDefaults.hints.color)
            ),
            effects = ThemeEffects(
                press = effects.str("press", ThemeDefaults.effects.press)
                    .takeIf { it in ThemeDefaults.PRESS_EFFECTS }
                    ?: ThemeDefaults.effects.press,
                color = effects.color("color", ThemeDefaults.effects.color),
                durationMs = effects.int("durationMs", ThemeDefaults.effects.durationMs)
                    .coerceIn(0, ThemeDefaults.MAX_EFFECT_DURATION_MS)
            ),
            sound = ThemeSound(
                set = sound.str("set", ThemeDefaults.sound.set)
            ),
            space = ThemeSpace(
                label = space.str("label", ThemeDefaults.space.label),
                arrows = space.bool("arrows", ThemeDefaults.space.arrows)
            ),
            toolbar = ThemeToolbar(
                style = toolbar.str("style", ThemeDefaults.toolbar.style),
                iconColor = toolbar.color("iconColor", ThemeDefaults.toolbar.iconColor)
            )
        )
    }

    /** Готовит тему к записи в JSON. */
    fun toMap(theme: KeyboardTheme): Map<String, Any?> = linkedMapOf(
        "id" to theme.id,
        "name" to theme.name,
        "category" to theme.category,
        "author" to theme.author,
        "colors" to linkedMapOf(
            "background" to colorToHex(theme.colors.background),
            "keyFill" to colorToHex(theme.colors.keyFill),
            "keyFillPressed" to colorToHex(theme.colors.keyFillPressed),
            "specialFill" to colorToHex(theme.colors.specialFill),
            "digitFill" to colorToHex(theme.colors.digitFill),
            "text" to colorToHex(theme.colors.text),
            "specialText" to colorToHex(theme.colors.specialText),
            "accent" to colorToHex(theme.colors.accent),
            "suggestionBar" to colorToHex(theme.colors.suggestionBar),
            "suggestionText" to colorToHex(theme.colors.suggestionText),
            "hint" to colorToHex(theme.colors.hint),
            "border" to colorToHex(theme.colors.border)
        ),
        "background" to linkedMapOf(
            "type" to theme.background.type,
            "colors" to theme.background.colors.map { colorToHex(it) },
            "angle" to theme.background.angle,
            "imageFile" to theme.background.imageFile,
            "dim" to theme.background.dim.toDouble(),
            "blur" to theme.background.blur.toDouble(),
            "scale" to theme.background.scale.toDouble(),
            "offsetX" to theme.background.offsetX.toDouble(),
            "offsetY" to theme.background.offsetY.toDouble()
        ),
        "key" to linkedMapOf(
            "shape" to theme.key.shape,
            "radius" to theme.key.radius.toDouble(),
            "gap" to theme.key.gap.toDouble(),
            "heightScale" to theme.key.heightScale.toDouble(),
            "borderWidth" to theme.key.borderWidth.toDouble(),
            "shadow" to theme.key.shadow.toDouble(),
            "glow" to theme.key.glow.toDouble(),
            "glassAlpha" to theme.key.glassAlpha,
            "gradientStrength" to theme.key.gradientStrength.toDouble()
        ),
        "font" to linkedMapOf(
            "family" to theme.font.family,
            "weight" to theme.font.weight,
            "sizeScale" to theme.font.sizeScale.toDouble(),
            "caps" to theme.font.caps
        ),
        "hints" to linkedMapOf(
            "show" to theme.hints.show,
            "size" to theme.hints.size.toDouble(),
            "color" to colorToHex(theme.hints.color)
        ),
        "effects" to linkedMapOf(
            "press" to theme.effects.press,
            "color" to colorToHex(theme.effects.color),
            "durationMs" to theme.effects.durationMs
        ),
        "sound" to linkedMapOf(
            "set" to theme.sound.set
        ),
        "space" to linkedMapOf(
            "label" to theme.space.label,
            "arrows" to theme.space.arrows
        ),
        "toolbar" to linkedMapOf(
            "style" to theme.toolbar.style,
            "iconColor" to colorToHex(theme.toolbar.iconColor)
        )
    )

    /** Тема в виде строки JSON. */
    fun toJson(theme: KeyboardTheme): String = Json.write(toMap(theme))

    /**
     * Читает тему прежней версии, где цвета лежали плоско, без разделов.
     *
     * Такие темы хранились в настройках приложения; при переносе
     * в приватную папку они становятся обычными пакетами.
     */
    fun parseLegacy(root: Map<String, Any?>): KeyboardTheme? {
        val id = root.str("id", "").ifBlank { return null }
        val name = root.str("name", "").ifBlank { id }
        val text = root.color("textColor", ThemeDefaults.colors.text)
        val specialText = root.color("serviceTextColor", ThemeDefaults.colors.specialText)
        val colors = ThemeColors(
            background = root.color("backgroundColor", ThemeDefaults.colors.background),
            keyFill = root.color("letterKeyColor", ThemeDefaults.colors.keyFill),
            keyFillPressed = root.color("pressedColor", ThemeDefaults.colors.keyFillPressed),
            specialFill = root.color("serviceKeyColor", ThemeDefaults.colors.specialFill),
            digitFill = root.color("digitKeyColor", ThemeDefaults.colors.digitFill),
            text = text,
            specialText = specialText,
            accent = root.color("accentColor", ThemeDefaults.colors.accent),
            suggestionBar = root.color("suggestionBarColor", ThemeDefaults.colors.suggestionBar),
            // В прежней версии подсказки красились тем же цветом, что и текст.
            suggestionText = text,
            hint = specialText,
            border = root.color("outlineColor", ThemeDefaults.colors.border)
        )
        return KeyboardTheme(
            id = id,
            name = name,
            category = root.str("category", ThemeDefaults.USER_CATEGORY),
            author = root.str("author", ""),
            colors = colors,
            background = ThemeDefaults.background.copy(colors = listOf(colors.background)),
            key = ThemeDefaults.key.copy(
                shape = root.str("shape", ThemeDefaults.key.shape)
                    .takeIf { it in ThemeDefaults.KEY_SHAPES }
                    ?: ThemeDefaults.key.shape,
                radius = root.float("cornerRadius", ThemeDefaults.key.radius).coerceIn(0f, 40f),
                gap = root.float("gap", ThemeDefaults.key.gap).coerceIn(0f, 16f)
            ),
            font = ThemeDefaults.font,
            hints = ThemeDefaults.hints.copy(color = colors.specialText),
            effects = ThemeDefaults.effects,
            sound = ThemeDefaults.sound,
            space = ThemeDefaults.space,
            toolbar = ThemeDefaults.toolbar.copy(iconColor = colors.text),
            isCustom = true
        )
    }

    private fun colorToHex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.obj(key: String): Map<String, Any?> =
        this[key] as? Map<String, Any?> ?: emptyMap()

    private fun Map<String, Any?>.str(key: String, fallback: String): String {
        val value = this[key]
        return if (value is String && value.isNotBlank()) value else fallback
    }

    private fun Map<String, Any?>.int(key: String, fallback: Int): Int {
        val value = this[key]
        return when (value) {
            is Double -> value.toInt()
            is Int -> value
            is String -> value.trim().toIntOrNull() ?: fallback
            else -> fallback
        }
    }

    private fun Map<String, Any?>.float(key: String, fallback: Float): Float {
        val value = this[key]
        return when (value) {
            is Double -> value.toFloat()
            is Int -> value.toFloat()
            is String -> value.trim().toFloatOrNull() ?: fallback
            else -> fallback
        }
    }

    private fun Map<String, Any?>.bool(key: String, fallback: Boolean): Boolean {
        val value = this[key]
        return when (value) {
            is Boolean -> value
            is String -> value.trim().equals("true", ignoreCase = true)
            else -> fallback
        }
    }

    private fun Map<String, Any?>.color(key: String, fallback: Int): Int {
        val value = this[key]
        val text = when (value) {
            is String -> value
            is Double -> String.format("#%06X", (value.toInt() and 0xFFFFFF))
            else -> return fallback
        }
        return parseHexColor(text) ?: fallback
    }

    private fun Map<String, Any?>.colorList(key: String, fallback: List<Int>): List<Int> {
        val value = this[key] as? List<*> ?: return fallback
        val colors = value.mapNotNull { item ->
            when (item) {
                is String -> parseHexColor(item)
                else -> null
            }
        }
        return colors.ifEmpty { fallback }
    }
}
