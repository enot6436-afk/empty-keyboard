package com.example.emptykeyboard

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import com.example.emptykeyboard.EmptyKeyboardService.Page
import kotlin.math.abs

/**
 * Параметры нажатия и возврата клавиши.
 *
 * Всё, что влияет на ощущение клавиатуры, собрано здесь: длительности и масштабы
 * подкручиваются в одном месте, не ища их по коду.
 */
internal object KeyPressTuning {
    /** Длительность возврата нажатой клавиши в исходное состояние. */
    const val RELEASE_ANIMATION_MS = 60L

    /** Масштаб нажатой клавиши: ставится мгновенно, без анимации. */
    const val PRESSED_SCALE = 0.95f
}

/**
 * Обработка касаний: нажатие и отпускание клавиш, визуальные эффекты, Shift и служебные клавиши.
 *
 * Порядок в обработчике нажатия фиксированный и целиком синхронный: ввод символа,
 * пузырь, подсветка клавиши, звук и вибрация происходят в одном кадре — в методе
 * [onKeyDown], без post и без задержек. Нажатие применяется мгновенно (акцентная
 * подсветка и масштаб 0.95), возврат длится 60 мс через ViewPropertyAnimator
 * с замедлением. Подсказки, обучение и строка подсказок считаются после кадра
 * отклика — в фоне.
 */
internal class KeyboardTouchHandler(private val service: EmptyKeyboardService) {

    private val activePointers = HashMap<Int, PointerState>()
    private val activeSuggestionPointers = HashMap<Int, SuggestionPointerState>()

    /**
     * Физически нажатые указатели.
     *
     * Корень клавиатуры включает разделение MotionEvent между кнопками,
     * поэтому второй палец приходит отдельным ACTION_DOWN со своим pointerId,
     * а не ACTION_POINTER_DOWN. Набор помнит все пальцы до поднятия каждого:
     * свайп разрешён только при одном нажатом указателе, даже если первый
     * палец уже отменён и убран из [activePointers].
     */
    private val downPointerIds = HashSet<Int>(8)

    /** Счётчики отладки касаний: пишутся через Diag.d("KB"), когда включён переключатель. */
    private var downCount = 0
    private var commitCount = 0
    private var missedCount = 0

    /** Пул состояний касаний: в обработчике нажатия новые объекты не создаются. */
    private val pointerPool = ArrayDeque<PointerState>()

    /** Переиспользуемые снимки активных касаний (без аллокаций в цикле). */
    private val pointerSnapshot = ArrayList<PointerState>(8)
    private val pointerStatesView = ArrayList<PointerState>(8)

    /** Замедление для возврата клавиши: без отскока и пружины. */
    private val releaseInterpolator = DecelerateInterpolator()

    /** Режим «Отладка синхронности»: метки времени от касания и среднее в углу. */
    internal val syncDebug = SyncDebug(service)

    /** Переиспользуемые буферы: в обработчике нажатия массивы не создаются. */
    private val pointerLocation = IntArray(2)
    private val pointerPoint = FloatArray(2)
    private val keyLocation = IntArray(2)
    private val suggestionLocation = IntArray(2)

    /**
     * Геометрия клавиш для модели касаний устарела: пересчитаем её при
     * следующем касании.
     */
    private var geometryDirty = true

    fun handleKeyboardTouch(root: View, event: MotionEvent): Boolean {
        try {
            return handleKeyboardTouchInternal(root, event)
        } catch (t: Throwable) {
            Diag.e("KB", "touch_handler_failed", t)
            resetAllKeyVisuals()
            return true
        }
    }

    private fun handleKeyboardTouchInternal(root: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                cancelAllPointers()
                activeSuggestionPointers.clear()
                service.keyPopup.dismissPopupWindow()
                resetAllKeyVisuals()
                return true
            }
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val pointerId = event.getPointerId(index)
                // Точка отсчёта «Отладки синхронности»: само касание.
                syncDebug.beginPress()
                trackDownPointers(event)
                // Второй палец делает свайп неоднозначным: отменяем активный
                // свайп-кандидат и вводим начатые буквы как обычные тапы.
                if (downPointerIds.size > 1) {
                    cancelSwipePointersForMultitouch()
                }
                // Свайп начинается только при одном нажатом пальце.
                val allowSwipeStart = downPointerIds.size == 1
                // Никаких фильтров: любое нажатие доходит до клавиши и логируется.
                dropStalePointer(pointerId)
                val raw = pointerRaw(root, event, index)
                if (raw == null) {
                    return true
                }
                val entry = findKeyEntryAt(raw[0], raw[1])
                if (entry != null) {
                    logDown(entry, pointerId)
                    pressPointer(pointerId, entry, raw[0], raw[1], allowSwipeStart)
                    return true
                }
                val suggestion = findSuggestionButtonAt(raw[0], raw[1])
                if (suggestion != null) {
                    if (debugTouchEnabled()) {
                        Diag.d("KB", "down_suggestion", "index" to index, "pid" to pointerId)
                    }
                    activeSuggestionPointers[pointerId] = SuggestionPointerState(
                        pointerId = pointerId,
                        button = suggestion,
                        downRawX = raw[0],
                        downRawY = raw[1]
                    )
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePointers.isEmpty() && activeSuggestionPointers.isEmpty()) {
                    return false
                }
                for (state in activePointers.values) {
                    val index = event.findPointerIndex(state.pointerId)
                    if (index < 0) continue
                    val raw = pointerRaw(root, event, index) ?: continue
                    movePointer(state, raw[0], raw[1])
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                val pointerId = event.getPointerId(index)
                // Палец поднят: свайп снова разрешён, только когда не осталось
                // ни одного нажатого указателя в следующем ACTION_DOWN.
                downPointerIds.remove(pointerId)
                val suggestionState = activeSuggestionPointers.remove(pointerId)
                if (suggestionState != null) {
                    val raw = pointerRaw(root, event, index)
                    releaseSuggestionPointer(
                        suggestionState,
                        raw?.get(0) ?: suggestionState.downRawX,
                        raw?.get(1) ?: suggestionState.downRawY
                    )
                    return true
                }
                val state = activePointers.remove(pointerId)
                if (state == null) {
                    return activePointers.isNotEmpty() || activeSuggestionPointers.isNotEmpty()
                }
                val raw = pointerRaw(root, event, index)
                releasePointer(
                    state,
                    raw?.get(0) ?: state.downRawX,
                    raw?.get(1) ?: state.downRawY,
                    isUp = true
                )
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelAllPointers()
                activeSuggestionPointers.clear()
                return true
            }
        }
        return false
    }

    private fun pointerRaw(root: View, event: MotionEvent, pointerIndex: Int): FloatArray? {
        if (event.pointerCount == 0) return null
        val index = if (pointerIndex in 0 until event.pointerCount) pointerIndex else 0
        root.getLocationOnScreen(pointerLocation)
        pointerPoint[0] = pointerLocation[0] + event.getX(index)
        pointerPoint[1] = pointerLocation[1] + event.getY(index)
        return pointerPoint
    }

    /**
     * Освобождает состояние того же pointerId, если UP по нему не пришёл.
     * Само нажатие при этом не отбрасывается: оно обрабатывается как обычно.
     */
    private fun dropStalePointer(pointerId: Int) {
        activePointers.remove(pointerId)?.let { state ->
            releasePointer(state, state.downRawX, state.downRawY, isUp = false)
        }
        activeSuggestionPointers.remove(pointerId)
    }

    private fun findSuggestionButtonAt(rawX: Float, rawY: Float): Button? {
        for (button in service.suggestionButtons) {
            if (!button.isShown || !button.isEnabled ||
                button.width <= 0 || button.height <= 0
            ) {
                continue
            }
            button.getLocationOnScreen(suggestionLocation)
            if (rawX >= suggestionLocation[0] &&
                rawX < suggestionLocation[0] + button.width &&
                rawY >= suggestionLocation[1] &&
                rawY < suggestionLocation[1] + button.height
            ) {
                return button
            }
        }
        return null
    }

    private fun releaseSuggestionPointer(state: SuggestionPointerState, rawX: Float, rawY: Float) {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        val movedBeyondSlop = abs(rawX - state.downRawX) > slop ||
            abs(rawY - state.downRawY) > slop
        if (!movedBeyondSlop) {
            try {
                state.button.performClick()
            } catch (t: Throwable) {
                Diag.e("KB", "suggestion_tap_failed", t)
            }
        }
    }

    private fun pressPointer(
        pointerId: Int,
        entry: KeyEntry,
        rawX: Float,
        rawY: Float,
        allowSwipeStart: Boolean
    ) {
        val spec = entry.spec
        // Считаем только другие пальцы: текущий ещё не добавлен в карту.
        val otherActivePointers = activePointers.size
        val state = obtainPointerState(pointerId, entry, rawX, rawY)
        activePointers[pointerId] = state

        if (spec.type == KeyRole.SPACE) {
            try {
                service.keyPopup.dismissAltPopup()
                state.lastMoveX = rawX
                // Пробел вводится при отпускании: сейчас подсветка и вибрация,
                // звук прозвучит после ввода символа (в onSpaceTap).
                applyPressedState(state)
                service.playVibration()
            } catch (t: Throwable) {
                Diag.e("KB", "space_down_effects_failed", t)
            }
            return
        }

        // Свайп-ввод: буква не вводится сразу, ввод решится по отпусканию.
        if (allowSwipeStart &&
            !service.suggestionsBlocked() &&
            SwipeTouchPolicy.canStartSwipe(
                swipeTypingEnabled = service.swipeTypingEnabled,
                isLetterKey = spec.type == KeyRole.LETTER,
                suggestionsBlocked = service.suggestionsBlocked(),
                otherActivePointers = otherActivePointers
            )
        ) {
            try {
                service.gestures.startLetterGesture(state, rawX, rawY)
                service.lastSpaceTapTime = 0L
                service.keyPopup.dismissAltPopup()
                // Пузырь за пальцем не переезжает: во время свайпа важнее
                // след, а новые окна на каждой букве тормозят жест.
                applyPressedState(state)
                state.popupGestureActive = false
                // Вибрация сразу: отклик на касание не ждёт отпускания.
                // Звук буквы прозвучит, когда буква или слово встанут в поле.
                service.playVibration()
                if (!service.gestures.isPageSymbols1Key(spec)) {
                    service.gestures.scheduleLongPress(state)
                }
            } catch (t: Throwable) {
                Diag.e("KB", "swipe_gesture_start_failed", t)
            }
            return
        }

        try {
            // Ввод символа, пузырь, подсветка, звук и вибрация — в одном кадре,
            // без post и без задержек.
            onKeyDown(state, spec)
            // Попадание по клавише запоминается после ввода: буфер попаданий
            // заполняется, но на скорость ввода это не влияет.
            recordTouch(state)
            if (!service.gestures.isPageSymbols1Key(spec) &&
                spec.type != KeyRole.LANG &&
                spec.type != KeyRole.ENTER
            ) {
                service.gestures.scheduleLongPress(state)
            }
        } catch (t: Throwable) {
            Diag.e("KB", "key_down_failed", t, "role" to spec.type.name)
        }
    }

    /**
     * Нажатие клавиши: весь отклик в одном кадре.
     *
     * Порядок фиксированный и без задержек: ввод символа в поле, пузырь
     * (setText, сдвиг, видимость), подсветка клавиши, звук (SoundPool,
     * сэмплы уже загружены), вибрация (готовый эффект). Всё, что дольше
     * пары миллисекунд — подсказки, обучение, строка подсказок, — уходит
     * в фон после этого кадра (см. InputActions и SuggestionPipeline).
     */
    private fun onKeyDown(state: PointerState, spec: KeySpec) {
        // 1. Ввод: символ уходит в поле первым.
        applyKeyAction(state)
        logCommit(spec)
        service.lastSpaceTapTime = 0L
        syncDebug.markCommit()

        service.keyPopup.dismissAltPopup()

        // 2–3. Пузырь и подсветка: без анимации появления, до отрисовки кадра.
        applyPressedState(state)
        syncDebug.markPopup()

        // 4–5. Звук и вибрация: без создания объектов на нажатии.
        val kind = keySoundKindFor(spec)
        service.playKeySound(kind, spec.type == KeyRole.LETTER)
        syncDebug.markSound()
        service.playVibration()
        syncDebug.markVibrate()
    }

    /**
     * Нажатие: мгновенно ставим эффект выбранного стиля.
     *
     * Пузырь идёт перед подсветкой и ставится без анимации появления.
     * Эффекты «волна», «искры» и «след» рисуются наложением ([KeyFx]):
     * они не трогают кнопку и не задерживают ввод. Подсветка и пузырь
     * меняют только свойства кнопки, всё ставится в кадре.
     */
    private fun applyPressedState(state: PointerState) {
        val button = state.entry.button
        val spec = state.entry.spec
        val style = service.animationStyle

        Diag.d(
            "FX", "applied",
            "style" to style,
            "role" to spec.type.name,
            "pid" to state.pointerId
        )

        state.popupGestureActive = style == KeyboardAnimationStyles.POPUP && isPopupKey(spec)
        if (state.popupGestureActive) {
            service.keyPopup.showPopup(button)
        } else {
            service.keyPopup.dismissPopupWindow()
        }

        // Перед любыми изменениями отменяем анимацию прошлого нажатия.
        button.animate().cancel()

        when (style) {
            KeyboardAnimationStyles.NONE -> {
                // Без анимации: только ввод.
                button.scaleX = 1f
                button.scaleY = 1f
                button.alpha = 1f
            }
            KeyboardAnimationStyles.WAVE,
            KeyboardAnimationStyles.SPARKS,
            KeyboardAnimationStyles.TRAIL -> {
                // Круг, частицы и линия рисуются наложением поверх клавиш:
                // кнопка не меняется, ввод не ждёт.
                service.keyFx.press(style, state.pointerId, state.entry, state.downRawX, state.downRawY)
            }
            KeyboardAnimationStyles.POP -> {
                // Масштаб: глубина 0.92 при полной интенсивности, мгновенно.
                val depth = 1f - 0.08f * service.fxIntensityOf(style) / 100f
                button.scaleX = depth
                button.scaleY = depth
                button.alpha = 1f
            }
            else -> {
                // Пузырь и подсветка: мгновенный фон keyFillPressed и
                // свечение цветом акцента, возврат за 60 мс.
                applyPressedBackground(state)
                button.scaleX = KeyPressTuning.PRESSED_SCALE
                button.scaleY = KeyPressTuning.PRESSED_SCALE
                button.alpha = 1f
            }
        }
    }

    private fun applyPressedBackground(state: PointerState) {
        val pressed = state.entry.backgroundPressed
        state.entry.button.background =
            pressed ?: service.styler.makeKeyBackground(state.entry.spec, true)
    }

    private fun applyKeyAction(state: PointerState) {
        val spec = state.entry.spec
        when (spec.type) {
            KeyRole.SHIFT -> {
                handleShiftPress()
                state.entry.button.background =
                    state.entry.backgroundPressed ?: service.styler.makeKeyBackground(spec, true)
            }
            KeyRole.LANG -> {
                // Нажатие решается по отпусканию: короткое — смена языка,
                // долгое — выбор раскладки системы.
                service.gestures.startLanguageKeyLongPress(state)
            }
            KeyRole.SERVICE -> {
                if (service.gestures.isPageSymbols1Key(spec)) {
                    service.gestures.startPageKeyLongPress(state)
                } else {
                    val pageAction = spec.action == KeyActions.PAGE_LETTERS ||
                        spec.action == KeyActions.PAGE_SYMBOLS2 ||
                        (!spec.action.isEmpty() &&
                            spec.action.startsWith("page_"))
                    if (pageAction) {
                        resetButtonVisual(state.entry)
                    }
                    handleServiceKey(spec)
                }
            }
            KeyRole.ENTER -> service.gestures.startEnterKeyLongPress(state)
            else -> service.inputActions.commitKey(spec)
        }
    }

    /**
     * Попадание по буквенной клавише: координаты относительно её центра.
     *
     * Заполняется уже после ввода символа, поэтому ввод не замедляется.
     */
    fun recordTouch(state: PointerState) {
        try {
            val spec = state.entry.spec
            if (spec.type != KeyRole.LETTER) return
            refreshGeometryIfNeeded()
            val button = state.entry.button
            if (button.width <= 0 || button.height <= 0) return
            val letter = letterOf(spec) ?: return
            button.getLocationOnScreen(keyLocation)
            service.touchModel.record(
                letter,
                keyLocation[0] + button.width / 2f,
                keyLocation[1] + button.height / 2f,
                button.width.toFloat(),
                button.height.toFloat(),
                state.downRawX,
                state.downRawY
            )
            // Поиск по шумовому каналу уходит в фон: он считает, какое
            // слово лучше объясняет попадания пальца.
            service.suggestionEngine.scheduleTouchSearch()
        } catch (t: Throwable) {
            Diag.e("KB", "touch_record_failed", t)
        }
    }

    /**
     * Геометрия буквенных клавиш для модели касаний: центры и размеры.
     *
     * Пересчитывается, когда клавиатура перестроена, сменилась страница или
     * язык: при следующем касании.
     */
    private fun refreshGeometryIfNeeded() {
        if (!geometryDirty) return
        geometryDirty = false
        val model = service.touchModel
        for (entry in service.keyEntries) {
            val spec = entry.spec
            if (spec.type != KeyRole.LETTER) continue
            val button = entry.button
            if (!button.isShown || button.width <= 0 || button.height <= 0) continue
            val letter = letterOf(spec) ?: continue
            button.getLocationOnScreen(keyLocation)
            model.updateGeometry(
                letter,
                keyLocation[0] + button.width / 2f,
                keyLocation[1] + button.height / 2f,
                button.width.toFloat(),
                button.height.toFloat()
            )
        }
    }

    /** Буква клавиши: та, что попадает в поле. */
    private fun letterOf(spec: KeySpec): Char? {
        val letter = spec.output.ifEmpty { spec.label }
        if (letter.length != 1) return null
        val char = letter[0]
        return if (char.isLetter()) char.lowercaseChar() else null
    }

    /** Клавиатура перестроена или сменилась ориентация: геометрия протухла. */
    fun invalidateGeometry() {
        geometryDirty = true
        // Геометрия клавиш нужна и свайп-вводу: он строит по ней путь слова.
        service.swipeEngine.invalidateGeometry()
    }

    private fun movePointer(state: PointerState, rawX: Float, rawY: Float) {
        // Панель вариантов ведёт палец: пока она показана для этого касания,
        // остальные жесты (пузырь, свайп) не двигаются.
        if (state.pointerId == service.keyPopup.altPointerId &&
            service.keyPopup.altPopupActive()
        ) {
            service.keyPopup.updateAltSelection(rawX, rawY)
            return
        }
        // Палец сошёл с клавиши до порога: долгое нажатие отменяется, панель
        // не всплывает над чужой клавишей.
        if (state.longPressTask != null && state.entry.spec.longPress.isNotEmpty()) {
            val under = findKeyEntryAt(rawX, rawY)
            if (under == null || under !== state.entry) {
                service.gestures.cancelPointerLongPress(state)
            }
        }
        if (state.popupGestureActive) {
            service.keyPopup.updatePopupForMove(rawX, rawY)
        }
        // Палец сошёл с Backspace: автоповтор останавливается. Стирать он и
        // дальше не должен — клавиша уже не под пальцем.
        if (isBackspaceKey(state.entry.spec) && !isInsideEntry(state.entry, rawX, rawY)) {
            service.inputActions.cancelBackspaceRepeat("палец сошёл с кнопки")
        }
        // След пальца: линия рисуется наложением, пока палец движется.
        // Во время свайп-жеста у следа своя линия, наложение не рисует.
        if (service.animationStyle == KeyboardAnimationStyles.TRAIL && !state.swipeGesture) {
            service.keyFx.move(KeyboardAnimationStyles.TRAIL, state.pointerId, rawX, rawY)
        }
        if (state.entry.spec.type == KeyRole.SPACE) {
            service.gestures.handleSpaceMove(state, rawX)
        }
        if (state.swipeGesture) {
            service.gestures.moveLetterGesture(state, rawX, rawY)
        }
    }

    private fun releasePointer(state: PointerState, rawX: Float, rawY: Float, isUp: Boolean) {
        val button = state.entry.button
        val spec = state.entry.spec
        // Панель вариантов этого касания: отпускание вводит выбранный вариант
        // вместо набранной буквы, отмена касания просто закрывает панель.
        if (service.keyPopup.altPopupActive() &&
            service.keyPopup.altPointerId == state.pointerId
        ) {
            if (isUp) {
                val selected = service.keyPopup.commitAltSelection()
                if (selected != null) {
                    service.inputActions.replaceLastCharWith(selected)
                }
            } else {
                service.keyPopup.dismissAltPopup()
            }
        }
        service.gestures.cancelPointerLongPress(state)
        service.gestures.finishPageKeyLongPress(state, isUp)
        service.gestures.finishLanguageKeyLongPress(state, isUp)
        service.gestures.finishEnterKeyLongPress(state, isUp)

        val style = service.animationStyle

        // Перед запуском анимации всегда отменяем предыдущую.
        button.animate().cancel()
        when (style) {
            KeyboardAnimationStyles.WAVE,
            KeyboardAnimationStyles.SPARKS,
            KeyboardAnimationStyles.TRAIL,
            KeyboardAnimationStyles.NONE -> {
                // Кнопка не менялась или эффект рисует наложение:
                // свойства возвращаются мгновенно.
                button.scaleX = 1f
                button.scaleY = 1f
                button.alpha = 1f
            }
            else -> {
                // Возврат за 60 мс: замедление, без отскока и пружины.
                button.animate()
                    .scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(KeyPressTuning.RELEASE_ANIMATION_MS)
                    .setInterpolator(releaseInterpolator)
                    .start()
            }
        }
        // Фон возвращаем сразу: анимировать цвет фона здесь не нужно.
        button.background = state.entry.backgroundNormal ?: service.styler.makeKeyBackground(spec, false)
        // Наложение: волна и искры стираются, след затухает, подсветка
        // оставляет послесвечение на 60 мс.
        service.keyFx.release(style, state.pointerId, state.entry)

        if (isUp) {
            // Пузырь прячем только когда отпущен последний палец.
            if (activePointers.isEmpty()) {
                service.keyPopup.dismissPopupSoon()
            }
        } else {
            service.keyPopup.dismissPopupWindow()
        }
        if (spec.type == KeyRole.SPACE) {
            if (isUp) {
                service.gestures.finishSpaceGesture(state, rawX)
            } else {
                service.lastSpaceTapTime = 0L
            }
        }
        if (spec.type == KeyRole.LETTER && state.swipeGesture) {
            // Свайп-ввод: по отпусканию решается, встанет буква или слово.
            service.gestures.finishLetterGesture(state, rawX, rawY, isUp)
        }
        if (isBackspaceKey(spec)) {
            // Отпускание и отмена касания останавливают автоповтор: иначе
            // он стирал бы дальше, уже без пальца на клавише.
            val reason = if (isUp) "отпускание" else "отмена касания"
            Diag.d(InputActions.TAG_BS, "backspace_key", "reason" to reason)
            service.inputActions.stopBackspace(reason)
        }
        recyclePointerState(state)
    }

    private fun obtainPointerState(
        pointerId: Int,
        entry: KeyEntry,
        rawX: Float,
        rawY: Float
    ): PointerState {
        val state = pointerPool.removeFirstOrNull() ?: PointerState()
        state.reset(pointerId, entry, rawX, rawY, SystemClock.uptimeMillis())
        return state
    }

    private fun recyclePointerState(state: PointerState) {
        state.longPressTask = null
        if (pointerPool.size < MAX_POOLED_POINTERS) {
            pointerPool.addLast(state)
        }
    }

    fun clearSuggestionPointers() {
        activeSuggestionPointers.clear()
    }

    fun activePointerStates(): List<PointerState> {
        pointerStatesView.clear()
        pointerStatesView.addAll(activePointers.values)
        return pointerStatesView
    }

    /**
     * Запоминает все указатели текущего события: при разделении MotionEvent
     * их по одному, при обычном событии — сразу весь набор.
     */
    private fun trackDownPointers(event: MotionEvent) {
        for (index in 0 until event.pointerCount) {
            downPointerIds.add(event.getPointerId(index))
        }
    }

    private fun activeSwipePointerCount(): Int {
        var count = 0
        for (state in activePointers.values) {
            if (state.swipeGesture) count++
        }
        return count
    }

    /**
     * Второй палец отменил свайп: вводим начатые буквы и очищаем путь.
     *
     * Отмена не должна оставлять долгое нажатие, попап или след свайпа.
     * Буквы, которые уже ждали отпускания, попадают в поле как обычные тапы.
     */
    private fun cancelSwipePointersForMultitouch() {
        pointerSnapshot.clear()
        pointerSnapshot.addAll(activePointers.values)
        for (state in pointerSnapshot) {
            if (!state.swipeGesture) continue
            activePointers.remove(state.pointerId)
            service.gestures.cancelSwipeGestureAsTap(state)
            recyclePointerState(state)
        }
        pointerSnapshot.clear()
    }

    fun cancelAllPointers() {
        downPointerIds.clear()
        pointerSnapshot.clear()
        pointerSnapshot.addAll(activePointers.values)
        activePointers.clear()
        for (state in pointerSnapshot) {
            releasePointer(state, state.downRawX, state.downRawY, isUp = false)
        }
        pointerSnapshot.clear()
        // Отмена касания стирает наложение целиком: волна, искры, след.
        service.keyFx.cancelAll()
    }

    fun resetAllKeyVisuals() {
        for (entry in service.keyEntries) {
            resetButtonVisual(entry)
        }
    }

    fun resetButtonVisual(entry: KeyEntry) {
        try {
            entry.button.animate().cancel()
            entry.button.animate()
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(KeyPressTuning.RELEASE_ANIMATION_MS)
                .setInterpolator(releaseInterpolator)
                .start()
            entry.button.background =
                entry.backgroundNormal ?: service.styler.makeKeyBackground(entry.spec, false)
        } catch (t: Throwable) {
            Diag.e("KB", "reset_key_visual_failed", t)
        }
    }

    fun isPopupKey(spec: KeySpec): Boolean =
        spec.type == KeyRole.LETTER || spec.type == KeyRole.DIGIT

    private fun isBackspaceKey(spec: KeySpec): Boolean =
        spec.action == KeyActions.BACKSPACE ||
            (spec.action.isEmpty() && spec.label == "⌫")

    /**
     * Точка внутри кнопки: палец всё ещё на клавише.
     *
     * Границы берутся у самой кнопки, а не у её ячейки: зазор между
     * клавишами нарисован внутри фона, и касание в нём ещё считается
     * касанием этой клавиши.
     */
    private fun isInsideEntry(entry: KeyEntry, rawX: Float, rawY: Float): Boolean {
        val button = entry.button
        if (!button.isShown || button.width <= 0 || button.height <= 0) return false
        button.getLocationOnScreen(keyLocation)
        return rawX >= keyLocation[0] && rawX < keyLocation[0] + button.width &&
            rawY >= keyLocation[1] && rawY < keyLocation[1] + button.height
    }

    fun findKeyEntryAt(rawX: Float, rawY: Float): KeyEntry? {
        for (entry in service.keyEntries) {
            val button = entry.button
            if (!button.isShown || !button.isEnabled ||
                button.width <= 0 || button.height <= 0
            ) {
                continue
            }
            button.getLocationOnScreen(keyLocation)
            if (rawX >= keyLocation[0] && rawX < keyLocation[0] + button.width &&
                rawY >= keyLocation[1] && rawY < keyLocation[1] + button.height
            ) {
                return entry
            }
        }
        return null
    }

    /**
     * Ближайшая клавиша к точке, если её центр не дальше 0.7 высоты клавиши.
     *
     * Страховка для мёртвых зон: верхнего отступа, боковых краёв и зазоров,
     * которые нарисованы внутри кнопок. Такое касание принадлежит ближайшей
     * клавише, а не теряется между ними.
     */
    fun findNearestKeyEntry(rawX: Float, rawY: Float): KeyEntry? {
        var nearest: KeyEntry? = null
        var nearestDistanceSq = Float.MAX_VALUE
        for (entry in service.keyEntries) {
            val button = entry.button
            if (!button.isShown || !button.isEnabled ||
                button.width <= 0 || button.height <= 0
            ) {
                continue
            }
            button.getLocationOnScreen(keyLocation)
            val centerX = keyLocation[0] + button.width / 2f
            val centerY = keyLocation[1] + button.height / 2f
            val dx = rawX - centerX
            val dy = rawY - centerY
            val distanceSq = dx * dx + dy * dy
            val limit = button.height * NEAREST_KEY_RADIUS_RATIO
            if (distanceSq > limit * limit) continue
            if (distanceSq < nearestDistanceSq) {
                nearestDistanceSq = distanceSq
                nearest = entry
            }
        }
        return nearest
    }

    /** Координаты касания на экране: те же, что использует обработчик кнопки. */
    fun rawPoint(root: View, event: MotionEvent, pointerIndex: Int): FloatArray? =
        pointerRaw(root, event, pointerIndex)

    /** Промах мимо клавиш: засчитывается вместе с ближайшей найденной клавишей. */
    fun logMissedTouch(rawX: Float, rawY: Float, nearest: KeyEntry?) {
        if (!debugTouchEnabled()) return
        missedCount++
        Diag.d("KB", "missed_touch", "n" to missedCount, "x" to rawX.toInt(), "y" to rawY.toInt(), "hasNearest" to (nearest != null))
    }

    /**
     * Нажатие в мёртвой зоне: обработчик вызывается напрямую для ближайшей
     * клавиши. Дальнейшие MOVE/UP по этому pointerId приходят в корневой
     * обработчик и обрабатываются как обычное касание.
     */
    fun handleMissedKeyDown(root: View, event: MotionEvent, entry: KeyEntry): Boolean {
        return try {
            val index = event.actionIndex
            val pointerId = event.getPointerId(index)
            // Точка отсчёта «Отладки синхронности»: само касание.
            syncDebug.beginPress()
            trackDownPointers(event)
            if (downPointerIds.size > 1) {
                cancelSwipePointersForMultitouch()
            }
            val allowSwipeStart = downPointerIds.size == 1
            dropStalePointer(pointerId)
            val raw = pointerRaw(root, event, index) ?: return false
            logDown(entry, pointerId)
            pressPointer(pointerId, entry, raw[0], raw[1], allowSwipeStart)
            true
        } catch (t: Throwable) {
            Diag.e("KB", "miss_touch_log_failed", t)
            resetAllKeyVisuals()
            true
        }
    }

    private fun debugTouchEnabled(): Boolean =
        try {
            service.prefs.getBoolean(PREF_DEBUG_TOUCH, false)
        } catch (_: Throwable) {
            false
        }

    private fun logDown(entry: KeyEntry, pointerId: Int) {
        if (!debugTouchEnabled()) return
        downCount++
        Diag.d("KB", "key_down", "n" to downCount, "role" to entry.spec.type.name, "pid" to pointerId)
    }

    private fun logCommit(spec: KeySpec) {
        if (!debugTouchEnabled()) return
        commitCount++
        Diag.d("KB", "key_commit", "n" to commitCount, "role" to spec.type.name)
    }

    private fun handleServiceKey(spec: KeySpec) {
        when {
            isBackspaceKey(spec) -> startBackspaceKey()
            spec.action == KeyActions.PAGE_SYMBOLS1 -> service.changePage(Page.SYMBOLS_1)
            spec.action == KeyActions.PAGE_LETTERS -> service.changePage(Page.LETTERS)
            spec.action == KeyActions.PAGE_SYMBOLS2 -> service.changePage(Page.SYMBOLS_2)
            spec.action == KeyActions.LANGUAGE -> service.toggleLanguage()
            spec.label == "⌫" -> startBackspaceKey()
            spec.label == "?123" -> service.changePage(Page.SYMBOLS_1)
            spec.label == "АБВ" -> service.changePage(Page.LETTERS)
            spec.label == "=\\<" -> service.changePage(Page.SYMBOLS_2)
            else -> {
                val label = spec.output.ifEmpty { spec.label }
                val ic = service.currentInputConnection
                val punctuation = label in setOf(".", ",", "!", "?", ";", ":")
                if (ic != null && punctuation && service.inputActions.tryAutocorrect(ic, label)) {
                    service.suggestionEngine.updateSuggestions()
                } else {
                    service.inputActions.commitKey(spec)
                }
            }
        }
    }

    /**
     * Нажата клавиша Backspace.
     *
     * Само стирание и автоповтор живут в [InputActions]: отсюда в журнал
     * попадает только само нажатие, чтобы по нему было видно, что кнопка
     * нажата и что это было именно нажатие, а не повтор.
     */
    private fun startBackspaceKey() {
        Diag.d(InputActions.TAG_BS, "backspace_pressed")
        service.inputActions.startBackspace()
    }

    fun handleShiftPress() {
        val now = SystemClock.uptimeMillis()
        if (service.capsLock) {
            service.capsLock = false
            service.shiftOnce = false
        } else if (now - service.lastShiftPressTime <= 300L) {
            service.capsLock = true
            service.shiftOnce = false
        } else {
            service.shiftOnce = true
        }
        service.lastShiftPressTime = now
        updateShiftVisual()
    }

    fun updateShiftVisual() {
        val active = service.shiftActive
        for (entry in service.keyEntries) {
            val spec = entry.spec
            if (spec.type == KeyRole.LETTER || spec.shiftLabel.isNotEmpty()) {
                entry.button.text = if (active && spec.shiftLabel.isNotEmpty()) {
                    spec.shiftLabel
                } else {
                    spec.label
                }
            }
        }
        for (entry in service.keyEntries) {
            if (entry.spec.type != KeyRole.SHIFT) continue
            // Фон и подпись Shift зависят от состояния: при нажатии клавиша
            // становится акцентной, и текст пересчитывается под новый фон.
            service.styler.refreshEntryBackgrounds(entry)
            entry.button.setTextColor(service.styler.keyTextColor(entry.spec))
            entry.button.paintFlags = if (service.shiftActive) {
                entry.button.paintFlags or Paint.UNDERLINE_TEXT_FLAG
            } else {
                entry.button.paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
            }
        }
    }

    companion object {
        /** Размер пула состояний касаний. */
        const val MAX_POOLED_POINTERS = 12

        /** Радиус мёртвой зоны вокруг центра клавиши в долях её высоты. */
        const val NEAREST_KEY_RADIUS_RATIO = 0.7f
    }
}

/**
 * Режим «Отладка синхронности»: измеряет время от касания до каждого шага
 * отклика — ввода символа, пузыря, звука и вибрации — и показывает среднее
 * в углу клавиатуры.
 *
 * Метки ставятся прямо в обработчике нажатия через System.nanoTime, цена
 * измерения — пара вызовов. Итог каждого нажатия пишется через Diag.d("SYNC"),
 * среднее время всей цепочки рисуется в правом нижнем углу клавиатуры.
 */
internal class SyncDebug(private val service: EmptyKeyboardService) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = service.dp(11).toFloat()
        color = 0xB3FFFFFF.toInt()
        setShadowLayer(2f, 0f, 1f, 0xFF000000.toInt())
        textAlign = Paint.Align.RIGHT
    }

    /** Корень, к которому приписан значок: клавиатура перестроена — приписываем заново. */
    private var attachedRoot: View? = null

    private var pressStart = 0L
    private var commitAt = 0L
    private var popupAt = 0L
    private var soundAt = 0L
    private var vibrateAt = 0L

    private var pressCount = 0L
    private var commitSum = 0L
    private var popupSum = 0L
    private var soundSum = 0L
    private var vibrateSum = 0L

    /** Включение и выключение режима: показывает или убирает значок в углу. */
    fun setEnabled(enabled: Boolean) {
        if (!enabled) {
            detach()
            return
        }
        attachIfNeeded()
    }

    /** Значок висит на текущем корне: после пересборки клавиатуры приписывается заново. */
    fun attachIfNeeded() {
        val root = service.keyboardRoot ?: return
        if (attachedRoot === root) return
        detach()
        try {
            root.overlay.add(this)
            setBounds(0, 0, root.width, root.height)
            attachedRoot = root
        } catch (_: Throwable) {
        }
    }

    private fun detach() {
        val root = attachedRoot ?: return
        attachedRoot = null
        try {
            root.overlay.remove(this)
        } catch (_: Throwable) {
        }
    }

    /** Начало касания: точка отсчёта всех шагов. */
    fun beginPress() {
        if (!service.syncDebugEnabled) return
        attachIfNeeded()
        pressStart = System.nanoTime()
        commitAt = 0L
        popupAt = 0L
        soundAt = 0L
        vibrateAt = 0L
    }

    /** Символ введён в поле. */
    fun markCommit() {
        if (!measuring()) return
        commitAt = System.nanoTime()
    }

    /** Пузырь и подсветка клавиши поставлены. */
    fun markPopup() {
        if (!measuring()) return
        popupAt = System.nanoTime()
    }

    /** Звук отправлен в SoundPool. */
    fun markSound() {
        if (!measuring()) return
        soundAt = System.nanoTime()
    }

    /** Вибрация отправлена вибратору: последний шаг, пишем итог нажатия. */
    fun markVibrate() {
        if (!measuring()) return
        vibrateAt = System.nanoTime()
        pressCount++
        commitSum += elapsed(commitAt)
        popupSum += elapsed(popupAt)
        soundSum += elapsed(soundAt)
        vibrateSum += elapsed(vibrateAt)
        Diag.d(
            "SYNC", "timing",
            "commit" to step(commitAt),
            "popup" to step(popupAt),
            "sound" to step(soundAt),
            "vibrate" to step(vibrateAt),
            "avgMs" to fmt(vibrateSum / pressCount),
            "pressN" to pressCount
        )
        invalidateSelf()
    }

    private fun measuring(): Boolean =
        service.syncDebugEnabled && pressStart != 0L

    /** Микросекунды от касания до шага; шага не было — ноль. */
    private fun elapsed(at: Long): Long =
        if (at == 0L) 0L else (at - pressStart) / 1_000

    /** Шаг в строке лога: микросекунды от касания или «-», если шага не было. */
    private fun step(at: Long): String {
        if (at == 0L) return "-"
        return ((at - pressStart) / 1_000L).toString() + "µs"
    }

    /** Среднее в миллисекундах с одним знаком после запятой. */
    private fun fmt(usAverage: Long): String =
        (usAverage / 1000L).toString() + "." + (usAverage % 1000L / 100L).toString()

    override fun draw(canvas: Canvas) {
        if (pressCount == 0L) return
        try {
            val pad = service.dp(8).toFloat()
            canvas.drawText(
                "SYNC " + fmt(vibrateSum / pressCount) + " мс",
                bounds.width() - pad,
                bounds.height() - pad,
                paint
            )
        } catch (_: Throwable) {
        }
    }

    override fun setAlpha(alpha: Int) {
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
    }

    // getOpacity deprecated с API 29, но остаётся частью контракта Drawable;
    // @Deprecated не ставим, чтобы не расширять deprecated-поверхность класса.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
