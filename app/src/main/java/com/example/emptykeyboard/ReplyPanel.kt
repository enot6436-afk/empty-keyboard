package com.example.emptykeyboard

import android.content.Intent
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * Панель ответа на сообщение.
 *
 * Кнопка справа в строке подсказок открывает панель: она берёт текст
 * сообщения — сначала выделенный в поле, потом из буфера обмена — и просит
 * у сервиса три варианта ответа: короткий, вежливый и дружеский. Нажатием
 * на вариант он вставляется в поле.
 *
 * Текст уходит на сервер только по нажатию, а перед первым запросом
 * панель спрашивает, что текст передаётся наружу. В полях паролей панель
 * не работает вовсе.
 */
internal class ReplyPanel(private val service: EmptyKeyboardService) {

    companion object {
        /** Высота строки кнопок в dp. */
        const val HEADER_HEIGHT_DP = 34

        /** Высота строки кнопки в dp. */
        const val ITEM_HEIGHT_DP = 40

        /** Сколько знаков исходного текста показывать в панели. */
        const val PREVIEW_LENGTH = 160
    }

    /** Что показывает панель. */
    private enum class Mode {
        /** API-ключа нет: его вводят в приложении. */
        NEED_KEY,

        /** Текста нет: отвечать не на что. */
        NO_TEXT,

        /** Текст есть, можно отправлять. */
        READY,

        /** Первая отправка: показываем предупреждение о передаче текста. */
        WARNING,

        /** Запрос идёт. */
        WORKING,

        /** Варианты готовы. */
        RESULT
    }

    /** Панель одной строки подсказок: своя кнопка, контейнер и содержимое. */
    private class PanelEntry(
        val button: View,
        val container: FrameLayout,
        val suggestions: View,
        val root: LinearLayout,
        val body: LinearLayout
    )

    /** Запрос идёт в фоне: сеть в главном потоке клавиатуры не работает. */
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "reply-provider").apply { isDaemon = true }
    }

    private val entries = mutableListOf<PanelEntry>()

    private var mode = Mode.NO_TEXT

    /** Текст, на который отвечают. */
    private var sourceText = ""

    /** Откуда взят текст: из выделения или из буфера. */
    private var sourceLabel = ""

    /** Готовые варианты ответа. */
    private var variants: ReplyVariants? = null

    /** Номер текущего запроса: ответы прошлых запросов игнорируются. */
    private var requestId = 0

    /**
     * Привязывает кнопку ответа к строке подсказок и строит панель.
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
            val body = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            root.addView(buildHeader())
            root.addView(body)
            container.addView(root)

            entries.add(PanelEntry(button, container, suggestions, root, body))
            button.setOnClickListener {
                try {
                    toggle()
                } catch (t: Throwable) {
                    Diag.e("KB", "reply panel toggle failed", t)
                }
            }
            updateAvailability()
        } catch (t: Throwable) {
            Diag.e("KB", "reply panel attach failed", t)
        }
    }

    /** Забывает панели: клавиатура перестроена, контейнеры прежние. */
    fun reset() {
        entries.clear()
        mode = Mode.NO_TEXT
        variants = null
        sourceText = ""
        sourceLabel = ""
    }

    /** Освобождает фоновый поток: клавиатура закрывается. */
    fun release() {
        requestId++
        try {
            executor.shutdownNow()
        } catch (t: Throwable) {
            Diag.e("KB", "reply executor shutdown failed", t)
        }
    }

    /** Открыта ли панель у этой кнопки. */
    fun isOpen(button: View): Boolean {
        for (entry in entries) {
            if (entry.button === button) return entry.root.visibility == View.VISIBLE
        }
        return false
    }

    /** Открыта ли хоть одна панель: подсказки тогда не показываются. */
    fun isAnyOpen(): Boolean {
        for (entry in entries) {
            if (entry.root.visibility == View.VISIBLE) return true
        }
        return false
    }

    /** Закрывает панель и возвращает подсказки на место. */
    fun closeAll() {
        val wasOpen = isAnyOpen()
        requestId++
        mode = Mode.NO_TEXT
        variants = null
        for (entry in entries) {
            entry.root.visibility = View.GONE
            if (!service.clipboardPanel.isAnyOpen() &&
                !service.translationPanel.isAnyOpen() &&
                !service.emojiPanel.isAnyOpen() &&
                !service.voiceInput.isVisiblePanel()
            ) {
                entry.suggestions.visibility = View.VISIBLE
            }
        }
        applyTheme()
        if (wasOpen) service.requestKeyboardWindowResize()
    }

    /**
     * Доступность кнопки ответа: в поле пароля кнопка неактивна.
     */
    fun updateAvailability() {
        val sensitive = service.isSensitiveInput()
        for (entry in entries) {
            entry.button.isEnabled = !sensitive
            entry.button.alpha = if (sensitive) 0.35f else 1f
        }
    }

    /** Перекрашивает кнопку и панель под текущую тему. */
    fun applyTheme() {
        try {
            for (entry in entries) {
                val open = entry.root.visibility == View.VISIBLE
                entry.button.background = service.styler.makeSuggestionBackground(open)
                (entry.button as? android.widget.ImageView)?.setImageTintList(
                    android.content.res.ColorStateList.valueOf(service.styler.replyIconTint(open))
                )
            }
            render()
        } catch (t: Throwable) {
            Diag.e("KB", "reply panel theme failed", t)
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

    /**
     * Открывает панель: собирает текст сообщения и показывает, что будет дальше.
     */
    private fun open() {
        // В полях паролей панель не работает: там ничего не отправляется.
        if (service.isSensitiveInput()) {
            showToast(service.getString(R.string.reply_password_blocked))
            return
        }
        // Панели и запись голоса несовместимы: они уступают строку подсказок.
        service.voiceInput.stop()
        service.clipboardPanel.closeAll()
        service.translationPanel.closeAll()
        service.snippetPanel.hide()
        variants = null
        collectSource()
        mode = when {
            !ReplySettings.hasKey(service) -> Mode.NEED_KEY
            sourceText.isBlank() -> Mode.NO_TEXT
            !ReplySettings.warningAccepted(service) -> Mode.WARNING
            else -> Mode.READY
        }
        for (entry in entries) {
            entry.root.visibility = View.VISIBLE
            entry.suggestions.visibility = View.GONE
        }
        applyTheme()
    }

    /**
     * Текст, на который отвечают: сначала выделение в поле, потом буфер.
     *
     * Выделение важнее: его сделали нарочно, а в буфере может лежать что-то
     * другое. Откуда взят текст, панель показывает.
     */
    private fun collectSource() {
        sourceText = ""
        sourceLabel = ""
        val ic = service.currentInputConnection
        val selected = try {
            ic?.getSelectedText(0)?.toString().orEmpty()
        } catch (t: Throwable) {
            Diag.e("KB", "reply selection read failed", t)
            ""
        }
        if (selected.isNotBlank()) {
            sourceText = selected.trim()
            sourceLabel = service.getString(R.string.reply_source_selection)
            return
        }
        val clip = try {
            service.clipboardHistory.currentText()
        } catch (t: Throwable) {
            Diag.e("KB", "reply clipboard read failed", t)
            null
        }
        if (!clip.isNullOrBlank()) {
            sourceText = clip.trim()
            sourceLabel = service.getString(R.string.reply_source_clipboard)
        }
    }

    /** Перекладывает содержимое панели под текущий режим. */
    private fun render() {
        for (entry in entries) {
            entry.body.removeAllViews()
            when (mode) {
                Mode.NEED_KEY -> renderNeedKey(entry)
                Mode.NO_TEXT -> renderNoText(entry)
                Mode.READY -> renderReady(entry)
                Mode.WARNING -> renderWarning(entry)
                Mode.WORKING -> renderWorking(entry)
                Mode.RESULT -> renderResult(entry)
            }
        }
        // Состав панели только что сменился: у режимов разная высота.
        // Пересчитываем окно, иначе нижний ряд клавиш уезжает за край.
        if (isAnyOpen()) service.requestKeyboardWindowResize()
    }

    /** Ключа нет: предлагаем открыть приложение. */
    private fun renderNeedKey(entry: PanelEntry) {
        entry.body.addView(createMessage(service.getString(R.string.reply_need_key)))
        entry.body.addView(
            createActionButton(service.getString(R.string.reply_open_app)) { openApp() }
        )
    }

    /** Отвечать не на что. */
    private fun renderNoText(entry: PanelEntry) {
        entry.body.addView(createMessage(service.getString(R.string.reply_nothing_to_reply)))
    }

    /** Текст есть, можно отправлять. */
    private fun renderReady(entry: PanelEntry) {
        entry.body.addView(createSourceView())
        entry.body.addView(
            createActionButton(service.getString(R.string.reply_get_variants)) { send() }
        )
    }

    /**
     * Первая отправка: предупреждение и подтверждение.
     *
     * Пока пользователь не подтвердил, ничего не уходит на сервер.
     */
    private fun renderWarning(entry: PanelEntry) {
        entry.body.addView(createSourceView())
        entry.body.addView(createMessage(service.getString(R.string.reply_warning)))
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row.addView(
            createActionButton(service.getString(R.string.reply_send), accent = true) { send() },
            LinearLayout.LayoutParams(0, service.dp(ITEM_HEIGHT_DP), 1f)
        )
        row.addView(
            createActionButton(service.getString(R.string.reply_cancel)) {
                mode = Mode.READY
                render()
            },
            LinearLayout.LayoutParams(0, service.dp(ITEM_HEIGHT_DP), 1f)
        )
        entry.body.addView(row)
    }

    /** Запрос идёт. */
    private fun renderWorking(entry: PanelEntry) {
        entry.body.addView(createMessage(service.getString(R.string.reply_working)))
    }

    /** Три готовых варианта: нажатие вставляет выбранный в поле. */
    private fun renderResult(entry: PanelEntry) {
        val result = variants ?: return
        entry.body.addView(
            createVariantButton(service.getString(R.string.reply_variant_short), result.short)
        )
        entry.body.addView(
            createVariantButton(service.getString(R.string.reply_variant_polite), result.polite)
        )
        entry.body.addView(
            createVariantButton(
                service.getString(R.string.reply_variant_friendly),
                result.friendly
            )
        )
    }

    /** Исходный текст: видно, что именно уйдёт на сервер. */
    private fun createSourceView(): View {
        val box = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(service.dp(10), service.dp(2), service.dp(10), service.dp(2))
        }
        box.addView(TextView(service).apply {
            text = sourceLabel
            setTextColor(service.styler.rowTextColor())
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        box.addView(TextView(service).apply {
            text = preview()
            setTextColor(service.styler.listItemTextColor())
            textSize = 13f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        return box
    }

    /** Короткий вид исходного текста. */
    private fun preview(): String {
        val flat = sourceText.replace('\n', ' ').trim()
        return if (flat.length <= PREVIEW_LENGTH) flat else flat.take(PREVIEW_LENGTH) + "…"
    }

    /** Текст без кнопок: объяснение или предупреждение. */
    private fun createMessage(text: String): TextView = TextView(service).apply {
        this.text = text
        setTextColor(service.styler.rowTextColor())
        textSize = 12f
        setPadding(service.dp(10), service.dp(4), service.dp(10), service.dp(4))
    }

    /** Кнопка панели: обычное действие или подтверждение отправки. */
    private fun createActionButton(
        label: String,
        accent: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(service).apply {
        text = label
        isAllCaps = false
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        textSize = 13f
        minWidth = 0
        minHeight = 0
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            service.dp(ITEM_HEIGHT_DP)
        )
        background = if (accent) {
            service.styler.makeTranslationUndoBackground()
        } else {
            service.styler.makeTranslationItemBackground()
        }
        setTextColor(
            if (accent) service.styler.accentTextColor() else service.styler.listItemTextColor()
        )
        setOnClickListener { onClick() }
    }

    /** Вариант ответа: подпись сверху, сам ответ под ней. */
    private fun createVariantButton(label: String, text: String): Button = Button(service).apply {
        val content = SpannableStringBuilder()
        content.append(label).append('\n').append(text)
        content.setSpan(
            RelativeSizeSpan(0.8f),
            0,
            label.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        this.text = content
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        textSize = 14f
        minWidth = 0
        minHeight = 0
        setPadding(service.dp(10), service.dp(4), service.dp(10), service.dp(4))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        background = service.styler.makeTranslationItemBackground()
        setTextColor(service.styler.listItemTextColor())
        setOnClickListener { insert(text) }
    }

    /** Шапка панели: название и ничего лишнего. */
    private fun buildHeader(): LinearLayout {
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                service.dp(HEADER_HEIGHT_DP)
            )
        }
        header.addView(TextView(service).apply {
            text = service.getString(R.string.reply_panel_title)
            setTextColor(service.styler.rowTextColor())
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        })
        return header
    }

    /**
     * Отправляет текст на сервер и показывает варианты ответа.
     *
     * Запрос уходит только отсюда: сам по себе текст никуда не передаётся.
     */
    private fun send() {
        // В полях паролей ничего не отправляется.
        if (service.isSensitiveInput()) {
            showToast(service.getString(R.string.reply_password_blocked))
            return
        }
        val key = ReplySettings.apiKey(service)
        if (key.isEmpty()) {
            mode = Mode.NEED_KEY
            render()
            return
        }
        if (sourceText.isBlank()) {
            mode = Mode.NO_TEXT
            render()
            return
        }
        // Предупреждение принято: в следующий раз его не будет.
        ReplySettings.acceptWarning(service)
        mode = Mode.WORKING
        render()
        val id = ++requestId
        val request = ReplyRequest(
            message = sourceText,
            apiKey = key,
            endpoint = ReplySettings.endpoint(service),
            model = ReplySettings.model(service)
        )
        executor.execute {
            try {
                val result = ReplyProviders.create().generate(request)
                service.uiHandler.post {
                    if (id != requestId) return@post
                    variants = result
                    mode = Mode.RESULT
                    render()
                }
            } catch (t: Throwable) {
                Diag.e("KB", "reply request failed", t)
                service.uiHandler.post {
                    if (id != requestId) return@post
                    mode = Mode.READY
                    render()
                    showToast(
                        (t as? ReplyProviderException)?.userMessage
                            ?: service.getString(R.string.reply_failed)
                    )
                }
            }
        }
    }

    /** Вставляет выбранный вариант в поле. */
    private fun insert(text: String) {
        if (text.isBlank()) return
        service.inputActions.applyReply(text)
        closeAll()
    }

    /** Открывает приложение: там вводится API-ключ. */
    private fun openApp() {
        try {
            val intent = Intent(ReplySettings.ACTION_OPEN_SETTINGS).apply {
                setPackage(service.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            service.startActivity(intent)
        } catch (t: Throwable) {
            Diag.e("KB", "reply settings open failed", t)
            showToast(service.getString(R.string.reply_open_failed))
        }
    }

    private fun showToast(message: String) {
        try {
            Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("KB", "reply toast failed", t)
        }
    }
}
