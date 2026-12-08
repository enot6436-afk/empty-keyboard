package com.example.emptykeyboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Построение интерфейса клавиатуры: корневой контейнер, страницы, ряды и кнопки.
 */
internal class KeyboardViewBuilder(private val service: EmptyKeyboardService) {

    private companion object {
        /** Размер иконки на клавишах глобуса и Enter. */
        const val KEY_ICON_SIZE_DP = 24

        /** Минимальная высота ряда клавиш, dp. */
        const val MIN_ROW_HEIGHT_DP = 20

        /** Границы масштаба высоты рядов из темы. */
        const val MIN_HEIGHT_SCALE = 0.5f
        const val MAX_HEIGHT_SCALE = 1.5f

    }

    fun createKeyboardView(): LinearLayout {
        val safeTheme = try { service.keyboardTheme } catch (_: Throwable) { ThemeDefaults.fallback }
        service.keyboardTheme = safeTheme
        service.keyPopup.dismissPopups()
        service.gestures.cancelLongPress()
        service.configureWindow()
        service.keyEntries.clear()
        service.letterButtons.clear()
        service.shiftButtons.clear()
        service.suggestionButtons.clear()
        service.suggestionBackgrounds.clear()
        service.suggestionRows.clear()
        service.keyRowViews.clear()
        service.keyIconViews.clear()
        service.clipboardButtons.clear()
        service.snippetButtons.clear()
        service.toolbarRows.clear()
        service.toolbar.reset()
        service.clipboardPanel.reset()
        service.snippetPanel.reset()
        service.voiceInput.reset()
        service.translationPanel.reset()
        service.replyPanel.reset()
        service.emojiPanel.reset()
        // Клавиши пересобраны: геометрия клавиш протухла, её надо снять
        // заново перед следующим жестом.
        service.touchHandler.invalidateGeometry()

        val root = object : LinearLayout(service) {
            /** Клавиши, которым отданы касания из мёртвых зон, по pointerId. */
            private val fallbackPointers = HashMap<Int, KeyEntry>()

            init {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                setBackgroundColor(safeTheme.backgroundColor)
                // Без внешнего отступа: зазор рисуется внутри самих клавиш,
                // иначе по краям клавиатуры остаются мёртвые зоны.
                setPadding(0, 0, 0, 0)
                minimumHeight = 0
                // Ряд не обрезается родителем: нижний ряд рисуется и в зоне
                // системного отступа, свечение и тень клавиш не срезаются.
                clipChildren = false
                clipToPadding = false
                // Корень по высоте обжимается содержимым: MATCH_PARENT по
                // высоте растянул бы окно клавиатуры на весь экран.
                // Якорь снизу — страховка: если система не сожмёт окно под
                // короткую страницу (?123, свёрнутая панель), клавиши всё
                // равно останутся внизу, а не уедут под верхний край.
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.BOTTOM
                }
            }

            /**
             * Корневой контейнер не перехватывает касания: их сначала получают кнопки.
             *
             * Перехват на уровне корня отдавал бы касания клавишам мимо
             * кнопок и гасил бы их нажатия.
             */
            override fun onInterceptTouchEvent(event: MotionEvent): Boolean = false


            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        val index = event.actionIndex
                        val pointerId = event.getPointerId(index)
                        val raw = service.touchHandler.rawPoint(this, event, index)
                        if (raw != null &&
                            service.touchHandler.findKeyEntryAt(raw[0], raw[1]) == null
                        ) {
                            val nearest = service.touchHandler.findNearestKeyEntry(raw[0], raw[1])
                            service.touchHandler.logMissedTouch(raw[0], raw[1], nearest)
                            if (nearest != null) {
                                fallbackPointers[pointerId] = nearest
                                if (service.touchHandler.handleMissedKeyDown(this, event, nearest)) {
                                    return true
                                }
                                fallbackPointers.remove(pointerId)
                            }
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        // Пока есть касание из мёртвой зоны, ведём его через
                        // корневой обработчик: попадания в клавиши не меняются.
                        if (fallbackPointers.isNotEmpty()) {
                            return service.touchHandler.handleKeyboardTouch(this, event)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        val pointerId = event.getPointerId(event.actionIndex)
                        if (fallbackPointers.remove(pointerId) != null) {
                            return service.touchHandler.handleKeyboardTouch(this, event)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (fallbackPointers.isNotEmpty()) {
                            fallbackPointers.clear()
                            return service.touchHandler.handleKeyboardTouch(this, event)
                        }
                    }
                }
                return super.dispatchTouchEvent(event)
            }

            /**
             * След пальца рисуется поверх клавиш: он идёт по буквам, мимо
             * которых ведёт палец.
             */
            override fun dispatchDraw(canvas: Canvas) {
                super.dispatchDraw(canvas)
                try {
                    service.swipeEngine.drawTrail(canvas)
                } catch (_: Throwable) {
                }
            }
        }
        // Фон по теме: сплошной, градиент или картинка.
        service.styler.applyKeyboardBackground(root)
        root.setMotionEventSplittingEnabled(true)

        root.setOnTouchListener { v, event ->
            service.touchHandler.handleKeyboardTouch(v, event)
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            service.lastBottomInsetPx = bottom
            // Место системной панели не занимаем: иначе нижний ряд попадает
            // в зону системных жестов, и нажатия уходят в «назад/домой»
            // вместо клавиш. Пусть под клавишами остаётся системная полоса.
            v.setPadding(0, 0, 0, bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)

        val ruLetters = newPageContainer()
        val ruParts = addSuggestionRow(ruLetters)
        addToolbarRow(ruLetters, ruParts)
        addLayoutRows(ruLetters, KeyboardLayoutIds.RU)
        val pages = FrameLayout(service).apply {
            // Клавиши рисуют тень и свечение за своими границами:
            // наложение эффектов не срезает их.
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        pages.addView(ruLetters)
        service.ruLettersView = ruLetters

        val enLetters = newPageContainer()
        val enParts = addSuggestionRow(enLetters)
        addToolbarRow(enLetters, enParts)
        addLayoutRows(enLetters, KeyboardLayoutIds.EN)
        pages.addView(enLetters)
        service.enLettersView = enLetters

        val symbols1 = newPageContainer()
        addLayoutRows(symbols1, KeyboardLayoutIds.SYMBOLS_1)
        pages.addView(symbols1)
        service.symbols1View = symbols1

        val symbols2 = newPageContainer()
        addLayoutRows(symbols2, KeyboardLayoutIds.SYMBOLS_2)
        pages.addView(symbols2)
        service.symbols2View = symbols2

        // Наложение эффектов (волна, искры, след): один вид поверх страниц,
        // касания не принимает, создан заранее и живёт со всей клавиатурой.
        // При пересборке он ещё висит на старых страницах — без снятия
        // addView бросает «child already has a parent» и пересборка гибнет
        // вместе с клавиатурой (это и ломало включение глобуса).
        (service.keyFx.view.parent as? ViewGroup)?.removeView(service.keyFx.view)
        pages.addView(
            service.keyFx.view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        root.addView(pages)

        service.applyPageVisibility()
        service.touchHandler.updateShiftVisual()
        // Подписи собраны в этом регистре: смена темы с другим регистром
        // пересоберёт клавиатуру при показе.
        service.styler.noteBuiltCapsMode(safeTheme.font.caps)
        // Признак сборки ставится только после успешной сборки: если выше
        // было исключение, старое значение остаётся, и следующий показ
        // клавиатуры повторит пересборку, а не решит, что всё уже собрано.
        service.builtGlobeKey = service.globeKeyEnabled
        return root
    }

    private fun newPageContainer(): LinearLayout =
        LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = 0
            setMotionEventSplittingEnabled(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

    private fun addLayoutRows(root: LinearLayout, layoutId: String) {
        val layout = service.currentLayoutBundle().layouts[layoutId] ?: return
        val visibleRows = layout.rows.filter { row ->
            !row.hidden && row.keys.any { !it.hidden }
        }
        // Высота рядов считается заранее: сумма ограничивается долей экрана,
        // иначе клавиатура занимает весь экран, а нижние ряды уходят за его
        // верхний край. Из бюджета вычитается верхняя часть страницы
        // (подсказки и панель), иначе окно целиком выходит за бюджет (BK-65).
        val heights = visibleRows.map { themedRowHeightPx(it.height) }
        val fitted = fitRowsToScreen(heights, keyboardRowBudgetPx(root))
        visibleRows.forEachIndexed { index, row ->
            val specs = withGlobeKey(
                row.keys
                    .filter { !it.hidden }
                    .map { service.styler.themedSpec(rowSpec(it, row)) }
            )
            val spacing = if (index < visibleRows.lastIndex) row.rowSpacing else 0f
            addModelRow(root, fitted[index], specs, row.widthScale, spacing)
        }
    }

    /**
     * Сколько пикселей остаётся рядам клавиш в пределах бюджета клавиатуры.
     *
     * Бюджет — вся клавиатура, а не одни ряды: подсказки и верхняя панель
     * тоже занимают место. Их высота измеряется по уже добавленным в страницу
     * элементам, поэтому спрятанная панель не отнимает место у рядов.
     */
    private fun keyboardRowBudgetPx(pageRoot: LinearLayout): Int {
        val total = service.keyboardHeightBudgetPx()
        if (total <= 0) return 0
        return (total - pageChromeHeightPx(pageRoot)).coerceAtLeast(1)
    }

    /** Высота подсказок и панели страницы: всё, кроме рядов клавиш. */
    private fun pageChromeHeightPx(pageRoot: LinearLayout): Int {
        val width = try {
            service.resources.displayMetrics.widthPixels
        } catch (_: Throwable) {
            0
        }
        if (width <= 0 || pageRoot.childCount == 0) return 0
        val widthSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        var sum = 0
        for (index in 0 until pageRoot.childCount) {
            val child = pageRoot.getChildAt(index)
            if (child.visibility == View.GONE) continue
            child.measure(widthSpec, heightSpec)
            sum += child.measuredHeight
        }
        return sum
    }

    /**
     * Клавиша-глобус слева от пробела: вставляется при сборке, в раскладке
     * её нет, поэтому без глобуса ряд перераспределяется сам. Второй глобус
     * не добавляется, если пользователь уже поставил свою клавишу языка.
     */
    private fun withGlobeKey(specs: List<KeySpec>): List<KeySpec> {
        if (!service.globeKeyEnabled) return specs
        val spaceIndex = specs.indexOfFirst { it.type == KeyRole.SPACE }
        if (spaceIndex < 0) return specs
        if (specs.any { it.type == KeyRole.LANG }) return specs
        return specs.subList(0, spaceIndex) + globeSpec() + specs.subList(spaceIndex, specs.size)
    }

    /** Описание клавиши-глобуса. */
    private fun globeSpec(): KeySpec = KeySpec(
        label = "",
        weight = 1f,
        type = KeyRole.LANG,
        fontSize = 14f,
        id = "globe",
        output = "",
        action = KeyActions.LANGUAGE
    )

    /**
     * Клавиша ряда с настройками ряда: шрифт, цвет и форма ряда
     * применяются только к клавишам без собственных значений.
     */
    private fun rowSpec(key: Key, row: KeyRow): KeySpec {
        var spec = KeySpec.fromModel(key)
        if (!key.fontSizeCustom) {
            spec = spec.copy(fontSize = row.fontSize)
        }
        if (!key.shapeCustom) {
            row.shape?.let { spec = spec.copy(shape = it, shapeCustom = true) }
        }
        if (key.backgroundColor == null && row.backgroundColor != null) {
            spec = spec.copy(backgroundColor = row.backgroundColor)
        }
        row.gap?.let { spec = spec.copy(rowGap = it) }
        return spec
    }

    private fun addModelRow(
        root: LinearLayout,
        rowHeightPx: Int,
        specs: List<KeySpec>,
        widthScale: Float,
        rowSpacing: Float = 0f
    ) {
        val rowSpacingPx = service.dp(rowSpacing.toInt().coerceIn(0, 16))
        val totalWeight = specs.sumOf { it.weight.toDouble() }.toFloat()
        val scale = widthScale.coerceIn(0.7f, 1.1f)
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            setMotionEventSplittingEnabled(true)
            gravity = Gravity.CENTER
            // Выравнивание по базовой линии выключено: клавиши с иконками
            // (глобус, Enter) и со сложной подписью пробела иначе сползают
            // вниз ряда и обрезаются, их иконки попадают в скрытую зону.
            isBaselineAligned = false
            // Ряд прозрачный: фон клавиатуры виден целиком, капсулы лежат поверх.
            setBackgroundColor(Color.TRANSPARENT)
            // Высота ряда фиксированная: ряд не тянется и не делит место с
            // другими рядами — иначе клавиатура расползается на весь экран.
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                rowHeightPx
            ).apply {
                bottomMargin = rowSpacingPx
            }
            // Ширина клавиш ряда: при масштабе меньше 100% клавиши
            // занимают только часть ряда и центрируются.
            if (scale != 1f && totalWeight > 0f) {
                weightSum = totalWeight / scale
            }
        }
        for (spec in specs) {
            val button = createAndRegisterKey(spec)
            row.addView(button)
        }
        service.keyRowViews.add(row)
        root.addView(row)
    }

    /**
     * Высота ряда: задаётся рядом и масштабируется темой.
     *
     * Масштаб темы ограничен и снизу, и сверху: слишком большая высота
     * растянула бы ряды, а вместе с ними и всё окно клавиатуры.
     */
    private fun themedRowHeightPx(rowHeight: Float): Int {
        val height = rowHeight.coerceAtLeast(MIN_ROW_HEIGHT_DP.toFloat())
        val scale = service.keyboardTheme.key.heightScale
            .coerceIn(MIN_HEIGHT_SCALE, MAX_HEIGHT_SCALE)
        return service.dp((height * scale).toInt().coerceAtLeast(MIN_ROW_HEIGHT_DP))
    }

    /**
     * Сумма высот рядов не больше отведённого места.
     *
     * Если ряды не помещаются, они уменьшаются пропорционально: клавиатура
     * остаётся в своём месте, а не занимает весь экран.
     */
    private fun fitRowsToScreen(heights: List<Int>, budget: Int): List<Int> {
        val fitted = KeyboardRowFit.fit(heights, budget, service.dp(MIN_ROW_HEIGHT_DP))
        if (fitted != heights) {
            Diag.d(
                "LAYOUT",
                "rows do not fit",
                "total" to heights.sum(),
                "budget" to budget,
                "scale" to KeyboardRowFit.scale(heights, budget)
            )
        }
        return fitted
    }

    private fun addSuggestionRow(root: LinearLayout): SuggestionRowParts {
        val row = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            setMotionEventSplittingEnabled(true)
            gravity = Gravity.CENTER_VERTICAL
            // Ряд прозрачный: подсказки лежат капсулами поверх фона клавиатуры.
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        // Контейнер: в нём живут либо подсказки, либо панель буфера обмена.
        val content = FrameLayout(service).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        val suggestions = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val suggestionHeightDp = KeyboardChrome.suggestionHeightDp(service.isLandscapeScreen())
        for (index in 0 until 3) {
            val center = index == 1
            val button = Button(service).apply {
                text = ""
                isAllCaps = false
                setTextColor(service.styler.suggestionTextColor(center))
                textSize = 14f
                minWidth = 0
                minHeight = 0
                setPadding(service.dp(2), 0, service.dp(2), 0)
                layoutParams = LinearLayout.LayoutParams(0, service.dp(suggestionHeightDp), 1f)
                background = service.styler.makeSuggestionBackground(center)
                backgroundTintList = null
                // Центральный слот выделен только цветом и подчёркиванием:
                // размер текста у всех трёх слотов одинаковый.
                paintFlags = if (center) {
                    paintFlags or Paint.UNDERLINE_TEXT_FLAG
                } else {
                    paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
                }
                isEnabled = false
                alpha = 0.35f
                setOnClickListener {
                    try {
                        val word = text.toString()
                        if (word.isNotEmpty()) service.inputActions.applySuggestion(word)
                    } catch (t: Throwable) {
                        Diag.e("KB", "suggestion key failed", t)
                    }
                }
            }
            service.styler.applyKeyFont(button, service.styler.suggestionSpec())
            service.suggestionButtons.add(button)
            service.suggestionBackgrounds.add(
                service.styler.makeSuggestionBackground(false) to service.styler.makeSuggestionBackground(true)
            )
            suggestions.addView(button)
        }
        content.addView(suggestions)

        // Кнопка сниппета: она появляется над подсказками, когда под
        // курсором написан триггер «;адрес».
        val snippetButton = createSnippetButton()
        service.snippetButtons.add(snippetButton)
        content.addView(
            snippetButton,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                service.dp(suggestionHeightDp),
                Gravity.CENTER
            )
        )
        service.snippetPanel.attach(snippetButton, suggestions)

        // Подсказки занимают всю ширину: кнопок по краям у строки больше нет,
        // все служебные кнопки уехали в верхнюю панель.
        row.addView(content)
        service.suggestionRows.add(row)
        root.addView(row)
        row.post {
            Diag.d(
                "LAYOUT",
                "suggestion row laid out",
                "h" to row.height,
                "screen" to service.screenHeightPx()
            )
        }
        return SuggestionRowParts(row, content, suggestions)
    }

    /**
     * Верхняя панель страницы: буфер обмена, перевод, голос, ответ и стирание.
     *
     * Панель стоит выше строки подсказок: подсказки занимают всю ширину
     * экрана, а кнопки панели живут наверху, как в Яндекс, Microsoft и
     * Google клавиатурах. Стрелка в панели прячет её.
     */
    private fun addToolbarRow(root: LinearLayout, parts: SuggestionRowParts) {
        val row = service.toolbar.buildRow(parts.content, parts.suggestions, parts.row)
        service.toolbarRows.add(row)
        root.addView(row, 0)
    }

    /** Кнопка сниппета в строке подсказок: раскрывает набранный триггер. */
    private fun createSnippetButton(): Button = Button(service).apply {
        text = ""
        contentDescription = service.getString(R.string.snippets_button)
        isAllCaps = false
        textSize = 14f
        minWidth = 0
        minHeight = 0
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(service.dp(8), 0, service.dp(8), 0)
        setTextColor(service.styler.suggestionTextColor(true))
        background = service.styler.makeSuggestionBackground(true)
        backgroundTintList = null
        visibility = View.GONE
    }

    private fun registerKeyEntry(button: Button, spec: KeySpec): KeyEntry {
        val entry = KeyEntry(button, spec)
        service.styler.refreshEntryBackgrounds(entry)
        service.keyEntries.add(entry)
        button.setOnTouchListener { v, event ->
            val handled = service.touchHandler.handleKeyboardTouch(v, event)
            // Эффект нажатия из темы: короткая анимация свойств кнопки.
            // Всё готовое: ни фонов, ни анимаций здесь не создаётся.
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                    service.styler.startPressEffect(entry)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL ->
                    service.styler.endPressEffect(entry)
            }
            handled
        }
        return entry
    }

    /**
     * Единственный способ создать клавишу ряда: стиль (фон, шрифт, цвет)
     * применяется раньше, иконки (глобус, Enter) — после него, поэтому
     * оформление не затирает иконку. У клавиш с иконкой кнопка оборачивается
     * в контейнер с ImageView по центру. Все клавиши одного ряда получают
     * одинаковые LayoutParams: ширина по весу, высота — весь ряд.
     */
    private fun createAndRegisterKey(spec: KeySpec): View {
        val button = createKeyButton(spec)
        registerKeyEntry(button, spec)
        if (spec.type == KeyRole.LANG) {
            val container = withCenteredIcon(button)
            service.styler.applyGlobeIcon(button, spec)
            return container
        }
        if (spec.type == KeyRole.ENTER) {
            val container = withCenteredIcon(button)
            service.styler.applyEnterIcon(button, spec)
            return container
        }
        return button
    }

    /**
     * Клавиша с иконкой: кнопка занимает весь контейнер, поверх неё по
     * центру стоит ImageView 24dp. Иконка — отдельный view, а не спан в
     * тексте: стайлер после применения стиля клавиши ставит drawable заново
     * через setImageDrawable и красит через setColorFilter.
     */
    private fun withCenteredIcon(button: Button): FrameLayout {
        val iconView = ImageView(service).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // Клавиша при нажатии приподнимается по Z: иконка всегда выше.
            translationZ = KeyStyleTuning.GLOW_ELEVATION_PX + 2f
        }
        service.keyIconViews[button] = iconView
        val rowParams = button.layoutParams as LinearLayout.LayoutParams
        button.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        return FrameLayout(service).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                rowParams.width,
                rowParams.height,
                rowParams.weight
            )
            addView(button)
            addView(
                iconView,
                FrameLayout.LayoutParams(
                    service.dp(KEY_ICON_SIZE_DP),
                    service.dp(KEY_ICON_SIZE_DP),
                    Gravity.CENTER
                )
            )
        }
    }

    private fun createKeyButton(spec: KeySpec): Button {
        val button = Button(service).apply {
            text = if (spec.type == KeyRole.SPACE) {
                service.styler.spaceCaption(spec)
            } else {
                spec.label
            }
            isAllCaps = false
            includeFontPadding = false
            setTextColor(service.styler.keyTextColor(spec))
            minWidth = 0
            minHeight = 0
            minimumHeight = 0
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            // Клавиша занимает всю высоту ряда. Ряд может растягиваться на
            // свободное место окна (страница ?123, скрытая панель), поэтому
            // высота клавиши не фиксируется: иначе внутри ряда появились бы
            // пустые полосы над и под клавишами.
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                spec.weight
            )
        }
        // Фон кнопки ставит registerKeyEntry: там он кладётся в кэш ключа.
        service.styler.applyKeyFont(button, spec)
        if (spec.type == KeyRole.LETTER) {
            service.letterButtons.add(button to spec.label)
        }
        if (spec.type == KeyRole.SHIFT) {
            service.shiftButtons.add(button)
        }
        return button
    }
}
