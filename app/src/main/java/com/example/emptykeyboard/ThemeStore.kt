package com.example.emptykeyboard

import android.content.Context
import java.io.File

/**
 * Хранилище тем оформления.
 *
 * Встроенные темы лежат в `assets/themes` и читаются оттуда.
 * Темы пользователя лежат в приватной папке приложения
 * (`filesDir/themes`) — там же, где прочие приватные файлы.
 *
 * Тема — пакет оформления целиком (см. [KeyboardTheme]): один JSON-файл,
 * все разделы в одном документе.
 *
 * Старые темы не теряются: темы, сохранённые прежней версией в настройках,
 * переносятся в приватную папку один раз (см. [migrateLegacyThemes]).
 */
internal object ThemeStore {

    private const val PREFS_NAME = "keyboard_theme"
    private const val KEY_THEME_ID = "theme_id"
    private const val KEY_MIGRATED = "package_migrated_v1"

    /** Ключи прежней версии: темы лежали в настройках, а не в файлах. */
    private const val LEGACY_CUSTOM_THEME = "custom_theme"
    private const val LEGACY_CUSTOM_THEMES = "custom_themes"

    /** Папка встроенных тем в assets. */
    private const val ASSETS_THEME_DIR = "themes"

    /** Папка тем пользователя в приватном хранилище. */
    private const val USER_THEME_DIR = "themes"

    private const val BUILT_IN_PREFIX = "builtin:"
    private const val USER_PREFIX = "user:"

    /** Префикс прежней версии для своих тем. */
    private const val LEGACY_CUSTOM_PREFIX = "custom:"

    /** Тема по умолчанию: первая встроенная. */
    private const val DEFAULT_THEME_ID = "brown"

    /** Встроенные темы читаются из assets один раз за жизнь процесса. */
    private var builtInCache: List<KeyboardTheme>? = null

    /** Темы пользователя перечитываются с диска, пока их не правят. */
    private var userCache: List<KeyboardTheme>? = null

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Тема, которая сейчас выбрана.
     *
     * Если выбранную тему не удалось найти или прочитать, берётся
     * запасная: клавиатура всегда остаётся с читаемыми цветами.
     */
    fun current(context: Context): KeyboardTheme = try {
        migrateLegacyThemes(context)
        val profileId = ThemeProfiles.activeThemeId(context)
        val selection = selectedId(context)
        when {
            profileId != null -> themeById(context, profileId) ?: fallback()
            selection == null -> builtInThemes(context).firstOrNull { it.id == DEFAULT_THEME_ID }
                ?: fallback()
            selection.startsWith(USER_PREFIX) ->
                userThemes(context).firstOrNull { it.id == selection.removePrefix(USER_PREFIX) }
                    ?: fallback()
            selection.startsWith(BUILT_IN_PREFIX) ->
                builtInThemes(context).firstOrNull { it.id == selection.removePrefix(BUILT_IN_PREFIX) }
                    ?: fallback()
            else -> fallback()
        }
    } catch (t: Throwable) {
        Diag.e("THEME", "current failed", t)
        fallback()
    }

    /** Тема по идентификатору: сначала встроенная, потом своя. */
    fun themeById(context: Context, id: String): KeyboardTheme? =
        builtInThemes(context).firstOrNull { it.id == id }
            ?: userThemes(context).firstOrNull { it.id == id }

    /** Встроенные темы: файлы из `assets/themes`. */
    fun builtInThemes(context: Context): List<KeyboardTheme> {
        builtInCache?.let { return it }
        val loaded = try {
            val names = context.assets.list(ASSETS_THEME_DIR)
                ?.filter { it.endsWith(".json") }
                .orEmpty()
            names.mapNotNull { name -> readBuiltIn(context, name) }
        } catch (t: Throwable) {
            Diag.e("THEME", "built-in themes failed", t)
            emptyList()
        }
        builtInCache = loaded
        return loaded
    }

    /** Темы пользователя: файлы из приватной папки приложения. */
    fun userThemes(context: Context): List<KeyboardTheme> {
        userCache?.let { return it }
        val loaded = try {
            ThemeFiles.readAll(userThemeDir(context))
        } catch (t: Throwable) {
            Diag.e("THEME", "user themes failed", t)
            emptyList()
        }
        userCache = loaded
        return loaded
    }

    /**
     * Все темы, собранные по категориям.
     *
     * Сначала идут встроенные темы в порядке файлов, затем темы
     * пользователя. Категории идут в порядке появления.
     */
    fun categories(context: Context): List<ThemeCategory> {
        val entries = ArrayList<ThemeEntry>()
        for (theme in builtInThemes(context)) entries.add(ThemeEntry(theme, false))
        for (theme in userThemes(context)) entries.add(ThemeEntry(theme, true))
        val grouped = LinkedHashMap<String, MutableList<ThemeEntry>>()
        for (entry in entries) {
            val title = entry.theme.category.ifBlank { ThemeDefaults.USER_CATEGORY }
            grouped.getOrPut(title) { ArrayList() }.add(entry)
        }
        return grouped.map { (title, items) ->
            ThemeCategory(id = title.lowercase(), title = title, entries = items)
        }
    }

    /** Выбрать встроенную тему. */
    fun selectBuiltIn(context: Context, id: String) {
        // Ручной выбор всегда сильнее профилей «День/Ночь»: иначе тема
        // выбирается, а клавиатура остаётся на теме профиля.
        disableProfilesIfNeeded(context)
        prefs(context).edit().putString(KEY_THEME_ID, BUILT_IN_PREFIX + id).apply()
        Diag.d("THEME", "Selected built-in theme", "theme" to id)
    }

    /** Выбрать тему пользователя. */
    fun selectUser(context: Context, id: String) {
        disableProfilesIfNeeded(context)
        prefs(context).edit().putString(KEY_THEME_ID, USER_PREFIX + id).apply()
        Diag.d("THEME", "Selected user theme", "theme" to id)
    }

    private fun disableProfilesIfNeeded(context: Context) {
        if (ThemeProfiles.isEnabled(context)) {
            ThemeProfiles.setEnabled(context, false)
            Diag.d("THEME", "Profiles disabled by manual theme selection")
        }
    }

    /**
     * Сохраняет тему пользователя в приватную папку и выбирает её.
     *
     * Возвращает сохранённую тему: если идентификатор совпал со
     * встроенной темой или с другой своей темой, тема получает
     * новый идентификатор.
     */
    fun saveUserTheme(context: Context, theme: KeyboardTheme): KeyboardTheme {
        val stored = uniqueUserTheme(context, theme)
        if (ThemeFiles.write(userThemeDir(context), stored)) {
            userCache = null
            selectUser(context, stored.id)
            Diag.d("THEME", "Saved user theme", "theme" to stored.id)
        } else {
            Diag.e("THEME", "cannot save user theme", "theme" to stored.id)
        }
        return stored
    }

    /** Удаляет тему пользователя. Если она была выбрана — выбирается запасная. */
    fun deleteUserTheme(context: Context, id: String) {
        if (ThemeFiles.delete(userThemeDir(context), id)) {
            userCache = null
            if (selectedId(context) == USER_PREFIX + id) selectBuiltIn(context, fallback().id)
            Diag.d("THEME", "Deleted user theme", "theme" to id)
        }
    }

    /** Тема встроенная или своя. */
    fun isBuiltIn(context: Context, id: String): Boolean =
        builtInThemes(context).any { it.id == id }

    /** Запасная тема: используется, когда выбранную прочитать не удалось. */
    fun fallback(): KeyboardTheme = ThemeDefaults.fallback

    // ---------- Перенос тем прежней версии ----------

    /**
     * Переносит темы, сохранённые прежней версией, в приватную папку.
     *
     * Прежняя версия держала темы в настройках и в старом плоском
     * формате. Файлы читаются один раз, после чего старые записи
     * убираются, а выбранная тема переводится на новый формат.
     */
    private fun migrateLegacyThemes(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_MIGRATED, false)) return
        try {
            val legacy = LinkedHashMap<String, KeyboardTheme>()
            // Список тем прежней версии важнее одиночной темы: так же и
            // прежний код выбирал тему из списка, если она там была.
            p.getString(LEGACY_CUSTOM_THEME, null)?.let { raw ->
                legacyThemes(raw).forEach { theme -> legacy[theme.id] = theme }
            }
            p.getString(LEGACY_CUSTOM_THEMES, null)?.let { raw ->
                legacyThemes(raw).forEach { theme -> legacy[theme.id] = theme }
            }

            val builtInIds = builtInThemes(context).map { it.id }.toSet()
            val renamed = HashMap<String, String>()
            val dir = userThemeDir(context)
            for ((oldId, theme) in legacy) {
                val newId = uniqueId(oldId, builtInIds, renamed.values.toSet())
                renamed[oldId] = newId
                val stored = theme.copy(
                    id = newId,
                    category = theme.category.ifBlank { ThemeDefaults.USER_CATEGORY },
                    isCustom = true
                )
                if (!ThemeFiles.write(dir, stored)) {
                    Diag.e("THEME", "cannot migrate theme", "theme" to oldId)
                }
            }

            val editor = p.edit()
            editor.putBoolean(KEY_MIGRATED, true)
            editor.remove(LEGACY_CUSTOM_THEME)
            editor.remove(LEGACY_CUSTOM_THEMES)
            val selection = p.getString(KEY_THEME_ID, null)
            if (selection != null) {
                editor.putString(KEY_THEME_ID, migrateSelection(selection, renamed))
            }
            editor.apply()
            userCache = null
            if (legacy.isNotEmpty()) Diag.d("THEME", "Migrated legacy themes", "count" to legacy.size)
        } catch (t: Throwable) {
            Diag.e("THEME", "migration failed", t)
        }
    }

    /**
     * Переводит выбор темы прежней версии на новый формат.
     *
     * Прежде встроенные темы значились просто по идентификатору, а
     * свои — с префиксом `custom:`. Теперь у каждой темы указан
     * источник: встроенная или своя.
     */
    internal fun migrateSelection(selection: String, renamed: Map<String, String>): String =
        when {
            selection.startsWith(USER_PREFIX) -> {
                val id = selection.removePrefix(USER_PREFIX)
                USER_PREFIX + (renamed[id] ?: id)
            }
            selection.startsWith(BUILT_IN_PREFIX) -> selection
            selection.startsWith(LEGACY_CUSTOM_PREFIX) -> {
                val id = selection.removePrefix(LEGACY_CUSTOM_PREFIX)
                USER_PREFIX + (renamed[id] ?: id)
            }
            else -> BUILT_IN_PREFIX + selection
        }

    /** Темы прежней версии: список или одна тема, в старом плоском формате. */
    private fun legacyThemes(raw: String): List<KeyboardTheme> = try {
        when (val parsed = Json.parse(raw)) {
            is List<*> -> parsed.mapNotNull { item ->
                @Suppress("UNCHECKED_CAST")
                val map = item as? Map<String, Any?>
                map?.let { ThemeJson.parseLegacy(it) }
            }
            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val map = parsed as Map<String, Any?>
                listOfNotNull(ThemeJson.parseLegacy(map))
            }
            else -> emptyList()
        }
    } catch (t: Throwable) {
        Diag.e("THEME", "legacy theme broken", t)
        emptyList()
    }
    // ---------- Чтение файлов ----------

    private fun readBuiltIn(context: Context, name: String): KeyboardTheme? {
        val text = try {
            context.assets.open("$ASSETS_THEME_DIR/$name").use {
                it.readBytes().toString(Charsets.UTF_8)
            }
        } catch (t: Throwable) {
            Diag.e("THEME", "cannot read theme", t, "file" to name)
            return null
        }
        val theme = ThemeJson.parse(text)
        if (theme == null) Diag.e("THEME", "broken theme file", "file" to name)
        return theme
    }

    // ---------- Мелочи ----------

    private fun selectedId(context: Context): String? =
        prefs(context).getString(KEY_THEME_ID, null)

    private fun userThemeDir(context: Context): File =
        File(context.filesDir, USER_THEME_DIR)

    /**
     * Идентификатор темы пользователя не должен совпадать со встроенным
     * или с другой своей темой: иначе выбранную тему нельзя отличить
     * от её оригинала.
     */
    private fun uniqueUserTheme(context: Context, theme: KeyboardTheme): KeyboardTheme {
        val builtInIds = builtInThemes(context).map { it.id }.toSet()
        val taken = userThemes(context).map { it.id }.toSet() - theme.id
        if (!builtInIds.contains(theme.id) && !taken.contains(theme.id)) {
            return theme.copy(isCustom = true)
        }
        val newId = uniqueId(theme.id, builtInIds, taken)
        return theme.copy(id = newId, isCustom = true)
    }

    private fun uniqueId(base: String, builtInIds: Set<String>, taken: Set<String>): String {
        if (!builtInIds.contains(base) && !taken.contains(base)) return base
        val suffix = base.hashCode().toUInt().toString(16)
        var candidate = "${base}_$suffix"
        var step = 1
        while (builtInIds.contains(candidate) || taken.contains(candidate)) {
            candidate = "${base}_${suffix}_$step"
            step++
        }
        return candidate
    }
}
