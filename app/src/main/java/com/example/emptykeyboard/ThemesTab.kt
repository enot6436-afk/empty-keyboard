package com.example.emptykeyboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.PopupMenu
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

class ThemesTab(
    private val activity: AppCompatActivity,
    private val root: View,
    private val onPickPhoto: () -> Unit,
    private val onOpenWallpapers: () -> Unit,
    private val onImportTheme: () -> Unit,
    private val onExportTheme: (KeyboardTheme) -> Unit,
    private val onGenerate: (() -> Unit)? = null
) {

    private data class ColorItem(
        val title: String,
        val get: (KeyboardTheme) -> Int,
        val update: (KeyboardTheme, Int) -> KeyboardTheme
    )

    private var activeTheme: KeyboardTheme = ThemeDefaults.fallback
    private var editMode = false
    private var favorites: MutableSet<String> = mutableSetOf()

    private lateinit var sections: LinearLayout

    private val favoritesPrefs by lazy {
        activity.getSharedPreferences(FAVORITES_PREFS, Context.MODE_PRIVATE)
    }

    fun attach() {
        activeTheme = ThemeStore.current(activity)
        loadFavorites()
        sections = root.findViewById(R.id.themes_sections)

        // Кнопки «Новая тема» и «Обои» убраны с шапки: они дублировали
        // карточку «Создать тему» и раздел «Обои» ниже.
        val generate = root.findViewById<View>(R.id.themes_generate)
        if (onGenerate == null) {
            // Экрана генерации ещё нет: баннер спрятан, а не ведёт в пустоту.
            generate.visibility = View.GONE
        } else {
            generate.visibility = View.VISIBLE
            generate.setOnClickListener { onGenerate.invoke() }
        }
        root.findViewById<FloatingActionButton>(R.id.themes_test_fab).setOnClickListener {
            showTestKeyboard()
        }

        buildSections()
    }

    fun refreshAfterImport() {
        activeTheme = ThemeStore.current(activity)
        buildSections()
    }

    fun onPhotoPicked(uri: Uri) {
        if (!WallpaperStore.canAdd(activity)) {
            Toast.makeText(
                activity,
                "Больше ${WallpaperLimits.MAX_WALLPAPERS} обоев добавить нельзя",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val id = "wp_${System.currentTimeMillis()}"
        Toast.makeText(activity, "Загружаем фото…", Toast.LENGTH_SHORT).show()
        WallpaperLoader.importFromGallery(
            context = activity,
            uri = uri,
            id = id,
            onSuccess = {
                val settings = WallpaperSettings(id = id, name = WallpaperStore.nextName(activity))
                if (WallpaperStore.save(activity, settings)) {
                    WallpaperStore.select(activity, id)
                    buildSections()
                    Toast.makeText(activity, "Фото добавлено на фон", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, "Не удалось сохранить фон", Toast.LENGTH_SHORT).show()
                }
            },
            onError = {
                Toast.makeText(activity, "Не удалось прочитать картинку", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun loadFavorites() {
        favorites = favoritesPrefs.getStringSet(FAVORITES_KEY, emptySet())
            ?.toMutableSet()
            ?: mutableSetOf()
    }

    private fun saveFavorites() {
        favoritesPrefs.edit().putStringSet(FAVORITES_KEY, HashSet(favorites)).apply()
    }

    private fun isFavorite(id: String): Boolean = favorites.contains(id)

    private fun toggleFavorite(id: String): Boolean {
        val next = if (favorites.remove(id)) {
            false
        } else {
            favorites.add(id)
            true
        }
        saveFavorites()
        buildSections()
        Toast.makeText(
            activity,
            if (next) "Добавлено в избранное" else "Убрано из избранного",
            Toast.LENGTH_SHORT
        ).show()
        return next
    }

    private fun favoriteLabel(id: String): String =
        if (isFavorite(id)) "Из избранного" else "В избранное"

    private fun buildSections() {
        sections.removeAllViews()

        val userThemes = ThemeStore.userThemes(activity)
        val myThemes = userThemes
            .filterNot { it.id.startsWith(WALLPAPER_THEME_PREFIX) }
            .sortedByDescending { isFavorite(it.id) }

        addThemeSection(
            title = "Мои темы",
            themes = myThemes,
            actions = listOf(
                "Импорт" to onImportTheme,
                (if (editMode) "Готово" else "Изменить") to {
                    editMode = !editMode
                    buildSections()
                }
            ),
            emptyCard = createActionCard(
                title = "Создать тему",
                subtitle = "Копия текущей",
                onClick = { createNewTheme() }
            ),
            // Карточка «Создать тему» стоит в разделе всегда, а не только
            // пока своих тем нет: единственный способ создать тему не должен
            // пропадать вместе с первой же темой.
            alwaysShowCard = true
        )

        buildWallpapersSection()
        buildWallpaperThemesSection()

        val categories = ThemeStore.categories(activity)
            .filter { it.title != ThemeDefaults.USER_CATEGORY && it.entries.isNotEmpty() }
        val ordered = ArrayList<ThemeCategory>()
        for (title in CATEGORY_ORDER) {
            categories.firstOrNull { it.title == title }?.let { ordered.add(it) }
        }
        for (category in categories) {
            if (category.title !in CATEGORY_ORDER) ordered.add(category)
        }
        for (category in ordered) {
            addThemeSection(
                title = category.title,
                themes = category.entries.map { it.theme },
                actions = emptyList(),
                emptyCard = null
            )
        }

        addSpacer(24)
    }

    private fun buildWallpapersSection() {
        val wallpapers = WallpaperStore.list(activity)
        val current = WallpaperStore.current(activity)
        val actions = ArrayList<Pair<String, () -> Unit>>()
        actions.add("Все обои" to onOpenWallpapers)
        if (current != null) {
            actions.add("Убрать" to {
                WallpaperStore.clear(activity)
                buildSections()
                Toast.makeText(activity, "Обои убраны", Toast.LENGTH_SHORT).show()
            })
        }
        addHeader("Обои", actions)

        val row = newHorizontalRow()
        for (wallpaper in wallpapers) {
            row.addView(createWallpaperCard(wallpaper, wallpaper.id == current?.id))
        }
        row.addView(createAddWallpaperCard())
        sections.addView(horizontalContainer(row))
    }

    /**
     * Раздел «Под цвет обоев»: по каждым обоям — карточка темы, собранная
     * из палитры картинки. Без обоев раздела нет вовсе.
     */
    private fun buildWallpaperThemesSection() {
        val wallpapers = WallpaperStore.list(activity)
        if (wallpapers.isEmpty()) return

        addHeader("Под цвет обоев", emptyList())
        val row = newHorizontalRow()
        sections.addView(horizontalContainer(row))
        for (wallpaper in wallpapers) {
            WallpaperLoader.buildThemeAsync(activity, wallpaper.id, activeTheme) { theme ->
                // Палитра готова после перестройки списка: карточку
                // добавляем, только если раздел ещё на экране.
                if (theme != null && row.isAttachedToWindow) {
                    row.addView(createWallpaperThemeCard(theme.copy(name = wallpaper.name)))
                }
            }
        }
    }

    private fun createWallpaperThemeCard(theme: KeyboardTheme): View =
        createThemeCard(theme, onApply = { applyWallpaperTheme(it) })

    private fun applyWallpaperTheme(theme: KeyboardTheme) {
        val stored = ThemeStore.saveUserTheme(activity, theme)
        activeTheme = stored
        buildSections()
        Toast.makeText(activity, "Тема: ${stored.name}", Toast.LENGTH_SHORT).show()
    }

    private fun addThemeSection(
        title: String,
        themes: List<KeyboardTheme>,
        actions: List<Pair<String, () -> Unit>>,
        emptyCard: View?,
        alwaysShowCard: Boolean = false
    ) {
        addHeader(title, actions)
        val row = newHorizontalRow()
        for (theme in themes) row.addView(createThemeCard(theme))
        if (emptyCard != null && (themes.isEmpty() || alwaysShowCard)) {
            row.addView(emptyCard)
        }
        sections.addView(horizontalContainer(row))
    }

    private fun addHeader(title: String, actions: List<Pair<String, () -> Unit>>) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(8), dp(2))
        }
        row.addView(TextView(activity).apply {
            text = title
            textSize = 16f
            setTextColor(appColor(R.color.app_text_primary))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        for ((label, action) in actions) {
            row.addView(TextView(activity).apply {
                text = label
                textSize = 13f
                setTextColor(appColor(R.color.app_accent))
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                foreground = selectableForeground()
                isClickable = true
                isFocusable = true
                setOnClickListener { action() }
            })
        }
        sections.addView(row)
    }

    private fun newHorizontalRow(): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
        setPadding(dp(14), dp(2), dp(14), dp(6))
    }

    private fun horizontalContainer(row: LinearLayout): HorizontalScrollView =
        HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(row)
        }

    private fun addSpacer(height: Int) {
        sections.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(height)
            )
        })
    }

    private fun createThemeCard(
        theme: KeyboardTheme,
        onApply: (KeyboardTheme) -> Unit = { applyTheme(it) }
    ): View {
        val selected = theme.id == activeTheme.id
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            foreground = selectableForeground()
            background = rounded(R.color.app_card, dp(16).toFloat()).apply {
                if (selected) {
                    setStroke(dp(2), appColor(R.color.app_accent))
                } else {
                    setStroke(dp(1), appColor(R.color.app_card_stroke))
                }
            }
            setPadding(dp(8), dp(8), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(dp(154), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(10) }
            setOnClickListener {
                if (editMode) startEditing(theme) else onApply(theme)
            }
            setOnLongClickListener {
                showThemeMenu(this, theme)
                true
            }
        }

        val preview = createMiniPreview(theme)
        card.addView(preview, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(92)
        ))

        if (isFavorite(theme.id)) {
            preview.addView(createBadge("★", Gravity.TOP or Gravity.START))
        }
        if (selected) {
            preview.addView(createBadge("✓", Gravity.TOP or Gravity.END))
        }

        val nameRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5) }
        }
        nameRow.addView(TextView(activity).apply {
            text = theme.name
            textSize = 13f
            setTextColor(appColor(R.color.app_text_primary))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        })
        val more = ImageButton(activity).apply {
            setImageResource(R.drawable.ic_more_vert)
            background = null
            imageTintList = ColorStateList.valueOf(appColor(R.color.app_text_secondary))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            contentDescription = "Действия с темой ${theme.name}"
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            setOnClickListener { showThemeMenu(this, theme) }
        }
        nameRow.addView(more)
        card.addView(nameRow)

        return card
    }

    private fun createMiniPreview(theme: KeyboardTheme): FrameLayout {
        val frame = FrameLayout(activity).apply {
            background = rounded(R.color.app_tile, dp(14).toFloat())
            clipToOutline = true
        }
        fillMiniPreview(frame, theme)
        return frame
    }

    private fun fillMiniPreview(frame: FrameLayout, theme: KeyboardTheme) {
        frame.removeAllViews()

        val backgroundView = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        when (theme.background.type) {
            "image" -> {
                val bitmap = ThemeBackgroundCache.source(
                    activity,
                    theme,
                    theme.background.imageFile
                )
                if (bitmap != null) {
                    backgroundView.setImageBitmap(bitmap)
                } else {
                    backgroundView.setBackgroundColor(theme.colors.background)
                }
            }

            "gradient" -> {
                backgroundView.background = gradientDrawable(theme)
            }

            else -> {
                backgroundView.setBackgroundColor(theme.colors.background)
            }
        }
        frame.addView(backgroundView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val grid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val labels = listOf(
            "A" to theme.colors.keyFill,
            "B" to theme.colors.digitFill,
            "C" to theme.colors.specialFill,
            "D" to theme.colors.accent
        )
        var index = 0
        for (rowIndex in 0 until 2) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (columnIndex in 0 until 2) {
                val (label, fill) = labels[index++]
                row.addView(createMiniKey(theme, label, fill))
            }
            grid.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        frame.addView(grid, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun createMiniKey(theme: KeyboardTheme, label: String, fill: Int): TextView {
        val preferred = if (label == "C" || label == "D") {
            theme.colors.specialText
        } else {
            theme.colors.text
        }
        val text = when (theme.font.caps) {
            "lower" -> label.lowercase()
            else -> label.uppercase()
        }
        val keyHeight = (26f * theme.key.heightScale).coerceIn(18f, 34f).toInt()
        val gap = theme.key.gap.coerceIn(0f, 8f)
        return TextView(activity).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(Contrast.readableOn(fill, preferred))
            textSize = (13f * theme.font.sizeScale).coerceIn(9f, 20f)
            typeface = typefaceFor(theme.font.family, theme.font.weight)
            includeFontPadding = false
            background = keyDrawable(theme, fill)
            layoutParams = LinearLayout.LayoutParams(0, dp(keyHeight), 1f).apply {
                val margin = dp((gap / 2f + 1f).toInt())
                setMargins(margin, margin, margin, margin)
            }
        }
    }

    private fun createBadge(text: String, badgeGravity: Int): TextView = TextView(activity).apply {
        this.text = text
        textSize = 11f
        setGravity(Gravity.CENTER)
        setTextColor(appColor(R.color.app_on_accent))
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(appColor(R.color.app_accent))
        }
        layoutParams = FrameLayout.LayoutParams(dp(20), dp(20)).apply {
            gravity = badgeGravity
            setMargins(dp(5), dp(5), dp(5), dp(5))
        }
    }

    private fun createActionCard(
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        foreground = selectableForeground()
        background = rounded(R.color.app_tile, dp(16).toFloat()).apply {
            setStroke(dp(1), appColor(R.color.app_card_stroke))
        }
        setPadding(dp(12), dp(12), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(dp(154), dp(136))
        setOnClickListener { onClick() }

        addView(TextView(activity).apply {
            text = "+"
            textSize = 26f
            setTextColor(appColor(R.color.app_accent))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        })
        addView(TextView(activity).apply {
            text = title
            textSize = 14f
            setTextColor(appColor(R.color.app_text_primary))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, 0)
        })
        if (subtitle.isNotEmpty()) {
            addView(TextView(activity).apply {
                text = subtitle
                textSize = 12f
                setTextColor(appColor(R.color.app_text_secondary))
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            })
        }
    }

    private fun createWallpaperCard(
        wallpaper: WallpaperSettings,
        selected: Boolean
    ): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            foreground = selectableForeground()
            background = rounded(R.color.app_card, dp(14).toFloat()).apply {
                if (selected) {
                    setStroke(dp(2), appColor(R.color.app_accent))
                } else {
                    setStroke(dp(1), appColor(R.color.app_card_stroke))
                }
            }
            setPadding(dp(6), dp(6), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(dp(124), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(10) }
            setOnClickListener {
                WallpaperStore.select(activity, wallpaper.id)
                buildSections()
                Toast.makeText(activity, "Обои: ${wallpaper.name}", Toast.LENGTH_SHORT).show()
            }
            setOnLongClickListener {
                confirmDeleteWallpaper(wallpaper)
                true
            }
        }

        val thumbFrame = FrameLayout(activity).apply {
            background = rounded(R.color.app_tile, dp(10).toFloat())
            clipToOutline = true
        }
        val thumb = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        thumbFrame.addView(thumb, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        if (selected) {
            thumbFrame.addView(createBadge("✓", Gravity.TOP or Gravity.END))
        }
        card.addView(thumbFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(76)
        ))
        card.addView(TextView(activity).apply {
            text = wallpaper.name
            textSize = 12f
            setTextColor(appColor(R.color.app_text_primary))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), dp(5), dp(2), 0)
        })

        WallpaperLoader.thumbnailAsync(activity, wallpaper.id) { bitmap ->
            if (bitmap != null) thumb.setImageBitmap(bitmap)
        }
        return card
    }

    /** Последний элемент ленты обоев: «+» — добавить из галереи. */
    private fun createAddWallpaperCard(): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        foreground = selectableForeground()
        background = rounded(R.color.app_tile, dp(14).toFloat()).apply {
            setStroke(dp(1), appColor(R.color.app_card_stroke))
        }
        setPadding(dp(6), dp(6), dp(6), dp(7))
        layoutParams = LinearLayout.LayoutParams(dp(124), dp(105))
        setOnClickListener { onPickPhoto() }
        addView(TextView(activity).apply {
            text = "+"
            textSize = 30f
            setTextColor(appColor(R.color.app_accent))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        })
    }

    private fun applyTheme(theme: KeyboardTheme) {
        val profilesWereOn = ThemeProfiles.isEnabled(activity)
        if (theme.isCustom) {
            ThemeStore.selectUser(activity, theme.id)
        } else {
            ThemeStore.selectBuiltIn(activity, theme.id)
        }
        activeTheme = theme
        buildSections()
        val message = if (profilesWereOn) {
            "Тема: ${theme.name}. Профили «День/Ночь» выключены"
        } else {
            "Тема: ${theme.name}"
        }
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
    }

    private fun createNewTheme() {
        val base = ThemeStore.current(activity)
        val stored = ThemeStore.saveUserTheme(
            activity,
            base.copy(
                id = "user_${System.currentTimeMillis()}",
                name = "Новая тема",
                category = ThemeDefaults.USER_CATEGORY,
                author = "Вы",
                isCustom = true
            )
        )
        activeTheme = stored
        buildSections()
        startEditing(stored)
    }

    private fun duplicateTheme(theme: KeyboardTheme): KeyboardTheme {
        val stored = ThemeStore.saveUserTheme(
            activity,
            theme.copy(
                id = "user_${System.currentTimeMillis()}",
                name = "${theme.name} (копия)",
                category = ThemeDefaults.USER_CATEGORY,
                isCustom = true
            )
        )
        activeTheme = stored
        buildSections()
        Toast.makeText(activity, "Создана копия темы", Toast.LENGTH_SHORT).show()
        return stored
    }

    private fun showThemeMenu(anchor: View, theme: KeyboardTheme) {
        // Тема приложения, а не собственный overlay: иначе фон и текст
        // меню могли совпасть по цвету и пункты становились нечитаемыми.
        val popup = PopupMenu(
            androidx.appcompat.view.ContextThemeWrapper(activity, R.style.Theme_EmptyKeyboard_Popup),
            anchor
        )
        var id = 1
        val favoriteId = id++
        val editId = id++
        val duplicateId = id++
        val exportId = id++
        val deleteId = id++
        popup.menu.add(0, favoriteId, 0, favoriteLabel(theme.id))
        popup.menu.add(0, editId, 1, "Изменить")
        popup.menu.add(0, duplicateId, 2, "Дублировать")
        popup.menu.add(0, exportId, 3, "Экспорт")
        if (theme.isCustom) popup.menu.add(0, deleteId, 4, "Удалить")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                favoriteId -> toggleFavorite(theme.id)
                editId -> startEditing(theme)
                duplicateId -> startEditing(duplicateTheme(theme))
                exportId -> onExportTheme(theme)
                deleteId -> confirmDelete(theme)
            }
            true
        }
        popup.show()
    }

    private fun confirmDelete(theme: KeyboardTheme) {
        if (!theme.isCustom) {
            Toast.makeText(activity, "Встроенные темы удалить нельзя", Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = AlertDialog.Builder(activity, R.style.Theme_EmptyKeyboard_Dialog)
            .setTitle("Удалить тему?")
            .setMessage("«${theme.name}» будет удалена безвозвратно.")
            .setPositiveButton("Удалить") { _, _ ->
                ThemeStore.deleteUserTheme(activity, theme.id)
                activeTheme = ThemeStore.current(activity)
                buildSections()
                Toast.makeText(activity, "Удалено: ${theme.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
        dialog.window?.setBackgroundDrawable(rounded(R.color.app_card, dp(28).toFloat()))
    }

    private fun confirmDeleteWallpaper(wallpaper: WallpaperSettings) {
        val dialog = AlertDialog.Builder(activity, R.style.Theme_EmptyKeyboard_Dialog)
            .setTitle("Удалить обои?")
            .setMessage("«${wallpaper.name}» будут удалены.")
            .setPositiveButton("Удалить") { _, _ ->
                WallpaperStore.delete(activity, wallpaper.id)
                buildSections()
                Toast.makeText(activity, "Обои удалены", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
        dialog.window?.setBackgroundDrawable(rounded(R.color.app_card, dp(28).toFloat()))
    }

    private fun startEditing(theme: KeyboardTheme) {
        val dialog = BottomSheetDialog(activity, R.style.Theme_EmptyKeyboard_BottomSheet)
        var draft = theme
        var editingId: String? = if (theme.isCustom) theme.id else null
        var favoriteButton: Button? = null

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(28))
        }

        val previewFrame = FrameLayout(activity).apply {
            background = rounded(R.color.app_tile, dp(14).toFloat())
            clipToOutline = true
        }
        fillMiniPreview(previewFrame, draft)

        fun persistDraft(): KeyboardTheme {
            val previousId = draft.id
            val currentId = editingId
            val themeToSave = if (currentId != null) {
                draft.copy(id = currentId, isCustom = true)
            } else {
                draft.copy(
                    id = "user_${System.currentTimeMillis()}",
                    category = ThemeDefaults.USER_CATEGORY,
                    isCustom = true
                )
            }
            val stored = ThemeStore.saveUserTheme(activity, themeToSave)
            if (currentId == null && favorites.remove(previousId)) {
                favorites.add(stored.id)
                saveFavorites()
            }
            draft = stored
            editingId = stored.id
            activeTheme = stored
            return stored
        }

        fun update(transform: (KeyboardTheme) -> KeyboardTheme) {
            draft = transform(draft)
            persistDraft()
            fillMiniPreview(previewFrame, draft)
            favoriteButton?.text = favoriteLabel(draft.id)
        }

        content.addView(previewFrame, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(110)
        ).apply { topMargin = dp(6) })

        content.addView(sectionTitle("Название"))
        content.addView(EditText(activity).apply {
            setText(draft.name)
            setTextColor(appColor(R.color.app_text_primary))
            setHintTextColor(appColor(R.color.app_text_secondary))
            hint = "Название темы"
            textSize = 15f
            setSingleLine(true)
            background = rounded(R.color.app_tile, dp(12).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                override fun afterTextChanged(s: Editable?) {
                    val name = s?.toString()?.trim().orEmpty()
                    if (name.isNotEmpty() && name != draft.name) {
                        update { it.copy(name = name) }
                    }
                }
            })
        })

        content.addView(sectionTitle("Цвета"))
        for (item in COLOR_ITEMS) {
            content.addView(colorRow(item.title, item.get(draft)) { color ->
                update { item.update(it, color) }
            })
        }

        content.addView(sectionTitle("Форма"))
        content.addView(fieldLabel("Форма клавиш"))
        content.addView(optionChips(SHAPE_OPTIONS, draft.key.shape) { value ->
            update { it.copy(key = it.key.copy(shape = value)) }
        })
        content.addView(sliderRow("Радиус", draft.key.radius.toInt().coerceIn(0, 40), 40, { "$it dp" }) {
            update { theme -> theme.copy(key = theme.key.copy(radius = it.toFloat())) }
        })
        content.addView(sliderRow("Зазор", draft.key.gap.toInt().coerceIn(0, 16), 16, { "$it dp" }) {
            update { theme -> theme.copy(key = theme.key.copy(gap = it.toFloat())) }
        })
        content.addView(sliderRow(
            "Высота",
            (draft.key.heightScale * 100f).toInt().coerceIn(50, 150) - 50,
            100,
            { "${it + 50}%" }
        ) {
            update { theme -> theme.copy(key = theme.key.copy(heightScale = (it + 50) / 100f)) }
        })
        content.addView(sliderRow("Обводка", draft.key.borderWidth.toInt().coerceIn(0, 8), 8, { "$it dp" }) {
            update { theme -> theme.copy(key = theme.key.copy(borderWidth = it.toFloat())) }
        })
        content.addView(sliderRow("Тень", (draft.key.shadow * 100f).toInt().coerceIn(0, 100), 100, { "$it%" }) {
            update { theme -> theme.copy(key = theme.key.copy(shadow = it / 100f)) }
        })
        content.addView(sliderRow("Свечение", (draft.key.glow * 100f).toInt().coerceIn(0, 100), 100, { "$it%" }) {
            update { theme -> theme.copy(key = theme.key.copy(glow = it / 100f)) }
        })
        content.addView(sliderRow("Стекло", draft.key.glassAlpha.coerceIn(0, 100), 100, { "$it%" }) {
            update { theme -> theme.copy(key = theme.key.copy(glassAlpha = it)) }
        })
        content.addView(sliderRow(
            "Градиент",
            (draft.key.gradientStrength * 100f).toInt().coerceIn(0, 100),
            100,
            { "$it%" }
        ) {
            update { theme -> theme.copy(key = theme.key.copy(gradientStrength = it / 100f)) }
        })

        content.addView(sectionTitle("Шрифт"))
        content.addView(fieldLabel("Семейство"))
        content.addView(optionChips(FONT_OPTIONS, draft.font.family) { value ->
            update { it.copy(font = it.font.copy(family = value)) }
        })
        content.addView(sliderRow(
            "Насыщенность",
            (draft.font.weight / 100 - 1).coerceIn(0, 8),
            8,
            { "${(it + 1) * 100}" }
        ) {
            update { theme -> theme.copy(font = theme.font.copy(weight = (it + 1) * 100)) }
        })
        content.addView(sliderRow(
            "Размер",
            (draft.font.sizeScale * 100f).toInt().coerceIn(50, 200) - 50,
            150,
            { "${it + 50}%" }
        ) {
            update { theme -> theme.copy(font = theme.font.copy(sizeScale = (it + 50) / 100f)) }
        })
        content.addView(fieldLabel("Регистр"))
        content.addView(optionChips(CAPS_OPTIONS, draft.font.caps) { value ->
            update { it.copy(font = it.font.copy(caps = value)) }
        })

        content.addView(sectionTitle("Эффект"))
        content.addView(fieldLabel("Нажатие"))
        content.addView(optionChips(PRESS_OPTIONS, draft.effects.press) { value ->
            update { it.copy(effects = it.effects.copy(press = value)) }
        })
        content.addView(colorRow("Цвет эффекта", draft.effects.color) { color ->
            update { it.copy(effects = it.effects.copy(color = color)) }
        })
        content.addView(sliderRow(
            "Длительность",
            draft.effects.durationMs.coerceIn(0, 60),
            60,
            { "$it мс" }
        ) {
            update { theme -> theme.copy(effects = theme.effects.copy(durationMs = it)) }
        })

        content.addView(sectionTitle("Подсказки"))
        content.addView(switchRow("Показывать подсказки", draft.hints.show) { value ->
            update { it.copy(hints = it.hints.copy(show = value)) }
        })
        content.addView(sliderRow(
            "Размер",
            draft.hints.size.toInt().coerceIn(8, 32) - 8,
            24,
            { "${it + 8} sp" }
        ) {
            update { theme -> theme.copy(hints = theme.hints.copy(size = (it + 8).toFloat())) }
        })
        content.addView(colorRow("Цвет подсказок", draft.hints.color) { color ->
            update { it.copy(hints = it.hints.copy(color = color)) }
        })

        content.addView(sectionTitle("Фон"))
        content.addView(fieldLabel("Тип фона"))
        val backgroundChips = optionChips(BACKGROUND_OPTIONS, draft.background.type) { value ->
            update { it.copy(background = it.background.copy(type = value)) }
        }
        content.addView(backgroundChips)
        content.addView(colorRow(
            "Цвет 1",
            draft.background.colors.firstOrNull() ?: draft.colors.background
        ) { color ->
            update { theme -> updateBackgroundColor(theme, 0, color) }
        })
        content.addView(colorRow(
            "Цвет 2",
            draft.background.colors.getOrNull(1) ?: draft.colors.background
        ) { color ->
            update { theme -> updateBackgroundColor(theme, 1, color) }
        })
        content.addView(sliderRow(
            "Угол",
            (draft.background.angle / 45).coerceIn(0, 7),
            7,
            { "${it * 45}°" }
        ) {
            update { theme -> theme.copy(background = theme.background.copy(angle = it * 45)) }
        })
        content.addView(sliderRow(
            "Затемнение",
            (draft.background.dim * 100f).toInt().coerceIn(0, 90),
            90,
            { "$it%" }
        ) {
            update { theme -> theme.copy(background = theme.background.copy(dim = it / 100f)) }
        })
        content.addView(sliderRow(
            "Размытие",
            (draft.background.blur * 100f).toInt().coerceIn(0, 100),
            100,
            { "$it%" }
        ) {
            update { theme -> theme.copy(background = theme.background.copy(blur = it / 100f)) }
        })
        content.addView(sliderRow(
            "Масштаб",
            (draft.background.scale * 100f).toInt().coerceIn(100, 300) - 100,
            200,
            { "${it + 100}%" }
        ) {
            update { theme -> theme.copy(background = theme.background.copy(scale = (it + 100) / 100f)) }
        })
        content.addView(sliderRow(
            "Сдвиг по X",
            ((draft.background.offsetX + 1f) * 100f).toInt().coerceIn(0, 200),
            200,
            { "${it - 100}%" }
        ) {
            update { theme -> theme.copy(background = theme.background.copy(offsetX = (it - 100) / 100f)) }
        })
        content.addView(sliderRow(
            "Сдвиг по Y",
            ((draft.background.offsetY + 1f) * 100f).toInt().coerceIn(0, 200),
            200,
            { "${it - 100}%" }
        ) {
            update { theme -> theme.copy(background = theme.background.copy(offsetY = (it - 100) / 100f)) }
        })
        content.addView(secondaryButton("Взять текущие обои") {
            val wallpaper = WallpaperStore.current(activity)
            if (wallpaper == null) {
                Toast.makeText(activity, "Сначала выберите обои", Toast.LENGTH_SHORT).show()
                return@secondaryButton
            }
            try {
                val source = WallpaperStore.imageFile(activity, wallpaper.id)
                val dir = File(activity.filesDir, "themes")
                if (!dir.exists()) dir.mkdirs()
                // Расширение — как у исходника: обои лежат в webp, png или jpg.
                val extension = when {
                    source.name.endsWith(".webp") -> ".webp"
                    source.name.endsWith(".png") -> ".png"
                    else -> ".jpg"
                }
                val target = File(dir, "bg_${System.currentTimeMillis()}$extension")
                source.copyTo(target, overwrite = true)
                update { theme ->
                    theme.copy(background = theme.background.copy(
                        type = "image",
                        imageFile = target.name
                    ))
                }
                val imageChip = backgroundChips.getChildAt(2) as? Chip
                if (imageChip != null) backgroundChips.check(imageChip.id)
                Toast.makeText(activity, "Обои взяты в тему", Toast.LENGTH_SHORT).show()
            } catch (t: Throwable) {
                Toast.makeText(activity, "Не удалось взять обои", Toast.LENGTH_SHORT).show()
            }
        })

        content.addView(sectionTitle("Действия"))
        val actionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val favorite = actionButton(favoriteLabel(draft.id)) {
            toggleFavorite(draft.id)
            favoriteButton?.text = favoriteLabel(draft.id)
        }
        favoriteButton = favorite
        actionRow.addView(favorite, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            marginEnd = dp(6)
        })
        actionRow.addView(actionButton("Дублировать") {
            val copy = duplicateTheme(draft)
            dialog.dismiss()
            startEditing(copy)
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            marginStart = dp(6)
        })
        content.addView(actionRow)

        val actionRow2 = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        actionRow2.addView(actionButton("Экспорт") { onExportTheme(draft) },
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        actionRow2.addView(actionButton("Удалить", danger = true) {
            if (!draft.isCustom) {
                Toast.makeText(activity, "Встроенные темы удалить нельзя", Toast.LENGTH_SHORT).show()
            } else {
                val target = draft
                dialog.dismiss()
                confirmDelete(target)
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(6) })
        content.addView(actionRow2)

        content.addView(actionButton("Готово", primary = true) { dialog.dismiss() },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(50)
            ).apply { topMargin = dp(16) })

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.74f).toInt()
            )
            addView(content)
        }

        val sheetRoot = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
            addView(View(activity).apply {
                background = rounded(R.color.app_card_stroke, dp(2).toFloat())
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(12)
                }
            })
            addView(TextView(activity).apply {
                text = "Редактор темы"
                textSize = 18f
                setTextColor(appColor(R.color.app_text_primary))
                setTypeface(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(0, 0, 0, dp(6))
            })
            addView(scroll)
        }

        dialog.setContentView(sheetRoot)
        dialog.setOnShowListener {
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.behavior.skipCollapsed = true
        }
        dialog.setOnDismissListener { buildSections() }
        dialog.window?.setDimAmount(0.55f)
        dialog.show()
    }

    private fun colorRow(title: String, initial: Int, onPick: (Int) -> Unit): View {
        var color = initial
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            foreground = selectableForeground()
            background = rounded(R.color.app_tile, dp(12).toFloat())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val swatch = View(activity).apply {
            background = colorCircle(initial)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) }
        }
        val hex = TextView(activity).apply {
            text = colorToHex(initial)
            textSize = 13f
            setTextColor(appColor(R.color.app_text_secondary))
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(swatch)
        row.addView(TextView(activity).apply {
            text = title
            textSize = 14f
            setTextColor(appColor(R.color.app_text_primary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(hex)
        row.setOnClickListener {
            showColorSheet(title, color) { picked ->
                color = picked
                swatch.background = colorCircle(picked)
                hex.text = colorToHex(picked)
                onPick(picked)
            }
        }
        return row
    }

    private fun showColorSheet(title: String, initial: Int, onPicked: (Int) -> Unit) {
        val dialog = BottomSheetDialog(activity, R.style.Theme_EmptyKeyboard_BottomSheet)
        val sheetRoot = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        sheetRoot.addView(View(activity).apply {
            background = rounded(R.color.app_card_stroke, dp(2).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        })
        sheetRoot.addView(TextView(activity).apply {
            text = title
            textSize = 18f
            setTextColor(appColor(R.color.app_text_primary))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        })

        val hsv = floatArrayOf(0f, 0f, 1f)
        Color.colorToHSV(initial, hsv)
        val current = intArrayOf(initial)
        var syncing = false

        val palette = HsvPaletteView(activity).apply {
            hue = hsv[0]
            saturation = hsv[1]
        }
        sheetRoot.addView(FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(190)
            ).apply { topMargin = dp(12) }
            addView(palette, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        })

        val brightnessRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        brightnessRow.addView(TextView(activity).apply {
            text = "Яркость"
            textSize = 14f
            setTextColor(appColor(R.color.app_text_secondary))
            layoutParams = LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        val brightnessSeek = SeekBar(activity).apply {
            max = 100
            progress = (hsv[2] * 100).toInt().coerceIn(0, 100)
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            progressTintList = ColorStateList.valueOf(appColor(R.color.app_accent))
            thumbTintList = ColorStateList.valueOf(appColor(R.color.app_accent))
        }
        val brightnessValue = TextView(activity).apply {
            textSize = 14f
            setTextColor(appColor(R.color.app_text_primary))
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.WRAP_CONTENT)
            text = "${brightnessSeek.progress}%"
        }
        brightnessRow.addView(brightnessSeek)
        brightnessRow.addView(brightnessValue)
        sheetRoot.addView(brightnessRow)

        val hexRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        hexRow.addView(TextView(activity).apply {
            text = "HEX"
            textSize = 14f
            setTextColor(appColor(R.color.app_text_secondary))
            layoutParams = LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        val hexInput = EditText(activity).apply {
            setText(colorToHex(initial))
            setTextColor(appColor(R.color.app_text_primary))
            setHintTextColor(appColor(R.color.app_text_secondary))
            hint = "#RRGGBB"
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
            background = rounded(R.color.app_tile, dp(10).toFloat())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        hexRow.addView(hexInput)
        sheetRoot.addView(hexRow)

        val applyRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        val previewCircle = View(activity).apply {
            background = colorCircle(initial)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        applyRow.addView(previewCircle)
        applyRow.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f)
        })
        applyRow.addView(Button(activity).apply {
            text = "Готово"
            isAllCaps = false
            textSize = 14f
            setTextColor(appColor(R.color.app_on_accent))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setSingleLine(true)
            background = rounded(R.color.app_accent, dp(14).toFloat())
            backgroundTintList = null
            layoutParams = LinearLayout.LayoutParams(dp(132), dp(48))
            setOnClickListener { dialog.dismiss() }
        })
        sheetRoot.addView(applyRow)

        fun pushColor(color: Int, updateHex: Boolean, updateSeek: Boolean) {
            current[0] = color
            previewCircle.background = colorCircle(color)
            if (updateHex) {
                syncing = true
                hexInput.setText(colorToHex(color))
                hexInput.setSelection(hexInput.text?.length ?: 0)
                syncing = false
            }
            if (updateSeek) {
                syncing = true
                brightnessSeek.progress = (hsv[2] * 100).toInt().coerceIn(0, 100)
                brightnessValue.text = "${brightnessSeek.progress}%"
                syncing = false
            }
            onPicked(color)
        }

        palette.onColorChanged = { hue, saturation ->
            hsv[0] = hue
            hsv[1] = saturation
            pushColor(Color.HSVToColor(hsv), updateHex = true, updateSeek = false)
        }
        brightnessSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || syncing) return
                hsv[2] = progress / 100f
                brightnessValue.text = "$progress%"
                pushColor(Color.HSVToColor(hsv), updateHex = true, updateSeek = false)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val text = s?.toString()?.trim().orEmpty()
                val parsed = try {
                    Color.parseColor(text)
                } catch (_: Throwable) {
                    return
                }
                Color.colorToHSV(parsed, hsv)
                palette.hue = hsv[0]
                palette.saturation = hsv[1]
                palette.invalidate()
                pushColor(parsed, updateHex = false, updateSeek = true)
            }
        })

        dialog.setContentView(sheetRoot)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(appColor(R.color.app_card))
                val radius = dp(20).toFloat()
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            }
        }
        dialog.window?.setDimAmount(0.55f)
        dialog.show()
    }

    private fun showTestKeyboard() {
        val dialog = BottomSheetDialog(activity, R.style.Theme_EmptyKeyboard_BottomSheet)
        val sheetRoot = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        sheetRoot.addView(View(activity).apply {
            background = rounded(R.color.app_card_stroke, dp(2).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
        })
        sheetRoot.addView(TextView(activity).apply {
            text = "Проверка темы"
            textSize = 18f
            setTextColor(appColor(R.color.app_text_primary))
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        })
        sheetRoot.addView(TextView(activity).apply {
            text = "Нажмите на поле ниже — откроется настоящая клавиатура."
            textSize = 13f
            setTextColor(appColor(R.color.app_text_secondary))
            setPadding(0, dp(4), 0, dp(12))
        })
        val input = EditText(activity).apply {
            hint = "Попробуйте набрать текст…"
            setTextColor(appColor(R.color.app_text_primary))
            setHintTextColor(appColor(R.color.app_text_secondary))
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.TOP or Gravity.START
            background = rounded(R.color.app_tile, dp(12).toFloat())
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minLines = 3
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(120)
            )
        }
        sheetRoot.addView(input)
        sheetRoot.addView(actionButton("Готово", primary = true) { dialog.dismiss() },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { topMargin = dp(14) })

        dialog.setContentView(sheetRoot)
        dialog.setOnShowListener {
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.behavior.skipCollapsed = true
            input.requestFocus()
            input.post {
                val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        dialog.setOnDismissListener {
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(input.windowToken, 0)
        }
        // ADJUST_RESIZE deprecated с API 30: замена меняет поведение диалога
        // при показе клавиатуры, поэтому оставляем проверенный режим.
        @Suppress("DEPRECATION")
        val softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        dialog.window?.setSoftInputMode(softInputMode)
        dialog.window?.setDimAmount(0.55f)
        dialog.show()
    }

    private fun sectionTitle(text: String): TextView = TextView(activity).apply {
        this.text = text
        textSize = 15f
        setTextColor(appColor(R.color.app_text_secondary))
        setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(0, dp(18), 0, dp(4))
    }

    private fun fieldLabel(text: String): TextView = TextView(activity).apply {
        this.text = text
        textSize = 13f
        setTextColor(appColor(R.color.app_text_secondary))
        setPadding(0, dp(8), 0, dp(4))
    }

    private fun optionChips(
        options: List<Pair<String, String>>,
        selected: String,
        onSelect: (String) -> Unit
    ): ChipGroup {
        val group = ChipGroup(activity).apply {
            setSingleSelection(true)
            setSelectionRequired(true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        for ((value, label) in options) {
            group.addView(Chip(activity).apply {
                id = View.generateViewId()
                text = label
                tag = value
                isCheckable = true
                isChecked = value == selected
                isAllCaps = false
                textSize = 13f
                setEnsureMinTouchTargetSize(false)
                chipBackgroundColor = ColorStateList(
                    arrayOf(
                        intArrayOf(android.R.attr.state_checked),
                        intArrayOf()
                    ),
                    intArrayOf(appColor(R.color.app_accent), appColor(R.color.app_tile))
                )
                setTextColor(ColorStateList(
                    arrayOf(
                        intArrayOf(android.R.attr.state_checked),
                        intArrayOf()
                    ),
                    intArrayOf(appColor(R.color.app_on_accent), appColor(R.color.app_text_primary))
                ))
                chipStrokeColor = ColorStateList.valueOf(appColor(R.color.app_card_stroke))
                chipStrokeWidth = dp(1).toFloat()
                setOnClickListener {
                    if (isChecked) onSelect(value)
                }
            })
        }
        return group
    }

    private fun sliderRow(
        title: String,
        initial: Int,
        max: Int,
        formatter: (Int) -> String,
        onChange: (Int) -> Unit
    ): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(TextView(activity).apply {
            text = title
            textSize = 13f
            setTextColor(appColor(R.color.app_text_secondary))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(dp(104), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        val value = TextView(activity).apply {
            text = formatter(initial)
            textSize = 13f
            setTextColor(appColor(R.color.app_text_primary))
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val seek = SeekBar(activity).apply {
            this.max = max
            progress = initial.coerceIn(0, max)
            progressTintList = ColorStateList.valueOf(appColor(R.color.app_accent))
            thumbTintList = ColorStateList.valueOf(appColor(R.color.app_accent))
            progressBackgroundTintList = ColorStateList.valueOf(appColor(R.color.app_card_stroke))
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    value.text = formatter(progress)
                    onChange(progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        row.addView(seek)
        row.addView(value)
        return row
    }

    private fun switchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(TextView(activity).apply {
            text = title
            textSize = 14f
            setTextColor(appColor(R.color.app_text_primary))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(MaterialSwitch(activity).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        })
        return row
    }

    private fun actionButton(
        text: String,
        primary: Boolean = false,
        danger: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(activity).apply {
        this.text = text
        isAllCaps = false
        textSize = 13f
        minWidth = 0
        minHeight = 0
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(8), dp(10), dp(8), dp(10))
        setTextColor(
            appColor(
                when {
                    primary -> R.color.app_on_accent
                    danger -> R.color.app_danger_text
                    else -> R.color.app_text_primary
                }
            )
        )
        setTypeface(
            Typeface.DEFAULT,
            if (primary) Typeface.BOLD else Typeface.NORMAL
        )
        background = when {
            primary -> rounded(R.color.app_accent, dp(14).toFloat())
            danger -> rounded(R.color.app_danger, dp(14).toFloat())
            else -> rounded(R.color.app_tile, dp(14).toFloat())
        }
        backgroundTintList = null
        setOnClickListener { onClick() }
    }

    private fun secondaryButton(text: String, onClick: () -> Unit): Button =
        actionButton(text, onClick = onClick).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { topMargin = dp(10) }
        }

    private fun updateBackgroundColor(
        theme: KeyboardTheme,
        index: Int,
        color: Int
    ): KeyboardTheme {
        val colors = theme.background.colors.toMutableList()
        if (colors.isEmpty()) colors.add(theme.colors.background)
        while (colors.size <= index) colors.add(colors.last())
        colors[index] = color
        return if (index == 0) {
            theme.copy(
                colors = theme.colors.copy(background = color),
                background = theme.background.copy(colors = colors)
            )
        } else {
            theme.copy(background = theme.background.copy(colors = colors))
        }
    }

    private fun keyDrawable(theme: KeyboardTheme, fill: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = when (theme.key.shape) {
                "circle" -> GradientDrawable.OVAL
                else -> GradientDrawable.RECTANGLE
            }
            cornerRadius = when (theme.key.shape) {
                "circle" -> dp(40).toFloat()
                "square" -> dp(3).toFloat()
                "tombstone" -> dp(18).toFloat()
                else -> dp(theme.key.radius.toInt().coerceIn(0, 40)).toFloat()
            }
            setColor(fill)
            if (theme.key.borderWidth > 0f) {
                setStroke(
                    dp(theme.key.borderWidth.toInt().coerceIn(1, 8)),
                    theme.colors.border
                )
            }
        }

    private fun gradientDrawable(theme: KeyboardTheme): GradientDrawable {
        val colors = theme.background.colors
            .ifEmpty { listOf(theme.colors.background) }
            .toIntArray()
        return GradientDrawable(gradientOrientation(theme.background.angle), colors)
    }

    private fun gradientOrientation(angle: Int): GradientDrawable.Orientation {
        val normalized = ((angle % 360) + 360) % 360
        return when (normalized) {
            in 0..44 -> GradientDrawable.Orientation.LEFT_RIGHT
            in 45..89 -> GradientDrawable.Orientation.BL_TR
            in 90..134 -> GradientDrawable.Orientation.BOTTOM_TOP
            in 135..179 -> GradientDrawable.Orientation.BR_TL
            in 180..224 -> GradientDrawable.Orientation.RIGHT_LEFT
            in 225..269 -> GradientDrawable.Orientation.TR_BL
            in 270..314 -> GradientDrawable.Orientation.TOP_BOTTOM
            else -> GradientDrawable.Orientation.TL_BR
        }
    }

    private fun typefaceFor(family: String, weight: Int): Typeface {
        val style = if (weight >= 600) Typeface.BOLD else Typeface.NORMAL
        return when (family) {
            "mono" -> Typeface.create(Typeface.MONOSPACE, style)
            "serif" -> Typeface.create(Typeface.SERIF, style)
            "medium" -> Typeface.create("sans-serif-medium", style)
            "rounded" -> Typeface.create("sans-serif", style)
            else -> Typeface.create(Typeface.DEFAULT, style)
        }
    }

    private fun colorCircle(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(dp(1), appColor(R.color.app_card_stroke))
    }

    private fun colorToHex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    private fun selectableForeground(): Drawable? = try {
        val attributes = activity.obtainStyledAttributes(
            intArrayOf(android.R.attr.selectableItemBackground)
        )
        val drawable = attributes.getDrawable(0)
        attributes.recycle()
        drawable
    } catch (_: Throwable) {
        null
    }

    private fun appColor(colorRes: Int): Int = ContextCompat.getColor(activity, colorRes)

    private fun rounded(colorRes: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(appColor(colorRes))
            cornerRadius = radius
        }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        activity.resources.displayMetrics
    ).toInt()

    companion object {
        private const val FAVORITES_PREFS = "keyboard_theme_favorites"
        private const val FAVORITES_KEY = "ids"
        private const val WALLPAPER_THEME_PREFIX = "wallpaper_theme_"

        private val CATEGORY_ORDER = listOf(
            "Тёмные",
            "Светлые",
            "Неон",
            "Природа",
            "Премиум",
            "Игровые",
            "Минимализм",
            "Тёплые"
        )

        private val COLOR_ITEMS = listOf(
            ColorItem(
                "Фон клавиатуры",
                { it.colors.background },
                { theme, color -> theme.copy(colors = theme.colors.copy(background = color)) }
            ),
            ColorItem(
                "Клавиши букв",
                { it.colors.keyFill },
                { theme, color -> theme.copy(colors = theme.colors.copy(keyFill = color)) }
            ),
            ColorItem(
                "Клавиши цифр",
                { it.colors.digitFill },
                { theme, color -> theme.copy(colors = theme.colors.copy(digitFill = color)) }
            ),
            ColorItem(
                "Служебные клавиши",
                { it.colors.specialFill },
                { theme, color -> theme.copy(colors = theme.colors.copy(specialFill = color)) }
            ),
            ColorItem(
                "Нажатая клавиша",
                { it.colors.keyFillPressed },
                { theme, color -> theme.copy(colors = theme.colors.copy(keyFillPressed = color)) }
            ),
            ColorItem(
                "Акцент",
                { it.colors.accent },
                { theme, color -> theme.copy(colors = theme.colors.copy(accent = color)) }
            ),
            ColorItem(
                "Текст букв",
                { it.colors.text },
                { theme, color -> theme.copy(colors = theme.colors.copy(text = color)) }
            ),
            ColorItem(
                "Текст служебных",
                { it.colors.specialText },
                { theme, color -> theme.copy(colors = theme.colors.copy(specialText = color)) }
            ),
            ColorItem(
                "Строка подсказок",
                { it.colors.suggestionBar },
                { theme, color -> theme.copy(colors = theme.colors.copy(suggestionBar = color)) }
            ),
            ColorItem(
                "Текст подсказок",
                { it.colors.suggestionText },
                { theme, color -> theme.copy(colors = theme.colors.copy(suggestionText = color)) }
            ),
            ColorItem(
                "Цвет подсказок",
                { it.colors.hint },
                { theme, color -> theme.copy(colors = theme.colors.copy(hint = color)) }
            ),
            ColorItem(
                "Обводка",
                { it.colors.border },
                { theme, color -> theme.copy(colors = theme.colors.copy(border = color)) }
            )
        )

        private val SHAPE_OPTIONS = listOf(
            "rounded" to "Скруглённые",
            "circle" to "Круглые",
            "square" to "Квадратные",
            "tombstone" to "Надгробия",
            "hexagon" to "Шестиугольные"
        )

        private val FONT_OPTIONS = listOf(
            "system" to "Системный",
            "medium" to "Средний",
            "mono" to "Моно",
            "rounded" to "Округлый",
            "serif" to "С засечками",
            "custom" to "Свой"
        )

        private val CAPS_OPTIONS = listOf(
            "shift" to "Shift",
            "upper" to "ЗАГЛАВНЫЕ",
            "lower" to "строчные"
        )

        private val PRESS_OPTIONS = listOf(
            "none" to "Нет",
            "glow" to "Свечение",
            "ripple" to "Волна",
            "sparks" to "Искры"
        )

        private val BACKGROUND_OPTIONS = listOf(
            "solid" to "Сплошной",
            "gradient" to "Градиент",
            "image" to "Картинка"
        )
    }
}
