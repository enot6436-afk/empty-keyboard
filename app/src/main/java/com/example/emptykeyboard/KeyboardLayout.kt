package com.example.emptykeyboard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

enum class KeyType { LETTER, SPECIAL, ACTION }

enum class KeyShape { ROUNDED, SQUARE, CIRCLE, GRAVE }

object KeyActions {
    const val SHIFT = "shift"
    const val BACKSPACE = "backspace"
    const val ENTER = "enter"
    const val SPACE = "space"
    const val PAGE_SYMBOLS1 = "page_symbols1"
    const val PAGE_SYMBOLS2 = "page_symbols2"
    const val PAGE_LETTERS = "page_letters"
    const val LANGUAGE = "language"
}

data class Key(
    var id: String,
    var type: KeyType,
    var label: String,
    var shiftLabel: String = "",
    var output: String = "",
    var longPress: String = "",
    var weight: Float = 1f,
    var rowHeight: Float = 48f,
    var backgroundColor: String? = null,
    var textColor: String? = null,
    var fontSize: Float = 18f,
    var shape: KeyShape = KeyShape.ROUNDED,
    var hidden: Boolean = false,
    var action: String = "",
    var fontSizeCustom: Boolean = false,
    var shapeCustom: Boolean = false
) {
    fun copyKey(): Key = copy()
}

data class KeyRow(
    var height: Float = 48f,
    val keys: MutableList<Key> = mutableListOf(),
    var widthScale: Float = 1f,
    var fontSize: Float = 18f,
    var gap: Float? = null,
    var backgroundColor: String? = null,
    var shape: KeyShape? = null,
    var hidden: Boolean = false,
    var rowSpacing: Float = 0f
) {
    fun copyRow(): KeyRow = KeyRow(
        height,
        keys.map { it.copyKey() }.toMutableList(),
        widthScale,
        fontSize,
        gap,
        backgroundColor,
        shape,
        hidden,
        rowSpacing
    )

    /** Цифровой ряд: все видимые клавиши — одиночные цифры. */
    fun isDigitRow(): Boolean {
        val visible = keys.filter { !it.hidden }
        if (visible.isEmpty()) return false
        return visible.all { key ->
            key.type != KeyType.LETTER &&
                key.label.length == 1 &&
                key.label[0].isDigit()
        }
    }
}

data class KeyboardLayout(
    var id: String,
    val rows: MutableList<KeyRow> = mutableListOf(),
    var name: String = ""
) {
    fun copyLayout(): KeyboardLayout =
        KeyboardLayout(id, rows.map { it.copyRow() }.toMutableList(), name)
}

data class LayoutBundle(
    val layouts: MutableMap<String, KeyboardLayout> = linkedMapOf()
) {
    fun copyBundle(): LayoutBundle =
        LayoutBundle(layouts.mapValues { it.value.copyLayout() }.toMutableMap())
}

object KeyboardLayoutIds {
    const val RU = "ru"
    const val EN = "en"
    const val SYMBOLS_1 = "symbols1"
    const val SYMBOLS_2 = "symbols2"

    val ordered = listOf(RU, EN, SYMBOLS_1, SYMBOLS_2)
}

object KeyboardLayoutDefaults {

    fun all(): MutableMap<String, KeyboardLayout> = linkedMapOf(
        KeyboardLayoutIds.RU to russian(),
        KeyboardLayoutIds.EN to english(),
        KeyboardLayoutIds.SYMBOLS_1 to symbols1(),
        KeyboardLayoutIds.SYMBOLS_2 to symbols2()
    )

    fun russian(): KeyboardLayout = KeyboardLayout(
        KeyboardLayoutIds.RU,
        mutableListOf(
            digitRow("ru"),
            row(
                letter("ru_й", "й", longPress = "«"), letter("ru_ц", "ц", longPress = "»"),
                letter("ru_у", "у", longPress = "["), letter("ru_к", "к", longPress = "]"),
                letter("ru_е", "е", longPress = "ё"), letter("ru_н", "н", longPress = "{"),
                letter("ru_г", "г", longPress = "}"), letter("ru_ш", "ш", longPress = "<"),
                letter("ru_щ", "щ", longPress = ">"), letter("ru_з", "з", longPress = "="),
                letter("ru_х", "х", longPress = "ъ|\\")
            ),
            row(
                letter("ru_ф", "ф", longPress = "@"), letter("ru_ы", "ы", longPress = "#"),
                letter("ru_в", "в", longPress = "₽"), letter("ru_а", "а", longPress = "%"),
                letter("ru_п", "п", longPress = "&"), letter("ru_р", "р", longPress = "-"),
                letter("ru_о", "о", longPress = "+"), letter("ru_л", "л", longPress = "("),
                letter("ru_д", "д", longPress = ")"), letter("ru_ж", "ж", longPress = "/"),
                letter("ru_э", "э", longPress = "~")
            ),
            row(
                action("ru_shift", "⇧", KeyActions.SHIFT, 1f, 24f),
                letter("ru_я", "я", longPress = "*"), letter("ru_ч", "ч", longPress = "\""),
                letter("ru_с", "с", longPress = "'"), letter("ru_м", "м", longPress = ":"),
                letter("ru_и", "и", longPress = ";"), letter("ru_т", "т", longPress = "!"),
                letter("ru_ь", "ь", longPress = "ъ"), letter("ru_б", "б", longPress = "?"),
                letter("ru_ю", "ю", longPress = "-"),
                action("ru_backspace", "⌫", KeyActions.BACKSPACE, 1f, 24f)
            ),
            row(
                action("ru_page1", "?123", KeyActions.PAGE_SYMBOLS1, 1.3f, 14f),
                special("ru_exclamation", "!", 1.3f, 18f),
                special("ru_comma", ",", 1f, 18f),
                action("ru_space", "Русский", KeyActions.SPACE, 3f, 14f),
                special("ru_dot", ".", 1f, 18f, ",|!|?|:|;|-|..."),
                special("ru_question", "?", 1f, 18f),
                action("ru_enter", "⏎", KeyActions.ENTER, 1.5f, 24f)
            )
        )
    )

    fun english(): KeyboardLayout = KeyboardLayout(
        KeyboardLayoutIds.EN,
        mutableListOf(
            digitRow("en"),
            row(
                letter("en_q", "q", longPress = "1"), letter("en_w", "w", longPress = "2"),
                letter("en_e", "e", longPress = "3|é|è|ê|ë"), letter("en_r", "r", longPress = "4"),
                letter("en_t", "t", longPress = "5"), letter("en_y", "y", longPress = "6|ÿ"),
                letter("en_u", "u", longPress = "7|ù|ú|û|ü"), letter("en_i", "i", longPress = "8|ì|í|î|ï"),
                letter("en_o", "o", longPress = "9|ò|ó|ô|õ|ö"), letter("en_p", "p", longPress = "0")
            ),
            row(
                letter("en_a", "a", longPress = "@|à|á|â|ä|ã|å"), letter("en_s", "s", longPress = "#|ß"),
                letter("en_d", "d", longPress = "$"), letter("en_f", "f", longPress = "%"),
                letter("en_g", "g", longPress = "&"), letter("en_h", "h", longPress = "-"),
                letter("en_j", "j", longPress = "+"), letter("en_k", "k", longPress = "("),
                letter("en_l", "l", longPress = ")")
            ).apply { widthScale = 0.9f },
            row(
                action("en_shift", "⇧", KeyActions.SHIFT, 1.5f, 24f),
                letter("en_z", "z", longPress = "*"), letter("en_x", "x", longPress = "\""),
                letter("en_c", "c", longPress = "'|ç"), letter("en_v", "v", longPress = ":"),
                letter("en_b", "b", longPress = ";"), letter("en_n", "n", longPress = "!|ñ"),
                letter("en_m", "m", longPress = "?"),
                action("en_backspace", "⌫", KeyActions.BACKSPACE, 1.5f, 24f)
            ),
            row(
                action("en_page1", "?123", KeyActions.PAGE_SYMBOLS1, 1.3f, 14f),
                special("en_exclamation", "!", 1.3f, 18f),
                special("en_comma", ",", 1f, 18f),
                action("en_space", "English", KeyActions.SPACE, 3f, 14f),
                special("en_dot", ".", 1f, 18f, ",|!|?|:|;|-|..."),
                special("en_question", "?", 1f, 18f),
                action("en_enter", "⏎", KeyActions.ENTER, 1.5f, 24f)
            )
        )
    )

    fun symbols1(): KeyboardLayout = KeyboardLayout(
        KeyboardLayoutIds.SYMBOLS_1,
        mutableListOf(
            digitRow("s1"),
            row(
                special("s1_at", "@"), special("s1_hash", "#"),
                special("s1_ruble", "₽"), special("s1_underscore", "_"),
                special("s1_amp", "&"), special("s1_minus", "-"),
                special("s1_plus", "+"), special("s1_lparen", "("),
                special("s1_rparen", ")"), special("s1_slash", "/")
            ),
            row(
                special("s1_star", "*"), special("s1_quote", "\""),
                special("s1_apostrophe", "'"), special("s1_colon", ":"),
                special("s1_semicolon", ";"), special("s1_exclamation", "!"),
                special("s1_question", "?"),
                action("s1_backspace", "⌫", KeyActions.BACKSPACE, 1.5f, 24f)
            ),
            row(
                action("s1_letters", "АБВ", KeyActions.PAGE_LETTERS, 1.3f, 14f),
                action("s1_page2", "=\\<", KeyActions.PAGE_SYMBOLS2, 1.3f, 14f),
                action("s1_space", "Пробел", KeyActions.SPACE, 3f, 14f),
                action("s1_enter", "⏎", KeyActions.ENTER, 1.5f, 24f)
            )
        )
    )

    fun symbols2(): KeyboardLayout = KeyboardLayout(
        KeyboardLayoutIds.SYMBOLS_2,
        mutableListOf(
            row(
                special("s2_tilde", "~"), special("s2_grave", "`"),
                special("s2_pipe", "|"), special("s2_bullet", "•"),
                special("s2_root", "√"), special("s2_pi", "π"),
                special("s2_divide", "÷"), special("s2_multiply", "×"),
                special("s2_para", "¶")
            ),
            row(
                special("s2_delta", "∆"), special("s2_pound", "£"),
                special("s2_euro", "€"), special("s2_yen", "¥"),
                special("s2_caret", "^"), special("s2_degree", "°"),
                special("s2_lbrace", "{"), special("s2_rbrace", "}"),
                special("s2_lbracket", "[")
            ),
            row(
                special("s2_rbracket", "]"), special("s2_lt", "<"),
                special("s2_gt", ">"), special("s2_eq", "="),
                special("s2_backslash", "\\"), special("s2_copy", "©"),
                special("s2_reg", "®"), special("s2_tm", "™"),
                action("s2_backspace", "⌫", KeyActions.BACKSPACE, 1.5f, 24f)
            ),
            row(
                action("s2_letters", "АБВ", KeyActions.PAGE_LETTERS, 1.3f, 14f),
                action("s2_page1", "?123", KeyActions.PAGE_SYMBOLS1, 1.3f, 14f),
                action("s2_space", "Пробел", KeyActions.SPACE, 3f, 14f),
                action("s2_enter", "⏎", KeyActions.ENTER, 1.5f, 24f)
            )
        )
    )

    private fun row(vararg keys: Key): KeyRow =
        KeyRow(48f, keys.toMutableList())

    private fun digitRow(prefix: String): KeyRow = row(
        digit("${prefix}_digit_1", "1", "@"),
        digit("${prefix}_digit_2", "2", "#"),
        digit("${prefix}_digit_3", "3", "₽"),
        digit("${prefix}_digit_4", "4", "_"),
        digit("${prefix}_digit_5", "5", "&"),
        digit("${prefix}_digit_6", "6", "-"),
        digit("${prefix}_digit_7", "7", "+"),
        digit("${prefix}_digit_8", "8", "("),
        digit("${prefix}_digit_9", "9", ")"),
        digit("${prefix}_digit_0", "0", "/")
    )

    private fun digit(id: String, label: String, longPress: String): Key = Key(
        id = id,
        type = KeyType.SPECIAL,
        label = label,
        output = label,
        longPress = longPress,
        weight = 1f,
        rowHeight = 48f,
        fontSize = 18f
    )

    private fun letter(
        id: String,
        label: String,
        weight: Float = 1f,
        longPress: String = ""
    ): Key = Key(
        id = id,
        type = KeyType.LETTER,
        label = label,
        shiftLabel = label.uppercase(),
        output = label,
        longPress = longPress,
        weight = weight,
        rowHeight = 48f,
        fontSize = 18f
    )

    private fun special(
        id: String,
        label: String,
        weight: Float = 1f,
        fontSize: Float = 18f,
        longPress: String = ""
    ): Key = Key(
        id = id,
        type = KeyType.SPECIAL,
        label = label,
        output = label,
        longPress = longPress,
        weight = weight,
        rowHeight = 48f,
        fontSize = fontSize,
        fontSizeCustom = fontSize != 18f
    )

    private fun action(
        id: String,
        label: String,
        action: String,
        weight: Float = 1f,
        fontSize: Float = 18f
    ): Key = Key(
        id = id,
        type = KeyType.ACTION,
        label = label,
        output = action,
        weight = weight,
        rowHeight = 48f,
        fontSize = fontSize,
        fontSizeCustom = fontSize != 18f,
        action = action
    )
}

class KeyboardLayoutRepository(private val context: Context) {

    companion object {
        private val lock = Any()
        private const val FILE_NAME = "keyboard_layout.json"
        private const val VERSION = 1

        // Цвета старой стандартной коричневой темы, которые раньше
        // записывались в JSON как «свои» цвета клавиш. При загрузке они
        // считаются НЕ ручными и обнуляются, чтобы применялась тема.
        private val legacyDefaultColors = setOf(
            "#3E2723", // фон клавиатуры
            "#5D4037", // буквы/цифры
            "#4E342E", // служебные/строка подсказок
            "#D7A86E", // акцент (Enter и т.п.)
            "#8D6E63", // нажатая клавиша
            "#FFF3E0"  // текст
        )

        private fun migrateManualColor(value: String?): String? {
            val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (legacyDefaultColors.contains(trimmed.uppercase())) null else trimmed
        }
    }

    private val file: File = File(context.filesDir, FILE_NAME)

    fun lastModified(): Long = synchronized(lock) {
        if (file.exists()) file.lastModified() else 0L
    }

    fun load(): LayoutBundle = synchronized(lock) {
        if (!file.exists()) {
            val fresh = defaultBundle()
            write(fresh)
            return fresh
        }
        val loaded = try {
            val text = file.readText()
            parseBundle(JSONObject(text))
        } catch (t: Throwable) {
            null
        }
        if (loaded == null) {
            val fresh = defaultBundle()
            write(fresh)
            return fresh
        }
        mergeMissingDefaults(loaded)
        return loaded
    }

    fun save(bundle: LayoutBundle) = synchronized(lock) {
        write(bundle)
    }

    fun resetToDefaults(): LayoutBundle = synchronized(lock) {
        val fresh = defaultBundle()
        write(fresh)
        fresh
    }

    private fun write(bundle: LayoutBundle) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(bundleToJson(bundle).toString(2))
        } catch (_: Throwable) {
        }
    }

    private fun defaultBundle(): LayoutBundle =
        LayoutBundle(KeyboardLayoutDefaults.all())

    private fun mergeMissingDefaults(bundle: LayoutBundle) {
        val defaults = KeyboardLayoutDefaults.all()
        for ((id, layout) in defaults) {
            if (!bundle.layouts.containsKey(id)) {
                bundle.layouts[id] = layout
            }
        }
    }

    private fun bundleToJson(bundle: LayoutBundle): JSONObject {
        val layoutsObject = JSONObject()
        for ((id, layout) in bundle.layouts) {
            layoutsObject.put(id, layoutToJson(layout))
        }
        return JSONObject()
            .put("version", VERSION)
            .put("layouts", layoutsObject)
    }

    private fun layoutToJson(layout: KeyboardLayout): JSONObject {
        val rowsArray = JSONArray()
        for (row in layout.rows) {
            val rowObject = JSONObject()
                .put("height", row.height.toDouble())
                .put("widthScale", row.widthScale.toDouble())
                .put("fontSize", row.fontSize.toDouble())
                .put("hidden", row.hidden)
                .put("rowSpacing", row.rowSpacing.toDouble())
            row.gap?.let { rowObject.put("gap", it.toDouble()) }
            row.backgroundColor?.let { rowObject.put("backgroundColor", it) }
            row.shape?.let { rowObject.put("shape", it.name) }
            val keysArray = JSONArray()
            for (key in row.keys) {
                keysArray.put(keyToJson(key))
            }
            rowObject.put("keys", keysArray)
            rowsArray.put(rowObject)
        }
        return JSONObject()
            .put("id", layout.id)
            .put("name", layout.name)
            .put("rows", rowsArray)
    }

    private fun keyToJson(key: Key): JSONObject {
        val objectValue = JSONObject()
            .put("id", key.id)
            .put("type", key.type.name)
            .put("label", key.label)
            .put("shiftLabel", key.shiftLabel)
            .put("output", key.output)
            .put("longPress", key.longPress)
            .put("weight", key.weight.toDouble())
            .put("rowHeight", key.rowHeight.toDouble())
            .put("fontSize", key.fontSize.toDouble())
            .put("fontSizeCustom", key.fontSizeCustom)
            .put("shape", key.shape.name)
            .put("shapeCustom", key.shapeCustom)
            .put("hidden", key.hidden)
            .put("action", key.action)
        // Ручные цвета пишем в JSON только если пользователь задал их сам.
        key.backgroundColor?.let { objectValue.put("backgroundColor", it) }
        key.textColor?.let { objectValue.put("textColor", it) }
        return objectValue
    }

    private fun parseBundle(root: JSONObject): LayoutBundle {
        val bundle = LayoutBundle()
        val layoutsObject = root.optJSONObject("layouts") ?: return bundle
        val iterator = layoutsObject.keys()
        while (iterator.hasNext()) {
            val id = iterator.next()
            val layoutObject = layoutsObject.optJSONObject(id) ?: continue
            bundle.layouts[id] = parseLayout(id, layoutObject)
        }
        return bundle
    }

    private fun parseLayout(id: String, objectValue: JSONObject): KeyboardLayout {
        val layout = KeyboardLayout(
            objectValue.optString("id", id),
            name = objectValue.optString("name", "")
        )
        val rowsArray = objectValue.optJSONArray("rows") ?: return layout
        for (rowIndex in 0 until rowsArray.length()) {
            val rowObject = rowsArray.optJSONObject(rowIndex) ?: continue
            val rowHeight = rowObject.optDouble("height", 48.0).toFloat()
                .coerceIn(20f, 120f)
            val rowFontSize = rowObject.optDouble("fontSize", 18.0).toFloat()
                .coerceIn(8f, 72f)
            val rowShape = if (rowObject.has("shape")) {
                runCatching { KeyShape.valueOf(rowObject.optString("shape")) }.getOrNull()
            } else {
                null
            }
            val row = KeyRow(
                height = rowHeight,
                widthScale = rowObject.optDouble("widthScale", 1.0).toFloat()
                    .coerceIn(0.7f, 1.1f),
                fontSize = rowFontSize,
                gap = if (rowObject.has("gap")) {
                    rowObject.optDouble("gap", 0.0).toFloat().coerceIn(0f, 16f)
                } else {
                    null
                },
                backgroundColor = migrateManualColor(
                    rowObject.optString("backgroundColor", "")
                ),
                shape = rowShape,
                hidden = rowObject.optBoolean("hidden", false),
                rowSpacing = rowObject.optDouble("rowSpacing", 0.0).toFloat()
                    .coerceIn(0f, 16f)
            )
            val keysArray = rowObject.optJSONArray("keys")
            if (keysArray != null) {
                for (keyIndex in 0 until keysArray.length()) {
                    val keyObject = keysArray.optJSONObject(keyIndex) ?: continue
                    row.keys.add(parseKey(keyObject, rowHeight, rowFontSize))
                }
            }
            layout.rows.add(row)
        }
        return layout
    }

    private fun parseKey(objectValue: JSONObject, rowHeight: Float, rowFontSize: Float): Key {
        val type = runCatching {
            KeyType.valueOf(objectValue.optString("type", KeyType.SPECIAL.name))
        }.getOrDefault(KeyType.SPECIAL)
        val shape = runCatching {
            KeyShape.valueOf(objectValue.optString("shape", KeyShape.ROUNDED.name))
        }.getOrDefault(KeyShape.ROUNDED)
        val label = objectValue.optString("label", "")
        val fontSize = objectValue.optDouble("fontSize", rowFontSize.toDouble()).toFloat()
            .coerceIn(8f, 72f)
        val fontSizeCustom = if (objectValue.has("fontSizeCustom")) {
            objectValue.optBoolean("fontSizeCustom", false)
        } else {
            objectValue.has("fontSize") && abs(fontSize - rowFontSize) > 0.01f
        }
        val shapeCustom = if (objectValue.has("shapeCustom")) {
            objectValue.optBoolean("shapeCustom", false)
        } else {
            objectValue.has("shape") && shape != KeyShape.ROUNDED
        }
        return Key(
            id = objectValue.optString("id", "key_${System.nanoTime()}"),
            type = type,
            label = label,
            shiftLabel = objectValue.optString("shiftLabel", ""),
            output = objectValue.optString("output", label),
            longPress = objectValue.optString("longPress", ""),
            weight = objectValue.optDouble("weight", 1.0).toFloat().coerceAtLeast(0.2f),
            rowHeight = objectValue.optDouble("rowHeight", rowHeight.toDouble())
                .toFloat().coerceIn(20f, 120f),
            backgroundColor = migrateManualColor(objectValue.optString("backgroundColor", "")),
            textColor = migrateManualColor(objectValue.optString("textColor", "")),
            fontSize = fontSize,
            shape = shape,
            hidden = objectValue.optBoolean("hidden", false),
            action = objectValue.optString("action", ""),
            fontSizeCustom = fontSizeCustom,
            shapeCustom = shapeCustom
        )
    }
}
