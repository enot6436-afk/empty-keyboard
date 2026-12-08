package com.example.emptykeyboard

import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/**
 * Панель буфера обмена и подсказка о свежем клипе.
 *
 * Панель открывается кнопкой слева в верхней панели и заменяет строку
 * подсказок: список последних копирований, вставка по нажатию, закрепление
 * или удаление по долгому нажатию, кнопки «Вставить текущее» и «Очистить всё».
 *
 * Свежескопированный текст и свежий скриншот не висят отдельной полосой:
 * они занимают место самих подсказок и показываются вместо них. Текст живёт
 * до вставки или до начала печати, поэтому закрытие и повторное открытие
 * клавиатуры его не теряет. Скриншот ведёт себя так же.
 */
internal class ClipboardPanel(private val service: EmptyKeyboardService) {

    companion object {
        /** Высота строки элемента списка в dp. */
        const val ITEM_HEIGHT_DP = 32

        /** Максимальная высота списка в dp: список прокручивается. */
        const val MAX_LIST_HEIGHT_DP = 128

        /** Высота строки кнопок в dp. */
        const val HEADER_HEIGHT_DP = 34

        /** Высота строки скриншота в списке буфера, dp. */
        private const val SHOT_ITEM_HEIGHT_DP = 40

        /** Сколько символов скопированного текста показывается в подсказке. */
        const val CAPSULE_MAX_CHARS = 25

        /** Нижняя граница времени показа капсулы, секунды. */
        const val CAPSULE_MIN_SECONDS = 15

        /** Верхняя граница времени показа капсулы, секунды. */
        const val CAPSULE_MAX_SECONDS = 300

        /** Время показа капсулы по умолчанию, секунды. */
        const val CAPSULE_DEFAULT_SECONDS = 60

        /** Фоновая проверка буфера после ввода — не чаще, миллисекунды. */
        const val CLIP_CHECK_THROTTLE_MS = 100L

        /** Сторона миниатюры скриншота в подсказке (портрет), dp. */
        private const val THUMBNAIL_DP = 28

        /** Сторона миниатюры скриншота в ландшафте, dp. */
        private const val THUMBNAIL_LANDSCAPE_DP = 16

        /** Пауза после `commitContent`: читает ли приложение файл снимка. */
        private const val FALLBACK_PASTE_DELAY_MS = 900L

        /** Пауза после попытки вставки из буфера, миллисекунды. */
        private const val PASTE_CHECK_DELAY_MS = 600L
    }

    /** Панель одной строки подсказок: своя кнопка, контейнер и список элементов. */
    private class PanelEntry(
        val button: View,
        val container: FrameLayout,
        val suggestions: View,
        val root: LinearLayout,
        val scroll: ScrollView,
        val itemsContainer: LinearLayout,
        val suggestionButtons: List<View>,
        val capsuleBar: LinearLayout,
        val textChip: LinearLayout,
        val textLabel: TextView,
        val shotChip: LinearLayout,
        val shotThumb: ImageView,
        val shotLabel: TextView
    )

    /** Свежескопированный текст: что показывать вместо подсказок. */
    private class CapsuleState(val text: String)

    private val entries = HashMap<FrameLayout, PanelEntry>()

    private val historyListener: () -> Unit = { refreshAll() }

    /** Текущая капсула: текст, который ещё не вставили и не «погасили» печатью. */
    private var capsuleState: CapsuleState? = null

    /** Капсула уже скрыта: вставкой, вводом символа или крестиком. */
    @Volatile
    private var capsuleDismissed = false

    /** Подсказка вставки сейчас показана хотя бы на одной странице. */
    @Volatile
    private var capsuleShown = false

    /** Проверка буфера после ввода идёт в фоне: ввод букв её не ждёт. */
    private val clipExecutor =
        Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "clipboard-capsule") }

    private var lastClipCheckAt = 0L
    private var clipCheckPending = false

    init {
        service.clipboardHistory.addListener(historyListener)
        service.clipboardHistory.addCaptureListener { text -> onClipCaptured(text) }
        // Свежий скриншот: подсказка вставки появляется и убирается сама,
        // а в открытой панели обновляется строка «Вставить скриншот».
        service.recentScreenshots.addListener {
            updateRows()
            refreshAll()
            service.suggestionEngine.updateSuggestions()
        }
    }

    /**
     * Привязывает кнопку переключателя к контейнеру подсказок и строит панель.
     *
     * В строку подсказок добавляется ещё один, скрытый по умолчанию чип:
     * когда есть свежий клип, он показывается вместо трёх слов-подсказок.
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
            root.addView(scroll)
            container.addView(root)

            // Чип вставки живёт прямо в строке подсказок. Пока он виден,
            // три кнопки-подсказки прячутся: строка целиком принадлежит
            // свежему клипу, а не делится с догадками.
            val suggestionRow = suggestions as? LinearLayout
            val capsuleBar = buildCapsuleBar()
            val textChip = buildCapsuleChip()
            val textLabel = TextView(service).apply {
                isAllCaps = false
                textSize = 14f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginStart = service.dp(6) }
            }
            textChip.addView(buildCapsuleIcon(R.drawable.ic_clipboard))
            textChip.addView(textLabel)
            textChip.setOnClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                try {
                    pasteCapsule()
                } catch (t: Throwable) {
                    Diag.e("KB", "clipboard capsule paste failed", t)
                }
            }
            textChip.setOnLongClickListener {
                try {
                    openPanelFromCapsule()
                } catch (t: Throwable) {
                    Diag.e("KB", "clipboard capsule open failed", t)
                }
                true
            }

            val shotChip = buildCapsuleChip()
            val shotThumb = ImageView(service).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    cornerRadius = service.dp(7).toFloat()
                    setColor(0x33808080)
                }
                // Миниатюра обрезается по скруглению фона.
                clipToOutline = true
                contentDescription = service.getString(R.string.screenshot_capsule_label)
                layoutParams = LinearLayout.LayoutParams(
                    service.dp(if (service.isLandscapeScreen()) THUMBNAIL_LANDSCAPE_DP else THUMBNAIL_DP),
                    service.dp(if (service.isLandscapeScreen()) THUMBNAIL_LANDSCAPE_DP else THUMBNAIL_DP)
                )
            }
            val shotLabel = TextView(service).apply {
                text = service.getString(R.string.screenshot_strip_label)
                isAllCaps = false
                textSize = 14f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginStart = service.dp(6) }
            }
            shotChip.addView(shotThumb)
            shotChip.addView(shotLabel)
            // Нажатие на чип скриншота: картинка уходит в поле, а если поле
            // картинок не принимает — в системный буфер обмена.
            shotChip.setOnClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                try {
                    sendScreenshot()
                } catch (t: Throwable) {
                    Diag.e("KB", "screenshot capsule send failed", t)
                }
            }

            capsuleBar.addView(textChip)
            capsuleBar.addView(shotChip)
            val suggestionButtons = if (suggestionRow != null) {
                (0 until suggestionRow.childCount).mapNotNull { index ->
                    suggestionRow.getChildAt(index).takeIf { it is Button }
                }
            } else {
                emptyList()
            }
            suggestionRow?.addView(capsuleBar)

            val entry = PanelEntry(
                button = button,
                container = container,
                suggestions = suggestions,
                root = root,
                scroll = scroll,
                itemsContainer = itemsContainer,
                suggestionButtons = suggestionButtons,
                capsuleBar = capsuleBar,
                textChip = textChip,
                textLabel = textLabel,
                shotChip = shotChip,
                shotThumb = shotThumb,
                shotLabel = shotLabel
            )
            entries[container] = entry
            applyCapsuleTheme(entry)
            button.setOnClickListener {
                try {
                    toggle(container)
                } catch (t: Throwable) {
                    Diag.e("KB", "clipboard panel toggle failed", t)
                }
            }
            updateButton(entry)
            updateRows()
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard panel attach failed", t)
        }
    }

    /** Чип строки подсказок: акцентный фон, высота как у подсказки, по весу. */
    private fun buildCapsuleBar(): LinearLayout = LinearLayout(service).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        layoutParams = LinearLayout.LayoutParams(
            0,
            service.dp(KeyboardChrome.capsuleHeightDp(service.isLandscapeScreen())),
            1f
        )
    }

    private fun buildCapsuleChip(): LinearLayout = LinearLayout(service).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(service.dp(10), 0, service.dp(6), 0)
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.MATCH_PARENT,
            1f
        )
    }

    /** Значок чипа: иконка буфера обмена в цвет акцента. */
    private fun buildCapsuleIcon(iconRes: Int): ImageView = ImageView(service).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val icon = try {
            service.getDrawable(iconRes)?.mutate()
        } catch (t: Throwable) {
            Diag.e("KB", "capsule icon load failed", t)
            null
        }
        setImageDrawable(icon)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val iconDp = if (service.isLandscapeScreen()) 14 else 18
        layoutParams = LinearLayout.LayoutParams(service.dp(iconDp), service.dp(iconDp))
    }

    /** Открывает панель вместо подсказок или закрывает её обратно. */
    fun toggle(container: FrameLayout) {
        val entry = entries[container] ?: return
        if (entry.root.visibility == View.VISIBLE) {
            hide(entry)
        } else {
            if (service.isSensitiveInput()) return
            show(entry)
        }
        updateButton(entry)
        // Панель меняет высоту строки подсказок: окно клавиатуры должно
        // пересчитать высоту, иначе после закрытия снизу остаётся пустота.
        service.requestKeyboardWindowResize()
    }

    /** Открыта ли панель у этой кнопки: нужно для оформления по теме. */
    fun isOpen(button: View): Boolean {
        for (entry in entries.values) {
            if (entry.button === button) return entry.root.visibility == View.VISIBLE
        }
        return false
    }

    /** Открыта ли хоть одна панель: подсказки тогда не показываются. */
    fun isAnyOpen(): Boolean {
        for (entry in entries.values) {
            if (entry.root.visibility == View.VISIBLE) return true
        }
        return false
    }

    /** Закрывает все открытые панели: например, перед записью голоса. */
    fun closeAll() {
        // Капсулу не помечаем отклонённой: закрытие клавиатуры или открытие
        // другой панели — не отказ пользователя. Пока панели открыты, чип
        // придерживает isAnyOpen(), а при следующем показе клавиатуры
        // свежий клип возвращается.
        updateRows()
        var changed = false
        for (entry in entries.values) {
            if (entry.root.visibility == View.VISIBLE) {
                hide(entry)
                updateButton(entry)
                changed = true
            }
        }
        if (changed) service.requestKeyboardWindowResize()
    }

    /** Перерисовывает списки во всех открытых панелях. */
    fun refreshAll() {
        for (entry in entries.values) {
            if (entry.root.visibility == View.VISIBLE) {
                refreshItems(entry)
            }
        }
    }

    /** Забывает панели: клавиатура перестроена. */
    fun reset() {
        entries.clear()
        capsuleShown = false
    }

    private fun show(entry: PanelEntry) {
        // Запись голоса и панель буфера несовместимы: запись останавливаем.
        service.voiceInput.stop()
        // Панель перевода и буфер обмена несовместимы: перевод закрываем.
        service.translationPanel.closeAll()
        // Панель ответа и буфер обмена несовместимы: ответ закрываем.
        service.replyPanel.closeAll()
        // Панель эмодзи и буфер обмена несовместимы: эмодзи закрываем.
        service.emojiPanel.closeAll()
        // Кнопка сниппета тоже уступает строку подсказок.
        service.snippetPanel.hide()
        entry.root.visibility = View.VISIBLE
        entry.suggestions.visibility = View.GONE
        refreshItems(entry)
        updateRows()
    }

    private fun hide(entry: PanelEntry) {
        entry.root.visibility = View.GONE
        entry.suggestions.visibility = View.VISIBLE
        updateRows()
    }

    /**
     * Что показывать вместо подсказок на всех страницах: чип текста, чип
     * скриншота или оба. Панель сильнее чипа; запись голоса и другие
     * панели его тоже прячут.
     */
    private fun updateRows() {
        val panelOpen = isAnyOpen()
        val showText = !panelOpen && shouldShowCapsule()
        val showShot = !panelOpen && shouldShowScreenshot()
        capsuleShown = showText || showShot
        for (entry in entries.values) {
            applyCapsule(entry, showText, showShot)
        }
    }

    private fun applyCapsule(entry: PanelEntry, showText: Boolean, showShot: Boolean) {
        val show = showText || showShot
        entry.capsuleBar.visibility = if (show) View.VISIBLE else View.GONE
        for (button in entry.suggestionButtons) {
            button.visibility = if (show) View.GONE else View.VISIBLE
        }
        entry.textChip.visibility = if (showText) View.VISIBLE else View.GONE
        entry.shotChip.visibility = if (showShot) View.VISIBLE else View.GONE
        if (showText) {
            capsuleState?.let { entry.textLabel.text = capsuleLabel(it.text) }
        }
        if (showShot) {
            service.recentScreenshots.freshShot()?.let { shot ->
                entry.shotThumb.setImageBitmap(shot.thumbnail)
            }
        }
    }

    /**
     * Пора ли показывать текст в строке подсказок: скопированное ещё не
     * вставили и не начали печатать, поле не пароль и не открыта панель.
     */
    private fun shouldShowCapsule(): Boolean {
        if (capsuleState == null) return false
        if (!service.clipboardCapsuleEnabled) return false
        if (capsuleDismissed) return false
        if (service.isSensitiveInput()) return false
        if (service.voiceInput.isRecording()) return false
        if (service.translationPanel.isAnyOpen()) return false
        if (service.replyPanel.isAnyOpen()) return false
        if (service.emojiPanel.isAnyOpen()) return false
        return true
    }

    /**
     * Пора ли показывать скриншот: есть свежий снимок, поле не пароль,
     * не идёт запись голоса и не открыта одна из панелей.
     */
    private fun shouldShowScreenshot(): Boolean {
        if (service.recentScreenshots.freshShot() == null) return false
        if (service.isSensitiveInput()) return false
        if (service.voiceInput.isRecording()) return false
        if (service.translationPanel.isAnyOpen()) return false
        if (service.replyPanel.isAnyOpen()) return false
        if (service.emojiPanel.isAnyOpen()) return false
        return true
    }

    /**
     * Нажатие на скриншот: картинка уходит в поле через `commitContent`.
     * Дополнительно она всегда кладётся в системный буфер обмена: часть
     * приложений отвечает «принято», но ничего не вставляет — из буфера
     * снимок можно вставить вручную. В панели буфера снимок остаётся, пока
     * не появится новый или историю не очистят.
     */
    private fun sendScreenshot() {
        val found = service.recentScreenshots.latestShot() ?: return
        if (service.isSensitiveInput()) return
        // Временная копия могла не создаться при обнаружении снимка: пробуем
        // ещё раз, иначе вставка шла бы по чужому content://media/...
        val shot = service.recentScreenshots.ensureShareUri(found)
        val mark = SystemClock.elapsedRealtime()
        val copied = service.recentScreenshots.copyToClipboard(shot)
        val accepts = service.recentScreenshots.fieldAcceptsImages()
        val committed = accepts && service.recentScreenshots.commitShot(shot)
        if (!committed) {
            // Поле не заявляет приём картинок, но это не приговор: часть
            // приложений (мессенджеры, веб-поля) умеет вставлять картинку из
            // системного буфера по своей команде «Вставить». Пробуем и этот
            // путь — он бесплатный и ничего не ломает в обычном текстовом поле.
            try {
                service.currentInputConnection
                    ?.performContextMenuAction(android.R.id.paste)
            } catch (t: Throwable) {
                Diag.e("KB", "screenshot paste attempt failed", t)
            }
        }
        val delay = if (committed) FALLBACK_PASTE_DELAY_MS else PASTE_CHECK_DELAY_MS
        service.uiHandler.postDelayed({
            try {
                if (service.destroyed) return@postDelayed
                if (RecentScreenshots.wasShareReadSince(mark)) {
                    // Принимающее приложение действительно открыло файл:
                    // картинка вставлена, быстрый чип больше не нужен.
                    service.recentScreenshots.dismiss()
                    showToast(service.getString(R.string.screenshot_inserted))
                    refreshAll()
                    return@postDelayed
                }
                // Файл никто не прочитал. Не прячем чип: пусть остаётся на
                // месте, а подсказка объясняет, что снимок уже в буфере.
                showToast(
                    service.getString(
                        if (copied) R.string.screenshot_copied_to_clipboard
                        else R.string.screenshot_field_rejects_images
                    )
                )
                refreshAll()
            } catch (t: Throwable) {
                Diag.e("KB", "screenshot paste check failed", t)
            }
        }, delay)
    }

    /**
     * Новый скопированный текст: чип встаёт вместо подсказок и живёт до
     * вставки или до первой напечатанной буквы.
     */
    private fun onClipCaptured(text: String) {
        if (service.destroyed) return
        if (!service.clipboardCapsuleEnabled) return
        if (service.isSensitiveInput()) return
        capsuleState = CapsuleState(text)
        capsuleDismissed = false
        updateRows()
    }

    /**
     * Клавиатура показана заново: невставленный клип возвращается на место.
     * В чувствительном поле панель закрывается, а история/чипы не показываются.
     */
    fun onInputViewStarted() {
        if (service.destroyed) return
        if (service.isSensitiveInput()) {
            closeAll()
            return
        }
        updateRows()
    }

    /**
     * Пользователь напечатал символ: и текст, и скриншот уступают строку
     * подсказкам и больше сами не появляются.
     */
    fun onTextCommitted() {
        if (capsuleState != null) {
            capsuleDismissed = true
            updateRows()
        }
        if (service.recentScreenshots.freshShot() != null) {
            service.recentScreenshots.dismiss()
        }
        scheduleClipCheck()
    }

    /** Скрыть капсулу текста до следующего копирования. */
    fun dismissCapsule() {
        if (capsuleState == null && !capsuleShown) return
        capsuleDismissed = true
        updateRows()
        service.suggestionEngine.updateSuggestions()
    }

    /**
     * Панель открыли долгим нажатием чипа текста: чип уступает, панель
     * занимает строку подсказок. Открывается панель той страницы, которая
     * сейчас на экране: у символьной страницы своей панели нет.
     */
    private fun openPanelFromCapsule() {
        val entry = entries.values.firstOrNull { candidate ->
            val row = candidate.container.parent as? View ?: return@firstOrNull false
            val page = row.parent as? View ?: return@firstOrNull false
            page.visibility == View.VISIBLE
        } ?: return
        if (entry.root.visibility != View.VISIBLE) {
            capsuleDismissed = true
            show(entry)
            updateButton(entry)
        }
    }

    /** Нажатие на чип текста: текст вставляется в поле целиком и исчезает. */
    private fun pasteCapsule() {
        val state = capsuleState ?: return
        service.inputActions.pasteText(state.text)
        capsuleState = null
        capsuleDismissed = true
        updateRows()
    }

    /**
     * Фоновая проверка буфера после ввода: читаем клип и обновляем капсулу,
     * но не чаще раза в 100 мс — ввод букв не ждёт.
     */
    private fun scheduleClipCheck() {
        val now = SystemClock.uptimeMillis()
        val due = lastClipCheckAt + CLIP_CHECK_THROTTLE_MS
        if (now >= due) {
            lastClipCheckAt = now
            checkClipInBackground()
            return
        }
        if (clipCheckPending) return
        clipCheckPending = true
        service.uiHandler.postDelayed({
            clipCheckPending = false
            lastClipCheckAt = SystemClock.uptimeMillis()
            checkClipInBackground()
        }, due - now)
    }

    private fun checkClipInBackground() {
        try {
            clipExecutor.execute {
                val text = try {
                    service.clipboardHistory.freshClipText()
                } catch (t: Throwable) {
                    Diag.e("KB", "clipboard check failed", t)
                    null
                }
                if (text != null) {
                    service.uiHandler.post { onClipCaptured(text) }
                }
            }
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard check schedule failed", t)
        }
    }

    /** «Вставить:» и первые 25 символов с многоточием: чип текста. */
    private fun capsuleLabel(text: String): String {
        val flat = text.replace('\n', ' ').replace('\t', ' ').trim()
        val short = if (flat.length <= CAPSULE_MAX_CHARS) flat else flat.take(CAPSULE_MAX_CHARS) + "…"
        return service.getString(R.string.clipboard_paste_prefix, short)
    }

    /** Тема сменилась: фон и цвета чипа и панелей обновляются. */
    fun applyTheme() {
        for (entry in entries.values) {
            try {
                (entry.button as? ImageView)?.setImageTintList(
                    ColorStateList.valueOf(service.styler.clipboardIconTint(false))
                )
            } catch (t: Throwable) {
                Diag.e("KB", "clipboard button theme failed", t)
            }
            applyCapsuleTheme(entry)
        }
    }

    /** Оформление чипа: фон, цвета подписей и значка. */
    private fun applyCapsuleTheme(entry: PanelEntry) {
        try {
            val text = service.styler.accentTextColor()
            entry.textChip.background = rippleAround(service.styler.makeClipboardCapsuleBackground())
            entry.textLabel.setTextColor(text)
            entry.shotChip.background = rippleAround(service.styler.makeClipboardCapsuleBackground())
            entry.shotLabel.setTextColor(text)
            (entry.textChip.getChildAt(0) as? ImageView)?.setColorFilter(text)
            (entry.shotThumb.background as? GradientDrawable)?.let { shape ->
                shape.setColor((service.keyboardTheme.accentColor and 0x00FFFFFF) or 0x33000000)
            }
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard capsule theme failed", t)
        }
    }

    /**
     * Волна нажатия поверх фона чипа. Без неё нажатие на скриншот выглядело
     * «мёртвым»: чип не менялся, и казалось, что клавиатура не реагирует.
     */
    private fun rippleAround(base: Drawable): Drawable = try {
        val wave = (service.keyboardTheme.accentColor and 0x00FFFFFF) or 0x33000000
        RippleDrawable(ColorStateList.valueOf(wave), base, base)
    } catch (t: Throwable) {
        Diag.e("KB", "capsule ripple failed", t)
        base
    }

    /** Остановить фоновую проверку буфера: сервис уничтожается. */
    fun release() {
        try {
            clipExecutor.shutdownNow()
        } catch (_: Throwable) {
        }
    }

    private fun updateButton(entry: PanelEntry) {
        try {
            val open = entry.root.visibility == View.VISIBLE
            entry.button.background = service.styler.makeSuggestionBackground(open)
            (entry.button as? ImageView)?.setImageTintList(
                ColorStateList.valueOf(service.styler.clipboardIconTint(open))
            )
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard button background failed", t)
        }
    }

    private fun buildHeader(): LinearLayout {
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                service.dp(HEADER_HEIGHT_DP)
            )
        }
        val pasteCurrent = createHeaderButton(service.getString(R.string.clipboard_paste_current))
        pasteCurrent.setOnClickListener { pasteCurrent() }
        val clearAll = createHeaderButton(service.getString(R.string.clipboard_clear_all))
        clearAll.setOnClickListener { clearAll() }
        header.addView(
            pasteCurrent,
            LinearLayout.LayoutParams(0, service.dp(HEADER_HEIGHT_DP), 1f)
        )
        header.addView(
            clearAll,
            LinearLayout.LayoutParams(0, service.dp(HEADER_HEIGHT_DP), 1f)
        )
        return header
    }

    private fun createHeaderButton(label: String): Button = Button(service).apply {
        text = label
        isAllCaps = false
        textSize = 12f
        minWidth = 0
        minHeight = 0
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(service.dp(4), 0, service.dp(4), 0)
        setTextColor(service.styler.serviceTextOnService())
        background = service.styler.makeClipboardButtonBackground()
    }

    private fun refreshItems(entry: PanelEntry) {
        try {
            val items = service.clipboardHistory.items()
            // В пароле и других чувствительных полях картинку не показываем:
            // миниатюра экрана — такой же секрет, как и текст.
            val shot = if (service.isSensitiveInput()) {
                null
            } else {
                service.recentScreenshots.latestShot()
            }
            entry.itemsContainer.removeAllViews()
            if (shot != null) {
                entry.itemsContainer.addView(createScreenshotButton(shot))
            }
            if (items.isEmpty()) {
                if (shot == null) entry.itemsContainer.addView(createEmptyLabel())
            } else {
                for (item in items) {
                    entry.itemsContainer.addView(createItemButton(item))
                }
            }
            val heightDp = items.size * ITEM_HEIGHT_DP +
                if (shot != null) SHOT_ITEM_HEIGHT_DP else 0
            entry.scroll.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                service.dp(heightDp.coerceIn(ITEM_HEIGHT_DP, MAX_LIST_HEIGHT_DP))
            )
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard items refresh failed", t)
        }
    }

    /**
     * Строка скриншота в списке буфера: миниатюра и «Вставить скриншот».
     * Снимок остаётся здесь и после быстрой вставки — до нового снимка или
     * очистки буфера.
     */
    private fun createScreenshotButton(shot: RecentScreenshots.Shot): View {
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(service.dp(8), 0, service.dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                service.dp(SHOT_ITEM_HEIGHT_DP)
            )
            background = rippleAround(service.styler.makeClipboardItemBackground(false))
            isClickable = true
            setOnClickListener { view ->
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                try {
                    sendScreenshot()
                } catch (t: Throwable) {
                    Diag.e("KB", "screenshot item insert failed", t)
                }
            }
        }
        val thumb = ImageView(service).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply {
                cornerRadius = service.dp(6).toFloat()
                setColor((service.keyboardTheme.accentColor and 0x00FFFFFF) or 0x33000000)
            }
            layoutParams = LinearLayout.LayoutParams(service.dp(30), service.dp(30))
            setImageBitmap(shot.thumbnail)
            contentDescription = service.getString(R.string.screenshot_capsule_label)
        }
        val label = TextView(service).apply {
            text = service.getString(R.string.screenshot_strip_label)
            isAllCaps = false
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(service.styler.listItemTextColor())
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginStart = service.dp(8) }
        }
        row.addView(thumb)
        row.addView(label)
        return row
    }

    private fun createEmptyLabel(): TextView = TextView(service).apply {
        text = service.getString(R.string.clipboard_empty)
        setTextColor(service.styler.rowTextColor())
        textSize = 12f
        gravity = Gravity.CENTER_VERTICAL
        setPadding(service.dp(8), 0, service.dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            service.dp(ITEM_HEIGHT_DP)
        )
    }

    private fun createItemButton(item: ClipboardItem): Button = Button(service).apply {
        text = displayText(item)
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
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
        background = service.styler.makeClipboardItemBackground(item.pinned)
        setTextColor(
            if (item.pinned) {
                service.styler.accentTextColor()
            } else {
                service.styler.listItemTextColor()
            }
        )
        setOnClickListener { paste(item.text) }
        setOnLongClickListener {
            togglePin(item)
            true
        }
    }

    private fun displayText(item: ClipboardItem): String {
        val flat = item.text.replace('\n', ' ').replace('\t', ' ').trim()
        val prefix = if (item.pinned) "📌 " else ""
        return prefix + flat
    }

    private fun paste(text: String) {
        if (text.isEmpty()) return
        service.inputActions.pasteText(text)
    }

    private fun pasteCurrent() {
        val text = service.clipboardHistory.currentText()
        if (text.isNullOrEmpty()) {
            showToast(service.getString(R.string.clipboard_empty))
            return
        }
        paste(text)
    }

    /** Долгое нажатие: обычный элемент закрепляется, закреплённый удаляется. */
    private fun togglePin(item: ClipboardItem) {
        if (item.pinned) {
            service.clipboardHistory.delete(item.text)
            showToast(service.getString(R.string.clipboard_item_deleted))
        } else {
            service.clipboardHistory.pin(item.text)
            showToast(service.getString(R.string.clipboard_item_pinned))
        }
    }

    private fun clearAll() {
        service.clipboardHistory.clearHistory()
        // Свежий скриншот тоже часть буфера: «Очистить всё» убирает и его.
        service.recentScreenshots.clearLatest()
        refreshAll()
        showToast(service.getString(R.string.clipboard_history_cleared))
    }

    private fun showToast(message: String) {
        try {
            Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Diag.e("KB", "clipboard toast failed", t)
        }
    }
}
