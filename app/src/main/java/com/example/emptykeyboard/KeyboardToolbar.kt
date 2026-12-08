package com.example.emptykeyboard

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Верхняя панель клавиатуры.
 *
 * Панель стоит отдельным рядом над строкой подсказок: в ней буфер обмена,
 * перевод, голосовой ввод, ответ на сообщение и стирание. Подсказки после
 * этого занимают всю ширину экрана — как в Яндекс, Microsoft и Google
 * клавиатурах.
 *
 * Стрелка слева прячет панель: остаются одни подсказки, а клавиши получают
 * больше места. Панель возвращается той же стрелкой — она переезжает в строку
 * подсказок и там показывает направление вниз.
 */
internal class KeyboardToolbar(private val service: EmptyKeyboardService) {

    companion object {
        /** Высота ряда панели, dp. */
        const val ROW_HEIGHT_DP = 40

        /** Высота компактного ряда панели/подсказок в ландшафте, dp. */
        const val LANDSCAPE_ROW_HEIGHT_DP = 22

        /** Размер кнопки панели, dp. */
        const val BUTTON_SIZE_DP = 38

        /** Размер значка в кнопке, dp. */
        const val ICON_SIZE_DP = 22
    }

    /**
     * Ряд панели одной страницы.
     *
     * Ряд и стрелка хранятся вместе: стрелка живёт то в ряду панели, то в
     * строке подсказок — в зависимости от того, спрятана панель или нет.
     */
    private class Entry(
        val row: LinearLayout,
        val suggestionRow: LinearLayout,
        val chevron: ImageView,
        val backspace: ImageView
    )

    private val entries = mutableListOf<Entry>()

    /** Панель спрятана: её место занимают подсказки. */
    private var collapsed = false

    /** Клавиатура перестроена: прежние ряды и кнопки больше не нужны. */
    fun reset() {
        entries.clear()
        // Состояние панели берётся из настроек: спрятанная панель остаётся
        // спрятанной и после пересборки клавиатуры.
        // В ландшафте по умолчанию сворачиваем: рядам не хватает места,
        // а все кнопки остаются доступны стрелкой в строке подсказок.
        val landscape = service.isLandscapeScreen()
        val hasPref = try { service.prefs.contains(PREF_TOOLBAR_COLLAPSED) } catch (_: Throwable) { false }
        collapsed = if (landscape && !hasPref) true else service.toolbarCollapsed
    }

    /** Высота ряда панели: в ландшафте компактнее, чтобы оставить место рядам. */
    private fun rowHeightDp(): Int =
        if (service.isLandscapeScreen()) LANDSCAPE_ROW_HEIGHT_DP else ROW_HEIGHT_DP

    /**
     * Строит ряд панели для страницы.
     *
     * Слева стрелка: она прячет панель. Рядом буфер обмена. Справа — перевод,
     * голос, ответ и стирание: стирание стоит в правом верхнем углу, как в
     * Яндекс и Google клавиатурах.
     *
     * @param container контейнер подсказок: в нём открываются панели.
     * @param suggestions сами подсказки: панели их прячут.
     * @param suggestionRow ряд подсказок: в него переезжает стрелка, когда
     *        панель спрятана.
     */
    fun buildRow(
        container: FrameLayout,
        suggestions: View,
        suggestionRow: LinearLayout
    ): LinearLayout {
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setMotionEventSplittingEnabled(true)
            // Ряд прозрачный: фон клавиатуры виден целиком, капсулы лежат поверх.
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                service.dp(rowHeightDp())
            )
        }

        val chevron = createChevronButton()
        row.addView(chevron)

        val clipboard = createClipboardButton()
        service.clipboardButtons.add(clipboard)
        row.addView(clipboard)

        val emoji = createIconButton(
            R.drawable.ic_emoji,
            service.getString(R.string.emoji_button)
        ) { service.styler.emojiIconTint(false) }
        row.addView(emoji)

        // Пустое место между кнопками: слева буфер/эмодзи, справа остальное.
        row.addView(
            View(service).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            }
        )

        val translate = createIconButton(
            R.drawable.ic_translate,
            service.getString(R.string.translation_button)
        ) { service.styler.translationIconTint(false) }
        val mic = createIconButton(
            R.drawable.ic_mic,
            service.getString(R.string.voice_button)
        ) { service.styler.voiceIconTint(false) }
        val reply = createIconButton(
            R.drawable.ic_reply,
            service.getString(R.string.reply_button)
        ) { service.styler.replyIconTint(false) }
        val backspace = createBackspaceButton()

        row.addView(translate)
        row.addView(mic)
        row.addView(reply)
        row.addView(backspace)

        // Панели открываются на месте подсказок: буфер, эмодзи, перевод, голос, ответ.
        service.clipboardPanel.attach(clipboard, container, suggestions)
        service.emojiPanel.attach(emoji, container, suggestions)
        service.translationPanel.attach(translate, container, suggestions)
        service.voiceInput.attach(mic, container, suggestions)
        service.replyPanel.attach(reply, container, suggestions)

        entries.add(Entry(row, suggestionRow, chevron, backspace))
        applyCollapsedState()
        return row
    }

    /**
     * Прячет панель или показывает её обратно.
     *
     * Состояние запоминается в настройках: панель остаётся спрятанной до
     * следующего показа клавиатуры.
     */
    fun toggleCollapsed() {
        collapsed = !collapsed
        service.toolbarCollapsed = collapsed
        try {
            service.prefs.edit().putBoolean(PREF_TOOLBAR_COLLAPSED, collapsed).apply()
        } catch (t: Throwable) {
            Diag.e("KB", "toolbar state save failed", t)
        }
        applyCollapsedState()
    }

    /** Применяет состояние панели к рядам: спрятана или на месте. */
    private fun applyCollapsedState() {
        for (entry in entries) {
            if (collapsed) {
                entry.row.visibility = View.GONE
                moveChevron(entry, entry.suggestionRow, 0)
            } else {
                entry.row.visibility = View.VISIBLE
                moveChevron(entry, entry.row, 0)
            }
            updateChevron(entry.chevron)
        }
        val root = service.keyboardRoot
        root?.minimumHeight = 0
        root?.requestLayout()
        // Скрытие/показ панели меняет общую высоту клавиатуры: окно надо
        // пересчитать, иначе ряды уедут вверх и снизу останется пустота.
        service.requestKeyboardWindowResize()
        root?.post {
            service.requestKeyboardWindowResize()
            root.postDelayed({ service.requestKeyboardWindowResize() }, 80)
        }
    }

    /**
     * Перевозит стрелку в другой ряд.
     *
     * Стрелка одна и та же кнопка: меняется только ряд, в котором она
     * лежит, — так положение кнопки не зависит от перестроения клавиатуры.
     */
    private fun moveChevron(entry: Entry, target: LinearLayout, index: Int) {
        val parent = entry.chevron.parent
        if (parent === target) return
        (parent as? ViewGroup)?.removeView(entry.chevron)
        target.addView(entry.chevron, index)
        entry.chevron.layoutParams = LinearLayout.LayoutParams(
            service.dp(BUTTON_SIZE_DP),
            service.dp(rowHeightDp())
        )
    }

    /** Значок стрелки: вверх — панель спрятать, вниз — показать. */
    private fun updateChevron(chevron: ImageView) {
        val icon = try {
            service.getDrawable(
                if (collapsed) R.drawable.ic_chevron_down else R.drawable.ic_chevron_up
            )?.mutate()
        } catch (t: Throwable) {
            Diag.e("KB", "chevron icon load failed", t)
            null
        }
        icon?.setTint(service.styler.toolbarIconTint())
        chevron.setImageDrawable(icon)
    }

    /** Кнопка буфера обмена: открывает панель последних копирований. */
    private fun createClipboardButton(): ImageView = ImageView(service).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = service.getString(R.string.clipboard_panel_title)
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            service.dp(BUTTON_SIZE_DP),
            service.dp(rowHeightDp())
        )
        background = service.styler.makeSuggestionBackground(false)
        backgroundTintList = null
        val icon = try {
            service.getDrawable(R.drawable.ic_clipboard)?.mutate()
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard icon load failed", t)
            null
        }
        icon?.setTint(service.styler.clipboardIconTint(false))
        setImageDrawable(icon)
        isClickable = true
    }

    /** Кнопка-значок панели: перевод, голос или ответ. */
    private fun createIconButton(
        iconRes: Int,
        description: String,
        tint: () -> Int
    ): ImageView = ImageView(service).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = description
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            service.dp(BUTTON_SIZE_DP),
            service.dp(rowHeightDp())
        )
        background = service.styler.makeSuggestionBackground(false)
        backgroundTintList = null
        val icon = try {
            service.getDrawable(iconRes)?.mutate()
        } catch (t: Throwable) {
            Diag.e("KB", "toolbar icon load failed", t)
            null
        }
        icon?.setTint(tint())
        setImageDrawable(icon)
        isClickable = true
    }

    /**
     * Кнопка стирания в верхнем углу.
     *
     * Работает как клавиша Backspace: нажатие стирает символ, удержание
     * стирает подряд.
     */
    private fun createBackspaceButton(): ImageView = ImageView(service).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = service.getString(R.string.toolbar_backspace)
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            service.dp(BUTTON_SIZE_DP),
            service.dp(rowHeightDp())
        )
        background = service.styler.makeSuggestionBackground(false)
        backgroundTintList = null
        val icon = try {
            service.getDrawable(R.drawable.ic_backspace)?.mutate()
        } catch (t: Throwable) {
            Diag.e("KB", "backspace icon load failed", t)
            null
        }
        icon?.setTint(service.styler.toolbarIconTint())
        setImageDrawable(icon)
        isClickable = true
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> service.inputActions.startBackspace()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    service.inputActions.stopBackspace()
            }
            true
        }
    }

    /** Стрелка: прячет панель или показывает её обратно. */
    private fun createChevronButton(): ImageView = ImageView(service).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        contentDescription = service.getString(
            if (collapsed) R.string.toolbar_show else R.string.toolbar_hide
        )
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            service.dp(BUTTON_SIZE_DP),
            service.dp(rowHeightDp())
        )
        isClickable = true
        setOnClickListener {
            try {
                toggleCollapsed()
            } catch (t: Throwable) {
                Diag.e("KB", "toolbar toggle failed", t)
            }
        }
    }

    /** Тема сменилась: значки панели перекрашиваются. */
    fun applyTheme() {
        try {
            for (entry in entries) {
                entry.backspace.setImageTintList(
                    ColorStateList.valueOf(service.styler.toolbarIconTint())
                )
                entry.backspace.background = service.styler.makeSuggestionBackground(false)
                updateChevron(entry.chevron)
                entry.chevron.background = service.styler.makeSuggestionBackground(false)
            }
        } catch (t: Throwable) {
            Diag.e("KB", "toolbar theme failed", t)
        }
    }
}

/**
 * Строка подсказок страницы: ряд, контейнер для панелей и сами подсказки.
 *
 * Контейнер нужен панелям: буфер, перевод, голос и ответ открываются поверх
 * подсказок, а сами подсказки на это время убираются.
 */
internal class SuggestionRowParts(
    val row: LinearLayout,
    val content: FrameLayout,
    val suggestions: LinearLayout
)
