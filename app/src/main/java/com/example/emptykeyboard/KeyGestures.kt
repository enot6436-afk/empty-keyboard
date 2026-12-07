package com.example.emptykeyboard

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.inputmethod.InputMethodManager
import kotlin.math.abs

/**
 * Задача долгого нажатия. Объект переиспользуется: Runnable создаётся один раз,
 * а на каждое нажатие меняются только данные задачи.
 */
internal class LongPressTask(private val gestures: KeyGestures) {

    var state: PointerState? = null
    var alternatives: List<String>? = null
    var pageKey = false

    /** Задача клавиши Enter: альтернативное действие долгим нажатием. */
    var enterKey = false

    val runnable = Runnable { fire() }

    fun fire() {
        val currentState = state ?: return
        val currentAlternatives = alternatives
        val isPageKey = pageKey
        val isEnterKey = enterKey
        reset()
        currentState.longPressTask = null
        if (isEnterKey) {
            gestures.onEnterLongPressFired(currentState)
        } else {
            gestures.onLongPressFired(currentState, currentAlternatives, isPageKey)
        }
        gestures.releaseLongPressTask(this)
    }

    fun reset() {
        state = null
        alternatives = null
        pageKey = false
        enterKey = false
    }
}

/**
 * Жесты: долгое нажатие (в т.ч. по клавише смены страницы), свайпы по пробелу
 * и свайп-ввод по буквам.
 */
internal class KeyGestures(private val service: EmptyKeyboardService) {

    private val longPressHandler = Handler(Looper.getMainLooper())
    private var pageKeyPressed = false
    private var pageKeyLongPressFired = false

    private var spaceDownX = 0f
    private var spaceLastMoveX = 0f
    private var spaceDownTime = 0L
    private var spaceSwiping = false
    private var spaceLanguageSwiped = false

    /** Пул задач долгого нажатия: на каждое нажатие новые объекты не создаются. */
    private val longPressPool = ArrayDeque<LongPressTask>()

    /** Кэш вариантов долгого нажатия: список не создаётся заново при каждом нажатии. */
    private val alternativesCache = HashMap<String, List<String>>()

    /** След пальца стирается отдельной задачей: линия не мигает в тот же кадр. */
    private val clearTrailRunnable = Runnable {
        service.swipeEngine.clearTrail()
    }

    fun dispose() {
        longPressHandler.removeCallbacksAndMessages(null)
        service.uiHandler.removeCallbacks(clearTrailRunnable)
        longPressPool.clear()
    }

    fun isPageSymbols1Key(spec: KeySpec): Boolean =
        spec.action == KeyActions.PAGE_SYMBOLS1 ||
            (spec.action.isEmpty() && spec.label == "?123")

    fun scheduleLongPress(state: PointerState) {
        cancelPointerLongPress(state)
        val alternatives = longPressAlternatives(state.entry.spec) ?: return
        val task = obtainLongPressTask()
        task.state = state
        task.alternatives = alternatives
        task.pageKey = false
        state.longPressTask = task
        longPressHandler.postDelayed(task.runnable, service.longPressDelayMs)
    }

    fun cancelPointerLongPress(state: PointerState) {
        val task = state.longPressTask ?: return
        state.longPressTask = null
        longPressHandler.removeCallbacks(task.runnable)
        releaseLongPressTask(task)
    }

    fun cancelLongPress() {
        for (state in service.touchHandler.activePointerStates()) {
            cancelPointerLongPress(state)
        }
    }

    fun startPageKeyLongPress(state: PointerState) {
        cancelPointerLongPress(state)
        state.pageKeyPressed = true
        state.pageKeyLongPressFired = false
        val task = obtainLongPressTask()
        task.state = state
        task.alternatives = null
        task.pageKey = true
        state.longPressTask = task
        longPressHandler.postDelayed(task.runnable, service.longPressDelayMs)
    }

    fun cancelPageKeyLongPress() {
        for (state in service.touchHandler.activePointerStates()) {
            cancelPointerLongPress(state)
        }
    }

    fun finishPageKeyLongPress(
        state: PointerState,
        actionUp: Boolean
    ) {
        if (!isPageSymbols1Key(state.entry.spec)) return
        cancelPointerLongPress(state)
        val fired = state.pageKeyLongPressFired
        val wasPressed = state.pageKeyPressed
        state.pageKeyPressed = false
        state.pageKeyLongPressFired = false
        if (actionUp && wasPressed && !fired) {
            service.touchHandler.resetButtonVisual(state.entry)
            service.changePage(EmptyKeyboardService.Page.SYMBOLS_1)
        }
    }

    /** Клавиша-глобус: долгое нажатие открывает выбор раскладки системы. */
    fun startLanguageKeyLongPress(state: PointerState) {
        cancelPointerLongPress(state)
        state.pageKeyPressed = true
        state.pageKeyLongPressFired = false
        val task = obtainLongPressTask()
        task.state = state
        task.alternatives = null
        task.pageKey = true
        state.longPressTask = task
        longPressHandler.postDelayed(task.runnable, service.longPressDelayMs)
    }

    /**
     * Отпускание глобуса: короткое нажатие переключает язык по кругу,
     * долгое уже открыло выбор раскладки и ничего не меняет.
     */
    fun finishLanguageKeyLongPress(state: PointerState, actionUp: Boolean) {
        if (state.entry.spec.type != KeyRole.LANG) return
        cancelPointerLongPress(state)
        val fired = state.pageKeyLongPressFired
        val wasPressed = state.pageKeyPressed
        state.pageKeyPressed = false
        state.pageKeyLongPressFired = false
        if (actionUp && wasPressed && !fired) {
            service.touchHandler.resetButtonVisual(state.entry)
            try {
                service.toggleLanguage()
            } catch (t: Throwable) {
                Diag.e("KB", "language switch failed", t)
            }
        }
    }

    /**
     * Клавиша Enter: короткое нажатие решается по отпусканию, долгое
     * выполняет альтернативное действие поля.
     */
    fun startEnterKeyLongPress(state: PointerState) {
        cancelPointerLongPress(state)
        state.pageKeyPressed = true
        state.pageKeyLongPressFired = false
        val task = obtainLongPressTask()
        task.state = state
        task.alternatives = null
        task.pageKey = false
        task.enterKey = true
        state.longPressTask = task
        longPressHandler.postDelayed(task.runnable, service.longPressDelayMs)
    }

    /**
     * Отпускание Enter: короткое нажатие выполняет действие поля или ставит
     * перенос строки; долгое уже сделало альтернативу и ничего не меняет.
     */
    fun finishEnterKeyLongPress(state: PointerState, actionUp: Boolean) {
        if (state.entry.spec.type != KeyRole.ENTER) return
        cancelPointerLongPress(state)
        val fired = state.pageKeyLongPressFired
        val wasPressed = state.pageKeyPressed
        state.pageKeyPressed = false
        state.pageKeyLongPressFired = false
        if (actionUp && wasPressed && !fired) {
            service.touchHandler.resetButtonVisual(state.entry)
            service.inputActions.onEnterShortPress()
        }
    }

    /** Долгое нажатие Enter сработало: вибро-тик и альтернативное действие. */
    fun onEnterLongPressFired(state: PointerState) {
        try {
            if (!state.pageKeyPressed || service.destroyed) return
            state.pageKeyLongPressFired = true
            service.touchHandler.resetButtonVisual(state.entry)
            service.playVibration()
            service.inputActions.onEnterLongPress()
        } catch (t: Throwable) {
            Diag.e("KB", "enter long press failed", t)
        }
    }

    internal fun onLongPressFired(
        state: PointerState,
        alternatives: List<String>?,
        isPageKey: Boolean
    ) {
        try {
            if (isPageKey) {
                if (!state.pageKeyPressed || service.destroyed) return
                state.pageKeyLongPressFired = true
                service.touchHandler.resetButtonVisual(state.entry)
                if (state.entry.spec.type == KeyRole.LANG) {
                    // Глобус не открывает системный выбор клавиатуры: иначе
                    // долгое нажатие уводит на другую клавиатуру, и кажется,
                    // что эта сломалась. Долгое нажатие просто меняет язык.
                    try {
                        service.toggleLanguage()
                    } catch (t: Throwable) {
                        Diag.e("KB", "language switch failed", t)
                    }
                    return
                }
                try {
                    service.getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
                } catch (t: Throwable) {
                    Diag.e("KB", "showInputMethodPicker failed", t)
                }
                return
            }
            val currentAlternatives = alternatives ?: return
            // В свайп-режиме буква ещё не введена: вводим её, иначе варианты
            // долгого нажатия заменяли бы несуществующий символ.
            val wasSwipe = state.swipeGesture
            commitPendingLetter(state)
            if (wasSwipe) {
                // Панель ведёт палец дальше: жест свайпа закончен, след стирается.
                state.swipeGesture = false
                service.swipeEngine.cancelGesture()
                clearSwipeTrail()
            }
            state.popupGestureActive = false
            service.touchHandler.resetButtonVisual(state.entry)
            // Вибро-тик в момент порога: отклик удержания перед панелью.
            service.playVibration()
            service.keyPopup.showAltPopup(state.entry.button, currentAlternatives, state.pointerId)
        } catch (t: Throwable) {
            Diag.e("KB", "long press failed", t)
        }
    }

    internal fun releaseLongPressTask(task: LongPressTask) {
        task.reset()
        if (longPressPool.size < MAX_POOLED_LONG_PRESS_TASKS) {
            longPressPool.addLast(task)
        }
    }

    private fun obtainLongPressTask(): LongPressTask =
        longPressPool.removeFirstOrNull() ?: LongPressTask(this)

    /**
     * Варианты долгого нажатия: только из раскладки, поле longPress.
     *
     * Нет вариантов — задача не ставится: удержание не открывает панель
     * и не печатает повторно. Выключенные в настройках символы на клавишах
     * убирают и панель.
     */
    private fun longPressAlternatives(spec: KeySpec): List<String>? {
        if (!service.keySymbolsEnabled) return null
        if (spec.longPress.isEmpty()) return null
        val cacheKey = "custom:" + spec.id
        alternativesCache[cacheKey]?.let { return it }
        val parsed = spec.longPress
            .split("|")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parsed.isEmpty()) return null
        alternativesCache[cacheKey] = parsed
        return parsed
    }

    fun handleSpaceMove(state: PointerState, rawX: Float) {
        if (state.spaceLanguageSwiped) return
        val dx = rawX - state.downRawX
        val elapsed = SystemClock.uptimeMillis() - state.downTime
        if (!state.spaceSwiping) {
            // Быстрый свайп дальше 80 dp меняет язык, но только пока включена
            // смена языка свайпом; медленное перетаскивание двигает курсор.
            if (service.spaceSwipeLanguageEnabled &&
                abs(dx) > service.dp(80) &&
                elapsed < SPACE_SWIPE_LANGUAGE_MS
            ) {
                switchLanguageBySpaceSwipe(state)
                return
            }
            if (abs(dx) > service.dp(12) && elapsed >= SPACE_SWIPE_LANGUAGE_MS) {
                state.spaceSwiping = true
                service.lastSpaceTapTime = 0L
                service.keyPopup.dismissPopupWindow()
                state.lastMoveX = state.downRawX
            }
        }
        if (state.spaceSwiping) {
            val delta = rawX - state.lastMoveX
            val stepPx = service.dp(18).toFloat()
            val steps = (delta / stepPx).toInt()
            if (steps != 0) {
                service.inputActions.moveCursor(steps)
                state.lastMoveX += steps * stepPx
            }
        }
    }

    fun finishSpaceGesture(state: PointerState, rawX: Float) {
        if (state.spaceLanguageSwiped) return
        val dx = rawX - state.downRawX
        val elapsed = SystemClock.uptimeMillis() - state.downTime
        if (!state.spaceSwiping && service.spaceSwipeLanguageEnabled &&
            abs(dx) > service.dp(80) && elapsed < SPACE_SWIPE_LANGUAGE_MS
        ) {
            switchLanguageBySpaceSwipe(state)
            return
        }
        if (!state.spaceSwiping && abs(dx) > service.dp(12)) {
            state.spaceSwiping = true
            service.lastSpaceTapTime = 0L
            service.keyPopup.dismissPopupWindow()
            state.lastMoveX = state.downRawX
            val delta = rawX - state.lastMoveX
            val stepPx = service.dp(18).toFloat()
            val steps = (delta / stepPx).toInt()
            if (steps != 0) {
                service.inputActions.moveCursor(steps)
                state.lastMoveX += steps * stepPx
            }
        }
        if (state.spaceSwiping) {
            service.suggestionEngine.updateSuggestions()
        } else {
            service.inputActions.onSpaceTap(state.downTime)
        }
    }

    fun resetGestureState() {
        spaceSwiping = false
        spaceLanguageSwiped = false
        pageKeyPressed = false
        pageKeyLongPressFired = false
        service.swipeEngine.cancelGesture()
    }

    // --- Свайп-ввод ------------------------------------------------------------

    /**
     * Начало жеста по букве: буква не вводится сразу.
     *
     * В свайп-режиме нельзя ввести букву при нажатии: палец может пойти
     * дальше по другим буквам, и тогда в поле должна встать не буква, а
     * слово. Поэтому ввод отложен до отпускания.
     */
    fun startLetterGesture(state: PointerState, rawX: Float, rawY: Float) {
        state.swipeGesture = true
        state.letterCommitted = false
        service.swipeEngine.beginGesture(rawX, rawY)
    }

    /**
     * Палец идёт по буквам: пишется след и считаются пройденные клавиши.
     */
    fun moveLetterGesture(state: PointerState, rawX: Float, rawY: Float) {
        if (!state.swipeGesture) return
        service.swipeEngine.moveGesture(rawX, rawY)
        // Жест стал свайпом: долгое нажатие больше не сработает.
        if (service.swipeEngine.isSwipeSoFar()) {
            cancelPointerLongPress(state)
        }
    }

    /**
     * Отпускание: короткое касание вводит букву, длинный путь — слово.
     *
     * Слово свайпа вводится по отпусканию: кандидаты находит фон, а лучший
     * ставит конвейер подсказок.
     */
    fun finishLetterGesture(state: PointerState, rawX: Float, rawY: Float, isUp: Boolean) {
        if (!state.swipeGesture) return
        val gesture = if (isUp) service.swipeEngine.endGesture(rawX, rawY) else null
        clearSwipeTrail()
        if (!isUp) {
            state.swipeGesture = false
            service.swipeEngine.cancelGesture()
            return
        }
        if (state.letterCommitted) {
            state.swipeGesture = false
            return
        }
        if (gesture != null) {
            state.swipeGesture = false
            service.suggestionEngine.submitSwipe(gesture)
            return
        }
        // Короткое касание: обычный ввод буквы.
        commitPendingLetter(state)
        state.swipeGesture = false
        service.touchHandler.recordTouch(state)
    }

    /**
     * Буква, ждущая ввода: вводится перед долгим нажатием.
     */
    private fun commitPendingLetter(state: PointerState) {
        if (!state.swipeGesture) return
        if (state.letterCommitted) return
        state.letterCommitted = true
        service.inputActions.commitKey(state.entry.spec)
        service.playKeySound(KeySoundKind.LETTER, letterKey = true)
    }

    /**
     * Отмена свайп-жеста: буква вводится как обычное нажатие.
     *
     * Используется при мультитаче: второй палец делает жест неоднозначным,
     * поэтому начатая буква должна попасть в поле сразу, а свайп — исчезнуть.
     */
    fun cancelSwipeGestureAsTap(state: PointerState) {
        if (!state.swipeGesture) return
        cancelPointerLongPress(state)
        commitPendingLetter(state)
        state.swipeGesture = false
        state.popupGestureActive = false
        service.swipeEngine.cancelGesture()
        clearSwipeTrailNow()
        service.keyPopup.dismissPopupWindow()
        service.touchHandler.resetButtonVisual(state.entry)
    }

    /** Стереть след свайпа сразу, без задержки удержания. */
    private fun clearSwipeTrailNow() {
        service.uiHandler.removeCallbacks(clearTrailRunnable)
        service.swipeEngine.clearTrail()
    }

    /**
     * След пальца держится после отпускания совсем недолго: линия исчезает,
     * когда результат уже в поле.
     */
    private fun clearSwipeTrail() {
        service.uiHandler.removeCallbacks(clearTrailRunnable)
        service.uiHandler.postDelayed(clearTrailRunnable, SWIPE_TRAIL_HOLD_MS)
    }

    private fun switchLanguageBySpaceSwipe(state: PointerState) {
        state.spaceLanguageSwiped = true
        state.spaceSwiping = false
        service.lastSpaceTapTime = 0L
        service.keyPopup.dismissPopupWindow()
        service.touchHandler.resetButtonVisual(state.entry)
        service.toggleLanguage()
    }

    companion object {
        /** Быстрый свайп по пробелу: не дольше этого времени, миллисекунды. */
        const val SPACE_SWIPE_LANGUAGE_MS = 300L

        /** Размер пула задач долгого нажатия. */
        const val MAX_POOLED_LONG_PRESS_TASKS = 12

        /** Сколько живёт след пальца после отпускания, миллисекунды. */
        const val SWIPE_TRAIL_HOLD_MS = 220L
    }
}
