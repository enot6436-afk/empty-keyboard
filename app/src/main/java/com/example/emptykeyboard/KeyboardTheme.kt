package com.example.emptykeyboard

/**
 * Разбор цвета из hex-строки: `#RGB`, `#RRGGBB` или `#AARRGGBB`.
 *
 * Свой разбор вместо `android.graphics.Color.parseColor`: темы читаются
 * и в юнит-тестах на JVM, где android-классы недоступны.
 */
internal fun parseHexColor(value: String): Int? {
    val text = value.trim()
    if (!text.startsWith("#")) return null
    val digits = text.substring(1)
    if (!digits.all { it in "0123456789abcdefABCDEF" }) return null
    return when (digits.length) {
        3 -> {
            val r = digits[0].digitToInt(16)
            val g = digits[1].digitToInt(16)
            val b = digits[2].digitToInt(16)
            (0xFF shl 24) or (r * 17 shl 16) or (g * 17 shl 8) or (b * 17)
        }
        6 -> {
            val rgb = digits.toLong(16)
            (0xFF000000L or rgb).toInt()
        }
        8 -> digits.toLong(16).toInt()
        else -> null
    }
}

/**
 * Цвета пакета оформления.
 *
 * Имена полей совпадают с ключами в JSON: `background`, `keyFill`,
 * `keyFillPressed`, `specialFill`, `digitFill`, `text`, `specialText`,
 * `accent`, `suggestionBar`, `suggestionText`, `hint`, `border`.
 */
data class ThemeColors(
    val background: Int,
    val keyFill: Int,
    val keyFillPressed: Int,
    val specialFill: Int,
    val digitFill: Int,
    val text: Int,
    val specialText: Int,
    val accent: Int,
    val suggestionBar: Int,
    val suggestionText: Int,
    val hint: Int,
    val border: Int
)

/**
 * Фон клавиатуры: сплошной цвет, градиент или картинка.
 *
 * `type` — `solid`, `gradient` или `image`. Остальные поля описывают
 * конкретный вид фона и пока хранятся вместе с темой: отрисовка фона
 * остаётся прежней, сплошным цветом `colors.background`.
 */
data class ThemeBackground(
    val type: String,
    val colors: List<Int>,
    val angle: Int,
    val imageFile: String,
    val dim: Float,
    val blur: Float,
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float
)

/**
 * Вид клавиш: форма, скругление, зазор и прочие параметры.
 *
 * `shape` — `rounded`, `circle`, `square`, `hexagon` или `tombstone`.
 * Формы, которых нет в отрисовке (`hexagon`, `tombstone`), рисуются
 * как `rounded`: нового вида клавиш пока не появляется.
 */
data class ThemeKey(
    val shape: String,
    val radius: Float,
    val gap: Float,
    val heightScale: Float,
    val borderWidth: Float,
    val shadow: Float,
    val glow: Float,
    val glassAlpha: Int,
    val gradientStrength: Float
)

/**
 * Шрифт клавиш: семейство, начертание, размер и регистр.
 *
 * `family` — `system`, `medium`, `mono`, `rounded`, `serif` или `custom`.
 * `caps` — `upper`, `lower` или `shift` (регистр ведёт клавиша Shift).
 */
data class ThemeFont(
    val family: String,
    val weight: Int,
    val sizeScale: Float,
    val caps: String
)

/** Подсказки в строке подсказок: видны ли, какого размера и какого цвета. */
data class ThemeHints(
    val show: Boolean,
    val size: Float,
    val color: Int
)

/**
 * Эффекты нажатия.
 *
 * `press` — `none`, `glow`, `ripple` или `sparks`. `durationMs` —
 * длительность эффекта, не больше 60 мс.
 */
data class ThemeEffects(
    val press: String,
    val color: Int,
    val durationMs: Int
)

/** Набор звуков нажатия: идентификатор из списка наборов. */
data class ThemeSound(
    val set: String
)

/** Пробел: подпись и стрелки переключения языка. */
data class ThemeSpace(
    val label: String,
    val arrows: Boolean
)

/** Панель подсказок: вид и цвет значков. */
data class ThemeToolbar(
    val style: String,
    val iconColor: Int
)

/**
 * Тема — пакет оформления целиком.
 *
 * В JSON такая тема лежит одним файлом: `id`, `name`, `category`,
 * `author` и разделы `colors`, `background`, `key`, `font`, `hints`,
 * `effects`, `sound`, `space`, `toolbar`.
 *
 * Плоские свойства в конце класса — мост к коду отрисовки: он читает
 * тему по старым именам (`backgroundColor`, `letterKeyColor` и так
 * далее), а новые разделы пока просто хранятся вместе с темой.
 */
data class KeyboardTheme(
    val id: String,
    val name: String,
    val category: String,
    val author: String,
    val colors: ThemeColors,
    val background: ThemeBackground,
    val key: ThemeKey,
    val font: ThemeFont,
    val hints: ThemeHints,
    val effects: ThemeEffects,
    val sound: ThemeSound,
    val space: ThemeSpace,
    val toolbar: ThemeToolbar,
    val isCustom: Boolean = false
) {

    // ---------- Имена, которыми пользуется код отрисовки ----------

    val backgroundColor: Int get() = colors.background
    val letterKeyColor: Int get() = colors.keyFill
    val digitKeyColor: Int get() = colors.digitFill
    val serviceKeyColor: Int get() = colors.specialFill
    val pressedColor: Int get() = colors.keyFillPressed
    val accentColor: Int get() = colors.accent
    val textColor: Int get() = colors.text
    val serviceTextColor: Int get() = colors.specialText
    val suggestionBarColor: Int get() = colors.suggestionBar
    val suggestionTextColor: Int get() = colors.suggestionText
    val hintColor: Int get() = colors.hint
    val outlineColor: Int get() = colors.border
    val cornerRadius: Float get() = key.radius
    val shape: String get() = key.shape
    val gap: Float get() = key.gap
}

/**
 * Значения по умолчанию для полей пакета темы.
 *
 * Отсутствующее или испорченное поле берётся отсюда, поэтому битый
 * файл темы не ломает клавиатуру. Значения по умолчанию совпадают
 * с запасной темой: она же используется, когда тему прочитать не
 * удалось вовсе.
 */
internal object ThemeDefaults {

    /** Категория тем, которые сделал пользователь. */
    const val USER_CATEGORY = "Мои темы"

    /** Виды фона. */
    val BACKGROUND_TYPES = setOf("solid", "gradient", "image")

    /** Виды клавиш. */
    val KEY_SHAPES = setOf("rounded", "circle", "square", "hexagon", "tombstone")

    /** Виды эффекта нажатия. */
    val PRESS_EFFECTS = setOf("none", "glow", "ripple", "sparks")

    /** Семейства шрифта. */
    val FONT_FAMILIES = setOf("system", "medium", "mono", "rounded", "serif", "custom")

    /** Регистр подписей. */
    val CAPS_MODES = setOf("upper", "lower", "shift")

    /** Долгота эффекта нажатия, мс. */
    const val MAX_EFFECT_DURATION_MS = 60

    /** Прозрачность стекла, проценты. */
    const val MAX_GLASS_ALPHA = 100

    val colors = ThemeColors(
        background = parseHexColor("#3E2723") ?: 0,
        keyFill = parseHexColor("#5D4037") ?: 0,
        keyFillPressed = parseHexColor("#8D6E63") ?: 0,
        specialFill = parseHexColor("#4E342E") ?: 0,
        digitFill = parseHexColor("#5D4037") ?: 0,
        text = parseHexColor("#FFF3E0") ?: 0,
        specialText = parseHexColor("#FFF3E0") ?: 0,
        accent = parseHexColor("#D7A86E") ?: 0,
        suggestionBar = parseHexColor("#4E342E") ?: 0,
        suggestionText = parseHexColor("#FFF3E0") ?: 0,
        hint = parseHexColor("#FFF3E0") ?: 0,
        border = parseHexColor("#D7A86E") ?: 0
    )

    val background = ThemeBackground(
        type = "solid",
        colors = listOf(colors.background),
        angle = 0,
        imageFile = "",
        dim = 0f,
        blur = 0f,
        scale = 1f,
        offsetX = 0f,
        offsetY = 0f
    )

    val key = ThemeKey(
        shape = "rounded",
        radius = 12f,
        gap = 2f,
        heightScale = 1f,
        borderWidth = 1f,
        shadow = 0f,
        glow = 0f,
        glassAlpha = 0,
        gradientStrength = 0f
    )

    val font = ThemeFont(
        family = "system",
        weight = 400,
        sizeScale = 1f,
        caps = "shift"
    )

    val hints = ThemeHints(
        show = true,
        size = 14f,
        color = colors.specialText
    )

    val effects = ThemeEffects(
        press = "none",
        color = parseHexColor("#FFFFFF") ?: 0,
        durationMs = 40
    )

    val sound = ThemeSound(set = "soft")

    val space = ThemeSpace(label = "Пробел", arrows = false)

    val toolbar = ThemeToolbar(style = "icons", iconColor = colors.text)

    /**
     * Запасная тема: ею заменяется любая тема, которую не удалось
     * прочитать. Вид клавиатуры при этом остаётся рабочим.
     *
     * Запасная тема повторяет встроенную «Коричневую»: если файл темы
     * не читается, клавиатура выглядит как обычно.
     */
    val fallback = KeyboardTheme(
        id = "brown",
        name = "Коричневая",
        category = "Тёплые",
        author = "EmptyKeyboard",
        colors = colors,
        background = background,
        key = key,
        font = font,
        hints = hints,
        effects = effects,
        sound = sound,
        space = space,
        toolbar = toolbar
    )
}

/**
 * Тема в списке: сама тема и признак того, что она своя.
 */
data class ThemeEntry(
    val theme: KeyboardTheme,
    val isUser: Boolean
)

/**
 * Группа тем одной категории: так темы показываются в списке.
 */
data class ThemeCategory(
    val id: String,
    val title: String,
    val entries: List<ThemeEntry>
)
