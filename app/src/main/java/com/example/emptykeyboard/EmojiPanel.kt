package com.example.emptykeyboard

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Панель эмодзи на клавиатуре.
 *
 * Кнопка открывает сетку эмодзи поверх строки подсказок. Тап по эмодзи
 * вставляет его в поле и оставляет панель открытой. В паролях и других
 * чувствительных полях панель не работает.
 */
internal class EmojiPanel(private val service: EmptyKeyboardService) {

    companion object {
        /** Число колонок в сетке. */
        const val COLUMNS = 8

        /** Высота строки сетки, dp. */
        const val ROW_HEIGHT_DP = 38

        /** Максимальная высота панели, dp: дальше список прокручивается. */
        const val MAX_PANEL_HEIGHT_DP = 152

        /** Размер эмодзи в кнопке, sp. */
        const val EMOJI_TEXT_SP = 24f
    }

    /** Панель одной строки подсказок: своя кнопка, контейнер и содержимое. */
    private class PanelEntry(
        val button: View,
        val container: FrameLayout,
        val suggestions: View,
        val root: LinearLayout
    )

    private val entries = mutableListOf<PanelEntry>()

    /**
     * Привязывает кнопку эмодзи к строке подсказок и строит панель.
     */
    fun attach(button: View, container: FrameLayout, suggestions: View) {
        try {
            val root = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            }

            root.addView(buildHeader())

            val content = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            for (category in EmojiCatalog.CATEGORIES) {
                content.addView(buildCategoryTitle(category.title))
                content.addView(buildGrid(category.emojis))
            }

            val scroll = ScrollView(service).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(content)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    service.dp(MAX_PANEL_HEIGHT_DP)
                )
            }
            root.addView(scroll)
            container.addView(root)

            val entry = PanelEntry(button, container, suggestions, root)
            entries.add(entry)
            button.setOnClickListener {
                try {
                    toggle()
                } catch (t: Throwable) {
                    Diag.e("KB", "emoji panel toggle failed", t)
                }
            }
            updateAvailability()
        } catch (t: Throwable) {
            Diag.e("KB", "emoji panel attach failed", t)
        }
    }

    /** Забывает панели: клавиатура перестроена, контейнеры прежние. */
    fun reset() {
        entries.clear()
    }

    /** Открыта ли хоть одна панель. */
    fun isAnyOpen(): Boolean {
        for (entry in entries) {
            if (entry.root.visibility == View.VISIBLE) return true
        }
        return false
    }

    /** Закрывает все открытые панели. */
    fun closeAll() {
        val wasOpen = isAnyOpen()
        for (entry in entries) {
            hide(entry)
        }
        applyTheme()
        if (wasOpen) service.requestKeyboardWindowResize()
    }

    /** Доступность кнопки: в поле пароля кнопка неактивна. */
    fun updateAvailability() {
        val sensitive = service.isSensitiveInput()
        for (entry in entries) {
            entry.button.isEnabled = !sensitive
            entry.button.alpha = if (sensitive) 0.35f else 1f
            entry.button.contentDescription = service.getString(R.string.emoji_button)
            if (sensitive && entry.root.visibility == View.VISIBLE) {
                hide(entry)
            }
        }
        if (sensitive) applyTheme()
    }

    /** Применяет тему к панели и кнопкам. */
    fun applyTheme() {
        try {
            for (entry in entries) {
                val open = entry.root.visibility == View.VISIBLE
                entry.root.setBackgroundColor(service.keyboardTheme.suggestionBarColor)
                entry.button.background = service.styler.makeSuggestionBackground(open)
                (entry.button as? android.widget.ImageView)?.setImageTintList(
                    android.content.res.ColorStateList.valueOf(service.styler.emojiIconTint(open))
                )
                applyThemeToChildren(entry.root)
            }
        } catch (t: Throwable) {
            Diag.e("KB", "emoji panel theme failed", t)
        }
    }

    /** Открывает панель или закрывает её обратно. */
    private fun toggle() {
        if (isAnyOpen()) {
            closeAll()
            return
        }
        open()
    }

    /** Открывает панель с эмодзи. */
    private fun open() {
        if (service.isSensitiveInput()) {
            showToast(service.getString(R.string.emoji_password_blocked))
            return
        }
        service.voiceInput.stop()
        service.clipboardPanel.closeAll()
        service.translationPanel.closeAll()
        service.replyPanel.closeAll()
        service.snippetPanel.hide()
        for (entry in entries) {
            entry.root.visibility = View.VISIBLE
            entry.suggestions.visibility = View.GONE
        }
        applyTheme()
        service.requestKeyboardWindowResize()
    }

    private fun hide(entry: PanelEntry) {
        entry.root.visibility = View.GONE
        if (!service.clipboardPanel.isAnyOpen() &&
            !service.translationPanel.isAnyOpen() &&
            !service.replyPanel.isAnyOpen() &&
            !service.voiceInput.isVisiblePanel()
        ) {
            entry.suggestions.visibility = View.VISIBLE
        }
    }

    /** Шапка панели. */
    private fun buildHeader(): LinearLayout {
        val title = TextView(service).apply {
            text = service.getString(R.string.emoji_panel_title)
            setTextColor(service.styler.rowTextColor())
            textSize = 13f
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        return LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(service.dp(10), service.dp(4), service.dp(10), service.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(title)
        }
    }

    /** Подпись категории. */
    private fun buildCategoryTitle(title: String): TextView = TextView(service).apply {
        text = title
        setTextColor(service.keyboardTheme.hintColor)
        textSize = 11f
        setPadding(service.dp(8), service.dp(4), service.dp(8), service.dp(2))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    /** Сетка эмодзи фиксированной ширины: 8 колонок. */
    private fun buildGrid(emojis: List<String>): LinearLayout {
        val grid = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        var index = 0
        while (index < emojis.size) {
            val row = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    service.dp(ROW_HEIGHT_DP)
                )
            }
            for (col in 0 until COLUMNS) {
                val emoji = emojis.getOrNull(index + col)
                row.addView(createEmojiCell(emoji))
            }
            grid.addView(row)
            index += COLUMNS
        }
        return grid
    }

    /** Ячейка сетки: эмодзи или пустое место для выравнивания. */
    private fun createEmojiCell(emoji: String?): TextView = TextView(service).apply {
        text = emoji.orEmpty()
        textSize = EMOJI_TEXT_SP
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        contentDescription = emoji
        isClickable = !emoji.isNullOrEmpty()
        isFocusable = !emoji.isNullOrEmpty()
        minWidth = 0
        minHeight = 0
        setPadding(0, 0, 0, 0)
        background = service.styler.makeSuggestionBackground(false)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        if (!emoji.isNullOrEmpty()) {
            tag = "emoji"
            setOnClickListener {
                try {
                    service.inputActions.insertEmoji(emoji)
                } catch (t: Throwable) {
                    Diag.e("KB", "emoji insert failed", t)
                }
            }
        } else {
            // Пустая ячейка не ловит нажатия и не выглядит кнопкой.
            background = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    /** Перекрашивает подписи и заголовки после смены темы. */
    private fun applyThemeToChildren(root: LinearLayout) {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            when (child) {
                is LinearLayout -> applyThemeToChildren(child)
                is TextView -> {
                    // Эмодзи-кнопки имеют contentDescription = сам эмодзи.
                    val isEmoji = child.contentDescription?.toString()?.isNotEmpty() == true &&
                        child.text?.toString() == child.contentDescription?.toString()
                    if (isEmoji) {
                        child.background = service.styler.makeSuggestionBackground(false)
                        child.setTextColor(Color.WHITE)
                    } else {
                        child.setTextColor(service.styler.rowTextColor())
                    }
                }
            }
        }
    }

    private fun showToast(text: String) {
        try {
            android.widget.Toast.makeText(service, text, android.widget.Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("KB", "emoji toast failed", t)
        }
    }
}
