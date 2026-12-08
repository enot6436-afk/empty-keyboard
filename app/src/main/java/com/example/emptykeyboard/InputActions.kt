package com.example.emptykeyboard

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import kotlin.math.abs

/**
 * Действия ввода: ввод текста, удаление, Enter, автозаглавная буква, двойной пробел, автозамена.
 */
internal class InputActions(private val service: EmptyKeyboardService) {

    companion object {
        /** Сколько символов поля смотреть при переводе. */
        const val MAX_FIELD_TEXT = 20000

        /** Знаки, которыми заканчивается предложение: после них идёт обучение. */
        private val SENTENCE_MARKS = setOf(".", "!", "?", "…")

        /** Тег журнала удаления: видно, что сделал Backspace и что вернуло поле. */
        const val TAG_DELETE = "KB_DEL"

        /**
         * Тег журнала Backspace.
         *
         * На каждое нажатие пишется: была ли автозамена и какая, сколько
         * символов в локальной копии текста и что именно сделано — откат
         * замены, удаление выделения или deleteSurroundingText.
         */
        const val TAG_BS = "BS"

        /** Через сколько миллисекунд после нажатия начинается автоповтор. */
        const val BACKSPACE_REPEAT_DELAY_MS = 400L

        /**
         * Через сколько миллисекунд повторяется нажатие, если поле ещё
         * не подключено: подключение приходит сразу после показа клавиатуры.
         */
        const val BACKSPACE_RETRY_DELAY_MS = 20L

        /** Интервал первого автоповтора, миллисекунды. */
        const val BACKSPACE_REPEAT_INTERVAL_START_MS = 100L

        /** Минимальный интервал автоповтора, миллисекунды: дальше он не ускоряется. */
        const val BACKSPACE_REPEAT_INTERVAL_MIN_MS = 35L

        /** На сколько миллисекунд автоповтор ускоряется на каждом шаге. */
        const val BACKSPACE_REPEAT_ACCELERATION_MS = 10L

        /** Сколько держать Backspace, прежде чем стираться станут слова. */
        const val BACKSPACE_WORD_DELETE_HOLD_MS = 700L

        /** Сколько символов перед курсором держит локальная копия текста. */
        const val LOCAL_COPY_MAX = 512

        /** Сколько символов перед курсором смотрим, когда стирается слово. */
        const val WORD_LOOKBACK = 64
    }

    /** Отменяемый перевод: исходный текст и его место в поле. */
    private data class TranslationUndo(
        val start: Int,
        val end: Int,
        val original: String,
        val translated: String
    )

    private var translationUndo: TranslationUndo? = null

    /** Текст для перевода: выделенный фрагмент или всё содержимое поля. */
    data class TranslationTarget(val text: String, val start: Int, val end: Int)

    private val repeatHandler = Handler(Looper.getMainLooper())
    private var repeatRunnable: Runnable? = null

    /** Идёт ли автоповтор Backspace: одновременно он может быть только один. */
    private var backspaceRepeatActive = false

    /** Интервал автоповтора на текущем шаге: пока клавишу держат, он ускоряется. */
    private var repeatIntervalMs = BACKSPACE_REPEAT_INTERVAL_START_MS

    /** Время нажатия Backspace: от него отсчитывается порог стирания слов. */
    private var backspacePressTime = 0L

    /**
     * Последняя автозамена: что было набрано и что стоит в поле теперь.
     *
     * Откат делается один раз и только сразу после замены: любой другой ввод
     * или перемещение курсора запись обнуляют, поэтому отката по кругу не
     * выходит.
     */
    private data class AutoReplace(
        /** Слово, которое пользователь набрал. */
        val original: String,
        /** Что стоит в поле после замены: слово вместе с суффиксом. */
        val replacement: String,
        /** Суффикс, который добавила замена: пробел или знак. */
        val suffix: String
    )

    /** Замена, которую ещё можно откатить: null — откатывать нечего. */
    private var lastAutoReplace: AutoReplace? = null

    /**
     * Локальная копия текста перед курсором, которую ведёт сама клавиатура.
     *
     * Нужна, чтобы отличать «пользователь что-то ввёл» от «поле изменили мимо
     * клавиатуры»: смена выделения сверяет копию с полем
     * ([syncLocalCopy]), а при расхождении копия сбрасывается.
     *
     * null — копии нет: поле поменяли не мы, доверять ей нельзя.
     */
    private var localBefore: String? = ""

    fun dispose() {
        repeatHandler.removeCallbacksAndMessages(null)
    }

    /**
     * Поле сменилось или клавиатура скрыта: копия текста и откат замены
     * больше не по адресу.
     */
    fun resetFieldState() {
        localBefore = null
        lastAutoReplace = null
    }

    /**
     * Сверяет локальную копию текста с полем.
     *
     * Вызывается при каждом обновлении выделения: поле могли изменить мимо
     * клавиатуры — курсор сдвинули или текст поправили. При расхождении
     * копия сбрасывается и заводится заново из поля, а откат автозамены
     * обнуляется: поля, которого ждал откат, уже нет.
     *
     * В чувствительном/парольном поле хвост текста не читаем и не храним:
     * локальная копия и откат автозамены очищаются.
     */
    internal fun syncLocalCopy() {
        if (service.isSensitiveInput()) {
            if (localBefore != null || lastAutoReplace != null) {
                localBefore = null
                lastAutoReplace = null
            }
            return
        }
        val ic = service.currentInputConnection ?: return
        val copy = localBefore
        // Сверяем хвост: столько символов, сколько в копии.
        val check = if (copy == null) 1 else maxOf(1, copy.length)
        val actual = service.getTextBeforeCursor(ic, check)
        if (copy != null && actual == copy) return
        val fresh = service.getTextBeforeCursor(ic, LOCAL_COPY_MAX)
        localBefore = fresh
        if (copy != null) {
            Diag.d(TAG_BS, "copy_mismatch_reset", "oldLen" to copy.length, "newLen" to fresh.length)
            lastAutoReplace = null
        }
    }

    /** Дописывает ввод в локальную копию текста перед курсором. */
    private fun localAppend(text: String) {
        if (text.isEmpty()) return
        val copy = localBefore ?: return
        val joined = copy + text
        localBefore = if (joined.length > LOCAL_COPY_MAX) {
            joined.takeLast(LOCAL_COPY_MAX)
        } else {
            joined
        }
    }

    /** Убирает из локальной копии символы, стёртые перед курсором. */
    private fun localDrop(count: Int) {
        if (count <= 0) return
        val copy = localBefore ?: return
        if (count >= copy.length) {
            // Копия короче, чем стёрто: сколько текста осталось, неизвестно.
            localBefore = null
            return
        }
        localBefore = copy.dropLast(count)
    }

    /** Копии больше нет: текст перед курсором изменился неизвестно как. */
    private fun localInvalidate() {
        localBefore = null
    }

    /** Забывает автозамену: любой другой ввод обнуляет откат. */
    private fun clearAutoReplace() {
        if (lastAutoReplace == null) return
        Diag.d(TAG_BS, "autoreplace_cleared")
        lastAutoReplace = null
    }

    /** Длина локальной копии текста для журнала; -1 — копии нет. */
    private fun localLength(): Int = localBefore?.length ?: -1

    private fun hasAutoReplace(): Boolean = lastAutoReplace != null

    /**
     * Останавливает автоповтор Backspace.
     *
     * Вызывается при отпускании клавиши, при отмене касания, когда палец сошёл
     * с кнопки, и при пересборке клавиатуры. Задача повтора снимается целиком,
     * поэтому следующее стирание не придёт от прошлого нажатия.
     */
    fun cancelBackspaceRepeat(reason: String = "отмена") {
        val wasActive = backspaceRepeatActive
        repeatRunnable?.let { repeatHandler.removeCallbacks(it) }
        repeatRunnable = null
        backspaceRepeatActive = false
        if (wasActive) {
            Diag.d(TAG_DELETE, "repeat_stopped", "reason" to reason)
        }
    }

    fun commitKey(spec: KeySpec, allowRetry: Boolean = true) {
        val ic = service.currentInputConnection
        if (ic == null) {
            Diag.d("KB", "commit_skipped_no_ic", "role" to spec.type.name)
            if (allowRetry && !service.destroyed) {
                service.uiHandler.postDelayed({
                    if (!service.destroyed) commitKey(spec, allowRetry = false)
                }, 20L)
            }
            return
        }
        translationUndo = null
        // Обычная буква кончает слово свайпа: его варианты больше не в тему.
        service.suggestionEngine.clearSwipe()
        var text = if (service.shiftActive && spec.shiftLabel.isNotEmpty()) {
            spec.shiftLabel
        } else {
            spec.output.ifEmpty { spec.label }
        }
        if (spec.type == KeyRole.LETTER) {
            if (service.shiftActive || shouldAutoCapitalize(ic)) {
                text = text.uppercase()
            }
        }
        // Конец предложения: учим фразу до того, как точка попадёт в поле.
        if (text in SENTENCE_MARKS) {
            service.suggestionEngine.learnSentenceCompleted()
        }
        commitText(ic, text)
        if (service.shiftOnce && !service.capsLock && spec.type == KeyRole.LETTER) {
            service.shiftOnce = false
            service.touchHandler.updateShiftVisual()
        }
        // Подсказки, обучение и строка подсказок — после кадра отклика: сначала
        // в поле встаёт буква и срабатывают пузырь, подсветка, звук и вибрация,
        // а расчёт подсказок уходит в фон конвейера (SuggestionPipeline).
        service.uiHandler.post {
            if (service.destroyed) return@post
            service.suggestionEngine.updateSuggestions()
            service.snippetPanel.refresh()
        }
    }

    // ---------- Enter ----------

    /** Действие поля: [EditorInfo.imeOptions] и [EditorInfo.IME_MASK_ACTION]. */
    private var enterAction = EditorInfo.IME_ACTION_UNSPECIFIED

    /** Поле запретило выполнять действие Enter'ом: [EditorInfo.IME_FLAG_NO_ENTER_ACTION]. */
    private var enterNoAction = false

    /** Поле многострочное: [InputType.TYPE_TEXT_FLAG_MULTI_LINE]. */
    private var enterMultiline = false

    /** Подпись действия от приложения: [EditorInfo.actionLabel]. */
    private var enterActionLabelText = ""

    /** Своё действие приложения: [EditorInfo.actionId]. */
    private var enterActionId = 0

    /** Пакет приложения текущего поля: только для отладочного лога. */
    private var enterPackage = ""

    /**
     * Чтение действия Enter из EditorInfo.
     *
     * Вызывается при каждом показе клавиатуры до применения темы: стайлер
     * следом обновляет иконку клавиши, и при смене действия она встаёт
     * новая, сам view не пересобирается.
     */
    fun updateEnterState(editorInfo: EditorInfo?) {
        val imeOptions = editorInfo?.imeOptions ?: 0
        val inputType = editorInfo?.inputType ?: 0
        enterAction = imeOptions and EditorInfo.IME_MASK_ACTION
        enterNoAction = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        enterMultiline = inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        enterActionLabelText = editorInfo?.actionLabel?.toString().orEmpty()
        enterActionId = editorInfo?.actionId ?: 0
        enterPackage = editorInfo?.packageName.orEmpty()
        val iconRes = enterIconRes()
        Diag.d(
            "ENTER", "state",
            "action" to enterActionName(),
            "multiline" to enterMultiline,
            "noEnter" to enterNoAction,
            "hasLabel" to enterActionLabelText.isNotEmpty(),
            "hasIcon" to (iconRes != null)
        )
    }

    /** Подпись действия от приложения: она показывается вместо иконки. */
    fun enterLabel(): String = enterActionLabelText

    /**
     * Ресурс векторной иконки Enter по действию поля.
     *
     * Иконка показывает то, что выполнит короткое нажатие: перенос, лупу,
     * самолётик, галочку, «вперёд» или «далее». null — приложение задало
     * свою подпись, на клавише будет она.
     */
    fun enterIconRes(): Int? {
        if (enterActionLabelText.isNotEmpty()) return null
        val action = if (enterSwapActions()) null else shortPressAction()
        return when (action) {
            EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_enter_search
            EditorInfo.IME_ACTION_GO -> R.drawable.ic_enter_go
            EditorInfo.IME_ACTION_SEND -> R.drawable.ic_enter_send
            EditorInfo.IME_ACTION_DONE -> R.drawable.ic_enter_done
            EditorInfo.IME_ACTION_NEXT -> R.drawable.ic_enter_next
            else -> R.drawable.ic_enter_newline
        }
    }

    /** Имя действия для отладочного лога. */
    private fun enterActionName(action: Int = enterAction): String = when (action) {
        EditorInfo.IME_ACTION_SEARCH -> "search"
        EditorInfo.IME_ACTION_GO -> "go"
        EditorInfo.IME_ACTION_SEND -> "send"
        EditorInfo.IME_ACTION_DONE -> "done"
        EditorInfo.IME_ACTION_NEXT -> "next"
        EditorInfo.IME_ACTION_NONE -> "none"
        else -> "unspecified"
    }

    /**
     * Короткое нажатие Enter.
     *
     * В многострочном поле с действием DONE, NONE или UNSPECIFIED ставится
     * перенос строки — клавиатура никогда не закрывается. Действие поля
     * (поиск, «перейти», «отправить», «далее») выполняется, только если
     * поле его не запретило; однострочное DONE выполняется как есть.
     */
    fun onEnterShortPress(allowRetry: Boolean = true) {
        enterPress(isShort = true, allowRetry = allowRetry)
    }

    /**
     * Долгое нажатие Enter: альтернативное действие.
     *
     * Там, где короткое выполняет действие поля, долгое ставит перенос
     * строки. Там, где короткое ставит перенос, долгое по умолчанию тоже
     * ставит перенос, а с настройкой «Enter: переставить действия»
     * выполняет действие поля.
     */
    fun onEnterLongPress() {
        enterPress(isShort = false, allowRetry = true)
    }

    private fun enterPress(isShort: Boolean, allowRetry: Boolean) {
        val ic = service.currentInputConnection
        if (ic == null) {
            if (allowRetry && !service.destroyed) {
                service.uiHandler.postDelayed({
                    if (!service.destroyed) enterPress(isShort, allowRetry = false)
                }, 20L)
            } else {
                logEnterPress(if (isShort) "short" else "long", "no-connection")
            }
            return
        }
        service.suggestionEngine.learnSentenceCompleted()
        val kind = if (isShort) "short" else "long"
        val swap = enterSwapActions()
        val primary = shortPressAction()
        val action = when {
            isShort && !swap -> primary
            !isShort && swap -> primary ?: declaredEnterAction()
            else -> null
        }
        if (action != null) {
            logEnterPress(kind, "branch=action action=${enterActionName(action)}")
            performEnterAction(ic, action)
        } else {
            logEnterPress(kind, "branch=newline")
            sendEnterKeyEvent(ic)
        }
        service.suggestionEngine.updateSuggestions()
    }

    /**
     * Действие короткого нажатия; null — перенос строки.
     *
     * Многострочное поле с DONE, NONE или UNSPECIFIED всегда даёт перенос:
     * короткое нажатие не закрывает клавиатуру. Действия SEND, SEARCH, GO
     * и NEXT выполняются, если поле не запретило их флагом
     * IME_FLAG_NO_ENTER_ACTION. Однострочное DONE выполняется как есть.
     * Своё действие приложения (с подписью и id) выполняется тоже.
     */
    private fun shortPressAction(): Int? {
        if (enterActionLabelText.isNotEmpty() && enterActionId != 0) {
            return if (enterNoAction) null else enterActionId
        }
        return when (enterAction) {
            EditorInfo.IME_ACTION_DONE ->
                if (enterMultiline) null else EditorInfo.IME_ACTION_DONE
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_NEXT ->
                if (enterNoAction) null else enterAction
            else -> null
        }
    }

    /**
     * Действие поля, объявленное приложением, даже если короткое нажатие
     * его не выполняет (многострочный DONE, запрет NO_ENTER_ACTION).
     * Нужно долгому нажатию при включённой перестановке.
     */
    private fun declaredEnterAction(): Int? {
        if (enterActionLabelText.isNotEmpty() && enterActionId != 0) return enterActionId
        return when (enterAction) {
            EditorInfo.IME_ACTION_DONE,
            EditorInfo.IME_ACTION_SEND,
            EditorInfo.IME_ACTION_SEARCH,
            EditorInfo.IME_ACTION_GO,
            EditorInfo.IME_ACTION_NEXT -> enterAction
            else -> null
        }
    }

    /** Действие поля; редактор отказался — запасной Enter клавишей. */
    private fun performEnterAction(ic: InputConnection, action: Int) {
        if (!ic.performEditorAction(action)) {
            sendEnterKeyEvent(ic)
        }
    }

    /** Перенос строки: Enter как нажатие клавиши. */
    private fun sendEnterKeyEvent(ic: InputConnection) {
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }

    /** Настройка «Enter: переставить действия»: короткое и долгое меняются местами. */
    private fun enterSwapActions(): Boolean =
        try {
            service.prefs.getBoolean(PREF_ENTER_SWAP, false)
        } catch (_: Throwable) {
            false
        }

    private fun logEnterPress(kind: String, branch: String) {
        Diag.d(
            "ENTER", "press",
            "kind" to kind,
            "branch" to branch,
            "multiline" to enterMultiline,
            "noEnter" to enterNoAction
        )
    }

    /**
     * Нажатие Backspace: стирает один символ и готовит автоповтор.
     *
     * Стирание происходит сразу, при нажатии: отклик не ждёт. Автоповтор
     * начинается через [BACKSPACE_REPEAT_DELAY_MS] и повторяет стирание, шаг
     * уменьшаясь: пока клавишу держат, стирается быстрее. Повтор всегда
     * один — новое нажатие гасит предыдущий.
     *
     * Backspace стирает символ. Исключение одно: сразу после автозамены
     * (пробелом или знаком) нажатие откатывает её один раз и возвращает
     * набранное слово. Дальше отката нет: следующее нажатие стирает символ,
     * как всегда.
     *
     * Поля нет на долю секунды: сразу после показа клавиатуры подключение
     * к полю может ещё не прийти. Нажатие тогда не теряется — оно
     * повторяется через [BACKSPACE_RETRY_DELAY_MS], как и ввод символа.
     */
    fun startBackspace(allowRetry: Boolean = true) {
        cancelBackspaceRepeat("новое нажатие")
        val ic = service.currentInputConnection
        if (ic == null) {
            Diag.d(TAG_BS, "press_no_ic")
            if (allowRetry && !service.destroyed) {
                service.uiHandler.postDelayed({
                    if (!service.destroyed) startBackspace(allowRetry = false)
                }, BACKSPACE_RETRY_DELAY_MS)
            }
            return
        }
        backspacePressTime = SystemClock.uptimeMillis()
        repeatIntervalMs = BACKSPACE_REPEAT_INTERVAL_START_MS
        Diag.d(TAG_BS, "press", "hasReplace" to hasAutoReplace(), "copyLen" to localLength())
        deleteBackspace(ic, "down")
        startBackspaceRepeat()
    }

    /**
     * Автоповтор Backspace.
     *
     * Первое повторное стирание — через [BACKSPACE_REPEAT_DELAY_MS] после
     * нажатия, дальше с шагом, который уменьшается до
     * [BACKSPACE_REPEAT_INTERVAL_MIN_MS]. Задача одна: одновременно два
     * повтора не ходят, иначе текст стирался бы вдвое быстрее, чем палец
     * держит клавишу.
     */
    private fun startBackspaceRepeat() {
        if (backspaceRepeatActive) return
        backspaceRepeatActive = true
        val runnable = object : Runnable {
            override fun run() {
                if (!backspaceRepeatActive) return
                val ic = service.currentInputConnection
                if (ic == null) {
                    Diag.d(TAG_DELETE, "repeat_stopped_no_ic")
                    cancelBackspaceRepeat("нет подключения")
                    return
                }
                deleteBackspace(ic, "repeat")
                if (!backspaceRepeatActive) return
                // Ускорение: чем дольше держат, тем чаще стирается.
                repeatIntervalMs = (repeatIntervalMs - BACKSPACE_REPEAT_ACCELERATION_MS)
                    .coerceAtLeast(BACKSPACE_REPEAT_INTERVAL_MIN_MS)
                repeatHandler.postDelayed(this, repeatIntervalMs)
            }
        }
        repeatRunnable = runnable
        repeatHandler.postDelayed(runnable, BACKSPACE_REPEAT_DELAY_MS)
        Diag.d(
            TAG_BS, "repeat_start",
            "delayMs" to BACKSPACE_REPEAT_DELAY_MS,
            "intervalMs" to BACKSPACE_REPEAT_INTERVAL_START_MS,
            "wordDeleteAfterMs" to BACKSPACE_WORD_DELETE_HOLD_MS,
            "wordDeleteEnabled" to wordDeleteEnabled()
        )
    }

    /**
     * Настройка «Стирать слова при удержании Backspace».
     *
     * Выключена по умолчанию: удержание стирает по символу, а слова — только
     * когда пользователь сам это разрешил.
     */
    private fun wordDeleteEnabled(): Boolean =
        try {
            service.prefs.getBoolean(PREF_BACKSPACE_DELETE_WORDS, false)
        } catch (_: Throwable) {
            false
        }

    /**
     * Слово свайп-ввода: встаёт в поле по отпусканию пальца.
     *
     * Пробел после него дописывается отдельно; варианты слова остаются
     * в строке подсказок, где их можно выбрать ещё раз.
     */
    fun commitSwipeWord(word: String) {
        if (service.suggestionsBlocked()) return
        val ic = service.currentInputConnection ?: return
        translationUndo = null
        service.lastSpaceTapTime = 0L
        val before = service.getTextBeforeCursor(ic, 200)
        val tokenLength = service.suggestionEngine.currentTokenLength(before)
        val token = if (tokenLength > 0) before.takeLast(tokenLength) else ""
        val address = service.currentInputContext.showsDomains
        val capitalize = !address && (
            service.shiftActive ||
                shouldAutoCapitalize(ic) ||
                token.firstOrNull()?.isUpperCase() == true
            )
        if (tokenLength > 0) {
            deleteBefore(ic, tokenLength)
        }
        val output = if (capitalize) word.replaceFirstChar { it.uppercaseChar() } else word
        commitText(ic, output)
        if (service.shiftOnce && !service.capsLock) {
            service.shiftOnce = false
            service.touchHandler.updateShiftVisual()
        }
        service.playKeySound(KeySoundKind.LETTER, letterKey = true)
        service.suggestionEngine.noteSwipeWord(output)
        service.suggestionEngine.updateSuggestions()
        service.snippetPanel.refresh()
    }

    /**
     * Backspace отпущен: повтор останавливается, подсказки пересчитываются.
     *
     * @param reason почему остановился: отпускание или отмена касания.
     */
    fun stopBackspace(reason: String = "отпускание") {
        cancelBackspaceRepeat(reason)
        val held = if (backspacePressTime == 0L) 0L else SystemClock.uptimeMillis() - backspacePressTime
        Diag.d(TAG_BS, "release", "reason" to reason, "heldMs" to held, "hasReplace" to hasAutoReplace(), "copyLen" to localLength())
        service.snippetPanel.refresh()
        service.suggestionEngine.updateSuggestions()
    }

    fun moveCursor(steps: Int) {
        val ic = service.currentInputConnection ?: return
        // Курсор сдвинулся: текст перед ним изменился, откат автозамены
        // больше не по адресу.
        clearAutoReplace()
        localInvalidate()
        val keyCode = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(abs(steps)) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }

    fun onSpaceTap(downTime: Long) {
        val ic = service.currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        val before = service.getTextBeforeCursor(ic, 1)
        val hadTrailingSpace = before.lastOrNull()?.isWhitespace() == true
        if (now - service.lastSpaceTapTime <= 300L && before == " ") {
            deleteBefore(ic, 1)
            commitText(ic, ". ")
        } else {
            translationUndo = null
            // Раскрытый сниппет не учим: это не пользовательский ввод.
            if (!expandSnippet(ic)) {
                if (!tryAutocorrect(ic)) {
                    commitText(ic, " ")
                }
                if (!hadTrailingSpace) {
                    // Конец слова: учим фразу.
                    service.suggestionEngine.learnWordCompleted()
                }
            }
        }
        service.lastSpaceTapTime = now
        // Слово свайпа закончено пробелом: его варианты больше не нужны.
        service.suggestionEngine.clearSwipe()
        service.suggestionEngine.updateSuggestions()
        service.snippetPanel.refresh()
        // Звук пробела — после ввода символа, а не при нажатии.
        service.playKeySound(KeySoundKind.SPACE, letterKey = false)
        Diag.d("KB", "input_space", "ms" to (SystemClock.uptimeMillis() - downTime))
    }

    /**
     * Раскрытие сниппета по пробелу.
     *
     * Под курсором написан триггер — «;адрес» — он заменяется текстом
     * сниппета, а после него идёт пробел. В полях паролей триггер не
     * раскрывается: там остаётся обычный пробел.
     */
    private fun expandSnippet(ic: InputConnection): Boolean {
        if (service.isSensitiveInput()) return false
        val before = service.getTextBeforeCursor(ic, 200)
        val trigger = SnippetTrigger.triggerOf(before) ?: return false
        val snippet = SnippetTrigger.matches(SnippetStore.list(service), trigger) ?: return false
        val tokenLength = trigger.length + SnippetFiles.PREFIX.length
        deleteBefore(ic, tokenLength)
        translationUndo = null
        val body = service.snippetExpander.expand(snippet.text)
        // Пробел после сниппета ставится, только если его там ещё нет.
        val suffix = if (body.isEmpty()) " " else if (body.last().isWhitespace()) "" else " "
        commitText(ic, body + suffix)
        return true
    }

    /** Вставка раскрытого сниппета в поле ввода. */
    fun applySnippet(text: String) {
        if (service.isSensitiveInput()) return
        val ic = service.currentInputConnection ?: return
        translationUndo = null
        // Триггер сниппета стирает панель, а не клавиатура: сколько текста
        // осталось перед курсором, неизвестно.
        localInvalidate()
        if (text.isNotEmpty()) commitText(ic, text)
        service.suggestionEngine.updateSuggestions()
    }

    fun tryAutocorrect(ic: InputConnection, suffix: String = " "): Boolean {
        if (!service.autocorrectEnabled) return false
        if (service.suggestionsBlocked()) return false
        // В адресе и почтовом адресе слова не исправляются: там не слова.
        if (service.currentInputContext.showsDomains) return false
        val before = service.getTextBeforeCursor(ic, 200)
        if (before.isEmpty() || before.last().isWhitespace()) return false
        val tokenLength = service.suggestionEngine.currentTokenLength(before)
        if (tokenLength < 2) return false
        val token = before.takeLast(tokenLength)
        if (token.any { !it.isLetter() }) return false
        val lang = service.language
        val lower = token.lowercase()
        if (!service.suggestionEngine.matchesLanguage(lower, lang)) return false
        // Слово свайпа не правится: оно и так лучшее из найденных.
        if (service.suggestionEngine.isSwipeWord(lower)) return false
        service.suggestionEngine.ensureDictionaryLoaded()
        // Свои слова пользователя не исправляем. Настоящее слово словаря
        // может быть исправлено по попаданиям пальца, если они убедительнее.
        if (service.suggestionEngine.isUserWord(lower, lang, service.currentInputContext.type)) {
            return false
        }
        // Решение принимает конвейер подсказок: он же решает, что показывать
        // в строке подсказок. Пробел заменяет слово только при высокой
        // уверенности, а Backspace сразу после замены откатывает её один раз.
        val decision = service.suggestionEngine.autocorrectDecision(lower, lang) ?: return false
        val corrected = decision.word
        val output = preserveCase(token, corrected) + suffix
        deleteBefore(ic, tokenLength)
        commitText(ic, output)
        // Замена запоминается: Backspace сразу после неё вернёт набранное
        // слово. Любой другой ввод или перемещение курсора запись обнулят.
        // Если слово не изменилось, откатывать нечего.
        if (corrected.equals(token, ignoreCase = true)) {
            Diag.d(TAG_BS, "autocorrect_noop", "copyLen" to localLength())
            return true
        }
        lastAutoReplace = AutoReplace(
            original = token,
            replacement = output,
            suffix = suffix
        )
        Diag.d(TAG_BS, "autocorrect_applied", "tokenLen" to token.length, "outputLen" to output.length, "copyLen" to localLength())
        return true
    }

    fun replaceLastCharWith(newText: String) {
        val ic = service.currentInputConnection ?: return
        val before = service.getTextBeforeCursor(ic, 1)
        val wasUpper = before.length == 1 && before[0].isUpperCase()
        deleteBefore(ic, 1)
        commitText(ic, if (wasUpper) newText.uppercase() else newText)
        service.suggestionEngine.updateSuggestions()
    }

    /**
     * Нажатие на подсказку.
     *
     * Кнопка показывает подпись, а не само слово: у набранного слова подпись
     * в кавычках. По подписи находится действие: заменить слово, исправить
     * последнее завершённое слово или просто поставить пробел.
     */
    fun applySuggestion(label: String) {
        if (service.suggestionsBlocked()) return
        val ic = service.currentInputConnection ?: return
        val suggestion = service.suggestionEngine.findSuggestion(label)
        if (suggestion != null && suggestion.action == SuggestionAction.INSERT_RESULT) {
            insertExpressionResult(ic, suggestion)
            return
        }
        if (suggestion != null && suggestion.action == SuggestionAction.REPLACE_PREVIOUS) {
            if (replacePreviousWord(ic, suggestion.original, suggestion.word)) return
        }
        // Набранное слово в кавычках: слово уже в поле, нужен только пробел.
        if (suggestion != null && suggestion.action == SuggestionAction.INSERT_SPACE) {
            service.lastSpaceTapTime = 0L
            commitText(ic, " ")
            service.suggestionEngine.learnWordCompleted()
            service.suggestionEngine.updateSuggestions()
            return
        }
        val word = suggestion?.word ?: label
        service.lastSpaceTapTime = 0L
        val before = service.getTextBeforeCursor(ic, 200)
        val tokenLength = service.suggestionEngine.currentTokenLength(before)
        val token = if (tokenLength > 0) before.takeLast(tokenLength) else ""
        val address = service.currentInputContext.showsDomains
        val capitalize = !address && (
            service.shiftActive ||
                shouldAutoCapitalize(ic) ||
                token.firstOrNull()?.isUpperCase() == true
            )
        if (tokenLength > 0) {
            deleteBefore(ic, tokenLength)
        }
        val output = if (capitalize) word.replaceFirstChar { it.uppercaseChar() } else word
        // В адресе после домена пробел не нужен: он ломает ссылку.
        commitText(ic, if (address) output else "$output ")
        if (service.shiftOnce && !service.capsLock) {
            service.shiftOnce = false
            service.touchHandler.updateShiftVisual()
        }
        service.playFeedback()
        service.suggestionEngine.learnWordCompleted()
        service.suggestionEngine.updateSuggestions()
        service.snippetPanel.refresh()
    }

    /**
     * Вставляет результат вычисления вместо набранного выражения.
     *
     * Заменяется только само выражение: «цена 25*4» становится «цена 100».
     * Формат вставки задаёт настройка: либо один результат, либо
     * «25*4=100» — во втором случае видно, как посчитано.
     */
    private fun insertExpressionResult(ic: InputConnection, suggestion: Suggestion) {
        if (service.suggestionsBlocked()) return
        val before = service.getTextBeforeCursor(ic, 200)
        // Длину берём из текста, который сейчас в поле: между расчётом и
        // нажатием текст мог измениться.
        var length = suggestion.spanLength
        val current = ExpressionHints.detect(before)
        if (current != null && current.expression == suggestion.original) {
            length = current.length
        }
        if (length <= 0 || length > before.length) return
        translationUndo = null
        service.lastSpaceTapTime = 0L
        deleteBefore(ic, length)
        val output = if (service.calculatorShowsExpression) {
            "${suggestion.original}=${suggestion.word}"
        } else {
            suggestion.word
        }
        commitText(ic, if (service.calculatorShowsExpression) output else "$output ")
        service.playFeedback()
        service.suggestionEngine.updateSuggestions()
    }

    /**
     * Заменяет последнее завершённое слово (после пробела) исправлением.
     * Так кнопка подсказки возвращает исправление последнего слова.
     */
    private fun replacePreviousWord(
        ic: InputConnection,
        original: String,
        replacement: String
    ): Boolean {
        if (service.suggestionsBlocked()) return false
        val before = service.getTextBeforeCursor(ic, 200)
        if (before.lastOrNull()?.isWhitespace() != true) return false
        val trimmed = before.trimEnd()
        val wordStart = trimmed.indexOfLast { it.isWhitespace() } + 1
        val lastWord = trimmed.substring(wordStart)
        if (lastWord.isEmpty()) return false
        if (original.isNotEmpty() && lastWord.lowercase() != original) return false
        val deleteCount = before.length - wordStart
        if (deleteCount <= 0) return false
        translationUndo = null
        service.lastSpaceTapTime = 0L
        deleteBefore(ic, deleteCount)
        val output = preserveCase(lastWord, replacement)
        commitText(ic, "$output ")
        service.playFeedback()
        service.suggestionEngine.learnWordCompleted()
        service.suggestionEngine.updateSuggestions()
        return true
    }

    /** Вставка текста из буфера обмена в текущее поле ввода. */
    fun pasteText(text: String) {
        if (service.isSensitiveInput()) return
        if (text.isEmpty()) return
        val ic = service.currentInputConnection ?: return
        translationUndo = null
        commitText(ic, text)
        service.suggestionEngine.updateSuggestions()
    }

    /** Вставка распознанного голоса в текущее поле ввода. */
    fun commitVoiceText(text: String) {
        if (service.isSensitiveInput()) return
        if (text.isEmpty()) return
        val ic = service.currentInputConnection ?: return
        commitText(ic, text)
        service.suggestionEngine.updateSuggestions()
    }

    /**
     * Вставка эмодзи из панели.
     *
     * В чувствительном поле вставка запрещена. Пробел не добавляется:
     * пользователь сам решает, что ставить после эмодзи.
     */
    fun insertEmoji(emoji: String) {
        if (service.isSensitiveInput()) return
        val ic = service.currentInputConnection ?: return
        translationUndo = null
        commitText(ic, emoji)
        service.suggestionEngine.updateSuggestions()
    }

    /**
     * Вставка выбранного варианта ответа в текущее поле ввода.
     *
     * Если в поле было выделение, оно заменяется: так ответ встаёт на место
     * сообщения, на которое отвечают.
     */
    fun applyReply(text: String) {
        if (service.isSensitiveInput()) return
        if (text.isEmpty()) return
        val ic = service.currentInputConnection ?: return
        translationUndo = null
        commitText(ic, text)
        service.suggestionEngine.updateSuggestions()
    }

    /**
     * Текст, который нужно перевести: выделенный фрагмент или всё содержимое поля.
     *
     * Возвращает и границы фрагмента, чтобы перевод можно было отменить.
     * Границы считаются в координатах всего поля: выделение — по его началу
     * и концу, а весь текст — от нуля до конца поля.
     */
    fun textForTranslation(): TranslationTarget? {
        if (service.isSensitiveInput()) return null
        val ic = service.currentInputConnection ?: return null
        val extracted = try {
            ic.getExtractedText(null, 0)
        } catch (t: Throwable) {
            Diag.e("KB", "get_extracted_text_failed", t)
            null
        }
        if (extracted != null && extracted.text != null && extracted.startOffset == 0) {
            val whole = extracted.text.toString()
            val start = extracted.selectionStart.coerceIn(0, whole.length)
            val end = extracted.selectionEnd.coerceIn(0, whole.length)
            if (end > start) {
                val fragment = whole.substring(start, end)
                if (fragment.isNotBlank()) return TranslationTarget(fragment, start, end)
            }
            if (whole.isNotBlank()) return TranslationTarget(whole, 0, whole.length)
            return null
        }
        // Поле целиком не отдалось: берём текст до и после курсора.
        val before = service.getTextBeforeCursor(ic, MAX_FIELD_TEXT)
        val after = service.getTextAfterCursor(ic, MAX_FIELD_TEXT)
        val cursor = before.length
        val selected = try {
            ic.getSelectedText(0)?.toString().orEmpty()
        } catch (t: Throwable) {
            Diag.e("KB", "get_selected_text_failed", t)
            ""
        }
        if (selected.isNotEmpty()) {
            return TranslationTarget(selected, cursor, cursor + selected.length)
        }
        val whole = before + after
        if (whole.isBlank()) return null
        return TranslationTarget(whole, 0, whole.length)
    }

    /** Заменяет фрагмент поля переводом и запоминает исходный текст. */
    fun applyTranslation(original: String, translated: String, start: Int, end: Int) {
        if (service.isSensitiveInput()) return
        val ic = service.currentInputConnection ?: return
        translationUndo = TranslationUndo(start, end, original, translated)
        // Курсор встаёт на другое место: текст перед ним теперь другой.
        clearAutoReplace()
        localInvalidate()
        try {
            ic.setSelection(start, end)
        } catch (t: Throwable) {
            Diag.e("KB", "set_selection_failed", t)
        }
        commitText(ic, translated)
        service.suggestionEngine.updateSuggestions()
    }

    /** Возвращает текст, который был в поле до перевода. */
    fun undoTranslation(): Boolean {
        val undo = translationUndo ?: return false
        translationUndo = null
        val ic = service.currentInputConnection ?: return false
        clearAutoReplace()
        localInvalidate()
        try {
            ic.setSelection(undo.start, undo.start + undo.translated.length)
        } catch (t: Throwable) {
            Diag.e("KB", "set_selection_failed", t)
        }
        commitText(ic, undo.original)
        service.suggestionEngine.updateSuggestions()
        return true
    }

    /** Можно ли ещё отменить перевод. */
    fun hasTranslationUndo(): Boolean = translationUndo != null

    /**
     * Стирание Backspace.
     *
     * Порядок один и одинаковый для нажатия и автоповтора:
     *
     * 1. Есть выделение — стирается оно целиком ([InputConnection.commitText]
     *    с пустым текстом).
     * 2. Сразу после автозамены (пробелом или знаком) нажатие откатывает её
     *    один раз и возвращает набранное слово. Откат делается не больше
     *    одного раза: запись снимается здесь, в любом исходе, поэтому отката
     *    по кругу не выходит.
     * 3. Иначе стирается ровно один символ перед курсором: обычный символ
     *    занимает одну единицу UTF-16, эмодзи — две, поэтому стираются обе,
     *    иначе в поле остаётся половина символа. При удержании клавиши и
     *    включённой настройке вместо символа стирается целое слово.
     *
     * Сколько именно стирается, от локальной копии не зависит: число
     * берётся из самого поля. Копия нужна только для отката замены — чтобы
     * убедиться, что поле всё ещё содержит то, что заменили.
     *
     * Незавершённый свайп отменяется: его слово не должно встать в поле
     * после стирания и подменить то, что осталось от слова.
     *
     * @param source откуда стирание: `down` — нажатие, `repeat` — автоповтор.
     */
    private fun deleteBackspace(ic: InputConnection, source: String) {
        // Перевод отменяется: отменять его после стирания значит вернуть
        // прежний текст поверх того, что пользователь уже стёр.
        translationUndo = null
        // Незавершённый свайп: найденное слово не должно встать в поле после
        // стирания.
        service.suggestionEngine.clearSwipe()

        // Выделение: стирается целиком. Список выделенного текста — не
        // главный источник: часть редакторов отдаёт непустую строку и без
        // выделения, и тогда стирание выделения молча ничего не делает.
        // Настоящее выделение подтверждается границами курсора.
        val selected = selectedText(ic)
        if (!selected.isNullOrEmpty()) {
            // Поле, которое не отдаёт извлечённый текст, верим списку
            // выделенного: иначе выделение осталось бы нестираемым.
            val state = readFieldState(ic)
            val realSelection = state == null || state.hasSelection
            if (realSelection) {
                val ok = ic.commitText("", 1)
                // Что осталось перед курсором — неизвестно: выделение могло
                // кончиться и до курсора, и после него.
                localInvalidate()
                clearAutoReplace()
                Diag.d(TAG_BS, "delete_selection", "source" to source, "len" to selected.length, "ok" to ok, "hasReplace" to hasAutoReplace())
                refreshAfterDelete(source)
                return
            }
            Diag.d(TAG_BS, "selection_not_confirmed", "source" to source, "hasReplace" to hasAutoReplace())
        }

        // Откат автозамены: один раз, сразу после неё.
        if (rollbackAutoReplace(ic)) {
            refreshAfterDelete(source)
            return
        }
        // Дальше отката нет: любой другой ввод обнулил бы запись, но и
        // неудавшийся откат тоже.
        clearAutoReplace()

        // Удержание: после порога стираются слова, если это разрешено
        // настройкой. Иначе — по одному символу.
        val wordMode = source == "repeat" &&
            wordDeleteEnabled() &&
            SystemClock.uptimeMillis() - backspacePressTime >= BACKSPACE_WORD_DELETE_HOLD_MS
        val before = service.getTextBeforeCursor(ic, if (wordMode) WORD_LOOKBACK else 2)
        val count = if (wordMode) wordUnits(before) else trailingUnits(before)
        if (count == 0) {
            Diag.d(TAG_BS, "delete_empty", "source" to source, "hasReplace" to hasAutoReplace())
            // Перед курсором пусто: стирать больше нечего, повтор останавливаем.
            // Иначе он крутился бы вхолостую, пока клавишу держат.
            cancelBackspaceRepeat("перед курсором пусто")
            refreshAfterDelete(source)
            return
        }
        val deleted = ic.deleteSurroundingText(count, 0)
        if (deleted) {
            localDrop(count)
            Diag.d(TAG_BS, "delete_surrounding", "source" to source, "count" to count, "ok" to true, "wordMode" to wordMode, "hasReplace" to hasAutoReplace())
        } else {
            // Поле отказало стирать: скорее всего, это composing-регион.
            // Трогаем его только когда он и правда активен.
            localInvalidate()
            val composing = findComposingRegion(ic)
            if (composing != null && composing.isNotEmpty()) {
                val cut = trailingUnits(composing)
                val shortened = composing.substring(0, composing.length - cut)
                val ok = ic.setComposingText(shortened, 1)
                Diag.d(TAG_BS, "delete_composing", "source" to source, "composingLen" to composing.length, "cut" to cut, "ok" to ok)
                if (ok) {
                    refreshAfterDelete(source)
                    return
                }
            }
            // Поле не умеет deleteSurroundingText: шлём клавишу DEL.
            // Так стирают поля, которые не принимают SurroundingText, иначе
            // Backspace в них молча ничего не делал.
            val sent = sendDeleteKeyEvent(ic)
            Diag.d(TAG_BS, "delete_fallback_key", "source" to source, "count" to count, "sent" to sent, "hasReplace" to hasAutoReplace())
        }
        refreshAfterDelete(source)
    }

    /**
     * Стирание клавишей DEL: запасной путь для полей, которые не умеют
     * deleteSurroundingText.
     */
    private fun sendDeleteKeyEvent(ic: InputConnection): Boolean = try {
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
        true
    } catch (t: Throwable) {
        Diag.e(TAG_DELETE, "keycode_del_failed", t)
        false
    }

    /**
     * Откат последней автозамены: возвращает набранное слово.
     *
     * Откат делается один раз: запись снимается здесь, до всякой проверки,
     * поэтому второго отката не будет ни при каких условиях. Проверяется
     * копия текста — если поле изменили мимо клавиатуры, откатывать нечего.
     *
     * Пробел, который поставила замена, не возвращается: иначе слово снова
     * оказалось бы в конце фразы. Знак препинания возвращается: его
     * набрал сам пользователь.
     */
    private fun rollbackAutoReplace(ic: InputConnection): Boolean {
        val replace = lastAutoReplace ?: return false
        // Откат ровно один: запись снимается здесь, в любом исходе.
        lastAutoReplace = null
        val copy = localBefore
        if (copy == null || !copy.endsWith(replace.replacement)) {
            Diag.d(TAG_BS, "rollback_no_match", "copyLen" to localLength(), "replacementLen" to replace.replacement.length)
            return false
        }
        if (!ic.deleteSurroundingText(replace.replacement.length, 0)) {
            localInvalidate()
            Diag.d(TAG_BS, "rollback_delete_failed", "replacementLen" to replace.replacement.length)
            return false
        }
        localBefore = copy.dropLast(replace.replacement.length)
        val suffix = if (replace.suffix.firstOrNull()?.isWhitespace() == true) "" else replace.suffix
        val restored = replace.original + suffix
        commitText(ic, restored)
        Diag.d(TAG_BS, "rollback_done", "originalLen" to replace.original.length, "replacementLen" to replace.replacement.length, "restoredLen" to restored.length, "copyLen" to localLength())
        return true
    }

    /**
     * Стирает текст перед курсором и правит локальную копию.
     *
     * Копия правится по факту: если поле отказало стирать, копии больше нет —
     * сколько текста осталось, неизвестно.
     */
    private fun deleteBefore(ic: InputConnection, count: Int): Boolean {
        if (count <= 0) return false
        val ok = ic.deleteSurroundingText(count, 0)
        if (ok) localDrop(count) else localInvalidate()
        return ok
    }

    /**
     * Сколько единиц UTF-16 занимает слово перед курсором.
     *
     * Пробелы в конце пропускаются: стирается само слово. Слова нет — тогда
     * стираются пробелы. Низший сурогат в начале слова тянет за собой
     * высокую половину пары, иначе в поле осталась бы половина эмодзи.
     */
    private fun wordUnits(text: String): Int {
        var end = text.length
        while (end > 0 && text[end - 1].isWhitespace()) end--
        var start = end
        while (start > 0 && !text[start - 1].isWhitespace()) start--
        if (start == end) {
            // Слова нет — стираются пробелы перед курсором.
            return text.length - end
        }
        if (start > 0 && start < text.length && Character.isLowSurrogate(text[start])) {
            start--
        }
        return end - start
    }

    /**
     * После стирания обновляет строку подсказок.
     *
     * Во время автоповтора строка не трогается: она и так пересчитается при
     * отпускании клавиши, а на каждом шаге повтора это лишний запрос к полю.
     */
    private fun refreshAfterDelete(source: String) {
        if (source != "repeat") {
            service.snippetPanel.refresh()
        }
    }

    /** Выделенный текст поля: null — выделения нет. */
    private fun selectedText(ic: InputConnection): CharSequence? {
        return try {
            ic.getSelectedText(0)
        } catch (t: Throwable) {
            Diag.e(TAG_DELETE, "get_selected_text_failed", t)
            null
        }
    }

    /**
     * Состояние поля: границы выделения и текст.
     *
     * Запрос дорогой (приложение отдаёт весь текст), поэтому он делается
     * только там, где без него не обойтись: при подозрении на выделение.
     */
    private data class FieldState(
        val hasSelection: Boolean,
        val text: String
    )

    /** Состояние поля по извлечённому тексту; null — поле не ответило. */
    private fun readFieldState(ic: InputConnection): FieldState? {
        val extracted = try {
            ic.getExtractedText(null, 0)
        } catch (t: Throwable) {
            Diag.e(TAG_DELETE, "get_extracted_text_failed", t)
            null
        } ?: return null
        val text = extracted.text?.toString().orEmpty()
        return FieldState(
            hasSelection = extracted.selectionEnd > extracted.selectionStart,
            text = text
        )
    }

    /**
     * Composing-регион поля, если он активен и курсор внутри него.
     *
     * Клавиатура сама composing не ставит, но поле могло остаться с ним от
     * другой клавиатуры. Стирание трогает composing только когда он и правда
     * есть: иначе текст трогается обычным способом, без setComposingText.
     */
    private fun findComposingRegion(ic: InputConnection): String? {
        val extracted = try {
            ic.getExtractedText(null, 0)
        } catch (t: Throwable) {
            Diag.e(TAG_DELETE, "get_extracted_text_failed", t)
            null
        } ?: return null
        val text = extracted.text?.toString() ?: return null
        val start = extracted.partialStartOffset
        val end = extracted.partialEndOffset
        if (start < 0 || end <= start || end > text.length) return null
        val cursor = extracted.startOffset + extracted.selectionEnd
        val regionStart = extracted.startOffset + start
        val regionEnd = extracted.startOffset + end
        if (cursor < regionStart || cursor > regionEnd) return null
        return text.substring(start, end)
    }

    /**
     * Сколько единиц UTF-16 занимает последний символ текста.
     *
     * Обычный символ — одна единица, эмодзи — две (суррогатная пара).
     * Возвращает 0, когда текст пуст.
     */
    private fun trailingUnits(text: String): Int {
        if (text.isEmpty()) return 0
        val last = text[text.length - 1]
        // Низший сурогат — вторая половина пары: стереть надо обе.
        if (Character.isLowSurrogate(last) && text.length >= 2) return 2
        return 1
    }

    /** Отправка текста в поле ввода с отладочной отметкой. */
    private fun commitText(ic: InputConnection, text: String) {
        Diag.d("KB", "commit", "len" to text.length)
        ic.commitText(text, 1)
        // Ввод изменил поле: копия текста поправлена, а откат автозамены
        // обнулён — после любого ввода откатывать уже нечего.
        localAppend(text)
        clearAutoReplace()
        // Капсула скопированного текста уступает строку, а буфер
        // перепроверяется в фоне и не чаще раза в 100 мс.
        if (text.isNotEmpty()) {
            service.clipboardPanel.onTextCommitted()
        }
    }

    /**
     * Ставить ли заглавную букву в начале предложения.
     *
     * Зависит от поля: в адресе и почтовом адресе регистр не трогают, в
     * поисковой строке запрос пишут с маленькой буквы, а в чате и заметках
     * первая буква предложения — заглавная.
     */
    private fun shouldAutoCapitalize(ic: InputConnection): Boolean {
        if (!service.currentInputContext.autoCapitalizes) return false
        val before = service.getTextBeforeCursor(ic, 2)
        return before.isEmpty() ||
            before.endsWith(". ") ||
            before.endsWith("? ") ||
            before.endsWith("! ") ||
            before.endsWith("\n")
    }

    private fun preserveCase(original: String, replacement: String): String {
        if (original.isEmpty()) return replacement
        if (original.all { !it.isLetter() || it.isUpperCase() }) {
            return replacement.uppercase()
        }
        if (original.first().isUpperCase()) {
            return replacement.replaceFirstChar { it.uppercaseChar() }
        }
        return replacement
    }
}
