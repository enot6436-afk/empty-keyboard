package com.example.emptykeyboard

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Панель перевода на клавиатуре.
 *
 * Кнопка перевода открывает список языков, модели которых уже скачаны.
 * Выбранный язык переводит либо выделенный фрагмент, либо всё содержимое поля
 * и заменяет его переводом. После перевода показывается кнопка «Отменить».
 *
 * Перевод запускается только нажатием: автоматически он не срабатывает никогда,
 * а в полях паролей не работает вовсе.
 */
internal class TranslationPanel(private val service: EmptyKeyboardService) {

    companion object {
        /** Высота строки элемента списка в dp. */
        const val ITEM_HEIGHT_DP = 34

        /** Максимальная высота списка в dp: список прокручивается. */
        const val MAX_LIST_HEIGHT_DP = 136

        /** Высота строки кнопок в dp. */
        const val HEADER_HEIGHT_DP = 34
    }

    /** Что показывает панель: список языков, перевод или отмена перевода. */
    private enum class Mode { LIST, WORKING, UNDO }

    /** Панель одной строки подсказок: своя кнопка, контейнер и содержимое. */
    private class PanelEntry(
        val button: View,
        val container: FrameLayout,
        val suggestions: View,
        val root: LinearLayout,
        val listBox: LinearLayout,
        val itemsContainer: LinearLayout,
        val undoBox: LinearLayout,
        val undoLabel: TextView,
        val undoButton: Button
    )

    private val entries = mutableListOf<PanelEntry>()

    private var mode = Mode.LIST

    /** Название языка, на который перевели: показывается рядом с «Отменить». */
    private var undoTitle = ""

    /**
     * Привязывает кнопку перевода к строке подсказок и строит панель.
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

            val listBox = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            listBox.addView(buildHeader())
            val scroll = ScrollView(service).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    service.dp(ITEM_HEIGHT_DP)
                )
            }
            val itemsContainer = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            scroll.addView(itemsContainer)
            listBox.addView(scroll)
            root.addView(listBox)

            val undoLabel = TextView(service).apply {
                text = service.getString(R.string.translation_undo_label)
                setTextColor(service.styler.rowTextColor())
                textSize = 13f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    marginEnd = service.dp(8)
                }
            }
            val undoButton = Button(service).apply {
                text = service.getString(R.string.translation_undo)
                isAllCaps = false
                textSize = 12f
                minWidth = 0
                minHeight = 0
                setPadding(service.dp(12), 0, service.dp(12), 0)
                setTextColor(service.styler.accentTextColor())
                background = service.styler.makeTranslationUndoBackground()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    service.dp(28)
                )
                setOnClickListener { undo() }
            }
            val undoBox = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = View.GONE
                setPadding(service.dp(10), 0, service.dp(10), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    service.dp(HEADER_HEIGHT_DP)
                )
                addView(undoLabel)
                addView(undoButton)
            }
            root.addView(undoBox)

            container.addView(root)

            val entry = PanelEntry(
                button, container, suggestions, root, listBox,
                itemsContainer, undoBox, undoLabel, undoButton
            )
            entries.add(entry)
            button.setOnClickListener {
                try {
                    toggle()
                } catch (t: Throwable) {
                    Diag.e("KB", "translation panel toggle failed", t)
                }
            }
            applyMode(entry)
            updateAvailability()
        } catch (t: Throwable) {
            Diag.e("KB", "translation panel attach failed", t)
        }
    }

    /** Забывает панели: клавиатура перестроена, контейнеры прежние. */
    fun reset() {
        entries.clear()
        mode = Mode.LIST
        undoTitle = ""
    }

    /** Открыта ли панель у этой кнопки. */
    fun isOpen(button: View): Boolean {
        for (entry in entries) {
            if (entry.button === button) return entry.root.visibility == View.VISIBLE
        }
        return false
    }

    /** Открыта ли хоть одна панель. */
    fun isAnyOpen(): Boolean {
        for (entry in entries) {
            if (entry.root.visibility == View.VISIBLE) return true
        }
        return false
    }

    /** Закрывает все открытые панели: например, перед записью голоса. */
    fun closeAll() {
        val wasOpen = isAnyOpen()
        mode = Mode.LIST
        for (entry in entries) {
            hide(entry)
        }
        // Кнопка перекрашивается: закрытая панель не должна оставаться
        // акцентной, как открытая.
        applyTheme()
        // Панель меняет высоту строки подсказок: без пересчёта окно остаётся
        // высотой с открытую панель, и снизу появляется пустая полоса.
        if (wasOpen) service.requestKeyboardWindowResize()
    }

    /**
     * Поле изменилось: если перевод уже отменить нельзя, панель возвращается
     * к списку языков.
     */
    fun updateUndoState() {
        if (mode != Mode.UNDO) return
        if (service.inputActions.hasTranslationUndo()) return
        mode = Mode.LIST
        for (entry in entries) {
            applyMode(entry)
        }
        service.requestKeyboardWindowResize()
    }

    /**
     * Доступность кнопки перевода: в поле пароля кнопка неактивна.
     */
    fun updateAvailability() {
        val sensitive = service.isSensitiveInput()
        for (entry in entries) {
            entry.button.isEnabled = !sensitive
            entry.button.alpha = if (sensitive) 0.35f else 1f
        }
        applyTheme()
    }

    /** Перекрашивает кнопку и панель под текущую тему. */
    fun applyTheme() {
        try {
            for (entry in entries) {
                val open = entry.root.visibility == View.VISIBLE
                entry.button.background = service.styler.makeSuggestionBackground(open)
                (entry.button as? android.widget.ImageView)?.setImageTintList(
                    android.content.res.ColorStateList.valueOf(
                        service.styler.translationIconTint(open)
                    )
                )
                entry.undoLabel.setTextColor(service.styler.rowTextColor())
                entry.undoButton.setTextColor(service.styler.accentTextColor())
                entry.undoButton.background = service.styler.makeTranslationUndoBackground()
            }
        } catch (t: Throwable) {
            Diag.e("KB", "translation panel theme failed", t)
        }
    }

    /** Показывает панель со списком языков или прячет её. */
    private fun toggle() {
        if (isAnyOpen()) {
            closeAll()
            return
        }
        openList()
    }

    /** Открывает панель со списком языков, доступных для перевода. */
    private fun openList() {
        // В полях паролей панель перевода не открывается: защищает метод,
        // а не только отключённая кнопка.
        if (service.isSensitiveInput()) {
            showToast(service.getString(R.string.translation_password_blocked))
            return
        }
        // Панель буфера обмена и перевод несовместимы: буфер закрываем.
        service.clipboardPanel.closeAll()
        // Панель ответа и перевод несовместимы: ответ закрываем.
        service.replyPanel.closeAll()
        // Панель эмодзи и перевод несовместимы: эмодзи закрываем.
        service.emojiPanel.closeAll()
        // Кнопка сниппета тоже уступает строку подсказок.
        service.snippetPanel.hide()
        mode = Mode.LIST
        for (entry in entries) {
            fillLanguages(entry)
            entry.root.visibility = View.VISIBLE
            entry.suggestions.visibility = View.GONE
            applyMode(entry)
        }
        applyTheme()
        // Список языков выше строки подсказок: просим окно подстроиться,
        // иначе панель выталкивает нижние ряды клавиш за край экрана.
        service.requestKeyboardWindowResize()
    }

    private fun hide(entry: PanelEntry) {
        entry.root.visibility = View.GONE
        if (!service.clipboardPanel.isAnyOpen() &&
            !service.replyPanel.isAnyOpen() &&
            !service.emojiPanel.isAnyOpen() &&
            !service.voiceInput.isVisiblePanel()
        ) {
            entry.suggestions.visibility = View.VISIBLE
        }
    }

    /** Показывает панель со списком языков, кнопка «Скачать» и подсказка. */
    private fun fillLanguages(entry: PanelEntry) {
        entry.itemsContainer.removeAllViews()
        val downloaded = TranslationLanguages.WITH_OWN_MODEL.filter {
            TranslationModels.isDownloaded(service, it.code)
        }
        if (downloaded.isEmpty()) {
            entry.itemsContainer.addView(createEmptyLabel())
            entry.itemsContainer.addView(createOpenAppButton())
            return
        }
        // Английский отдельной модели не имеет: он входит в модель любого
        // скачанного языка, поэтому в списке он есть всегда.
        val english = TranslationLanguages.byCode(TranslationLanguages.ENGLISH)
        if (english != null) {
            entry.itemsContainer.addView(createLanguageButton(english))
        }
        for (language in downloaded) {
            entry.itemsContainer.addView(createLanguageButton(language))
        }
    }

    private fun createEmptyLabel(): TextView = TextView(service).apply {
        text = service.getString(R.string.translation_no_models)
        setTextColor(service.keyboardTheme.serviceTextColor)
        textSize = 12f
        gravity = Gravity.CENTER_VERTICAL
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            service.dp(ITEM_HEIGHT_DP)
        )
    }

    /** Кнопка открытия экрана «Языки перевода» в приложении. */
    private fun createOpenAppButton(): Button = Button(service).apply {
        text = service.getString(R.string.translation_open_languages)
        isAllCaps = false
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        textSize = 13f
        minWidth = 0
        minHeight = 0
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            service.dp(ITEM_HEIGHT_DP)
        )
        background = service.styler.makeClipboardItemBackground(true)
        setTextColor(service.styler.accentTextColor())
        setOnClickListener { openLanguagesScreen() }
    }

    private fun createLanguageButton(language: TranslationLanguage): Button = Button(service).apply {
        text = language.title
        isAllCaps = false
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        textSize = 13f
        minWidth = 0
        minHeight = 0
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            service.dp(ITEM_HEIGHT_DP)
        )
        background = service.styler.makeTranslationItemBackground()
        setTextColor(service.styler.listItemTextColor())
        setOnClickListener { translateTo(language) }
    }

    private fun buildHeader(): LinearLayout {
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                service.dp(HEADER_HEIGHT_DP)
            )
        }
        val title = TextView(service).apply {
            text = service.getString(R.string.translation_panel_title)
            setTextColor(service.styler.rowTextColor())
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        header.addView(title)
        return header
    }

    /** Переводит текст поля на выбранный язык. */
    private fun translateTo(language: TranslationLanguage) {
        // В полях паролей перевод не работает.
        if (service.isSensitiveInput()) {
            showToast(service.getString(R.string.translation_password_blocked))
            return
        }
        val target = service.inputActions.textForTranslation()
        if (target == null || target.text.isBlank()) {
            showToast(service.getString(R.string.translation_nothing_to_translate))
            return
        }
        val source = service.translationEngine.detectSourceLanguage(target.text)
        if (source == language.code) {
            showToast(service.getString(R.string.translation_same_language))
            return
        }
        // У английского отдельной модели нет, поэтому проверка модели
        // исходного языка для него всегда проходит.
        if (!TranslationModels.isDownloaded(service, source)) {
            showToast(
                service.getString(
                    R.string.translation_source_model_missing,
                    TranslationLanguages.title(source)
                )
            )
            return
        }
        if (!TranslationModels.isDownloaded(service, language.code)) {
            showToast(
                service.getString(
                    R.string.translation_target_model_missing,
                    language.title
                )
            )
            return
        }

        mode = Mode.WORKING
        for (entry in entries) {
            applyMode(entry)
        }
        service.requestKeyboardWindowResize()
        service.translationEngine.translate(
            target.text,
            source,
            language.code,
            object : TranslationEngine.Callback {
                override fun onSuccess(text: String) {
                    service.uiHandler.post {
                        service.inputActions.applyTranslation(target.text, text, target.start, target.end)
                        showUndo(language.title)
                    }
                }

                override fun onFailure(error: Throwable) {
                    service.uiHandler.post {
                        mode = Mode.LIST
                        for (entry in entries) {
                            applyMode(entry)
                        }
                        service.requestKeyboardWindowResize()
                        showToast(
                            if (error is TranslationEngine.ModelMissingException) {
                                service.getString(
                                    R.string.translation_source_model_missing,
                                    TranslationLanguages.title(error.languageCode)
                                )
                            } else {
                                service.getString(R.string.translation_failed)
                            }
                        )
                    }
                }
            }
        )
    }

    /** Показывает кнопку «Отменить» рядом с результатом перевода. */
    private fun showUndo(languageTitle: String) {
        undoTitle = languageTitle
        mode = Mode.UNDO
        // Кнопка сниппета тоже уступает строку подсказок.
        service.snippetPanel.hide()
        for (entry in entries) {
            entry.root.visibility = View.VISIBLE
            entry.suggestions.visibility = View.GONE
            applyMode(entry)
        }
        applyTheme()
    }

    /** Возвращает исходный текст и убирает панель. */
    private fun undo() {
        val restored = service.inputActions.undoTranslation()
        closeAll()
        if (!restored) {
            showToast(service.getString(R.string.translation_undo_failed))
        }
    }

    /** Раскладывает содержимое панели по текущему режиму. */
    private fun applyMode(entry: PanelEntry) {
        when (mode) {
            Mode.LIST -> {
                entry.listBox.visibility = View.VISIBLE
                entry.undoBox.visibility = View.GONE
            }
            Mode.WORKING -> {
                entry.listBox.visibility = View.GONE
                entry.undoBox.visibility = View.VISIBLE
                entry.undoLabel.text = service.getString(R.string.translation_working)
                entry.undoButton.visibility = View.GONE
            }
            Mode.UNDO -> {
                entry.listBox.visibility = View.GONE
                entry.undoBox.visibility = View.VISIBLE
                entry.undoLabel.text = service.getString(
                    R.string.translation_undo_label,
                    undoTitle
                )
                entry.undoButton.visibility = View.VISIBLE
            }
        }
    }

    /** Открывает экран «Языки перевода» в приложении. */
    private fun openLanguagesScreen() {
        try {
            val intent = Intent(TranslationLanguages.ACTION_OPEN_LANGUAGES).apply {
                setPackage(service.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            service.startActivity(intent)
        } catch (t: Throwable) {
            Diag.e("KB", "translation languages screen open failed", t)
            showToast(service.getString(R.string.translation_open_failed))
        }
    }

    private fun showToast(message: String) {
        try {
            Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("KB", "translation toast failed", t)
        }
    }
}
