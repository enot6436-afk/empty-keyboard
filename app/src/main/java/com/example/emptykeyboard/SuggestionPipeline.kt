package com.example.emptykeyboard

import android.os.SystemClock
import android.util.Log
import com.example.emptykeyboard.EmptyKeyboardService.Language
import com.example.emptykeyboard.EmptyKeyboardService.Page
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.Locale
import kotlin.math.ln

/**
 * Источники оценки кандидата: каждый источник даёт свою массу каждому слову.
 *
 * Массы источников приводятся к вероятностям и смешиваются в логлинейную
 * смесь: итоговая оценка — логарифм взвешенной суммы вероятностей, поэтому
 * она измерима в логарифмах и по ней можно считать доверие.
 */
internal enum class SuggestionSource {
    /** N-граммы корпуса: лестница Stupid Backoff. */
    NGRAM,

    /** Нейросеть-переранжировщик кандидатов. */
    NEURAL,

    /** Пользовательская модель: слова, которые пользователь уже вводил. */
    USER,

    /** Частота слова в базовом словаре. */
    DICTIONARY,

    /** Поправки опечаток: расстояние Дамерау-Левенштейна и соседние клавиши. */
    TYPO,

    /** Слова из контекста приложения: свой словарь в срезе и домены. */
    CONTEXT,

    /** Исправление по попаданиям пальца. */
    TOUCH,

    /** Свайп-ввод: слово, найденное по форме жеста. */
    SWIPE,

    /** Перевод слова по таблице раскладок: QWERTY ↔ ЙЦУКЕН. */
    LAYOUT
}

/** Признаки кандидата. */
internal object CandidateFlags {
    /** Кандидат — набранное слово. */
    const val TYPED = 1

    /** Кандидат — поправка опечатки. */
    const val CORRECTION = 2

    /** Кандидат пришёл из поиска по попаданиям пальца. */
    const val TOUCH = 4

    /** Кандидат — слово пользователя. */
    const val USER_WORD = 8

    /** Кандидат не показывается: он нужен только для сравнения оценок. */
    const val HIDDEN = 16

    /** Кандидат восстановлен заменой «е» на «ё» по словарю и контексту. */
    const val YO = 32

    /** Кандидат найден по форме свайп-жеста. */
    const val SWIPE = 64

    /** Кандидат — перевод набранного слова по таблице раскладок. */
    const val TRANSLATION = 128
}

/**
 * Веса, бюджеты и пороги конвейера подсказок — всё в одном месте.
 *
 * Источники смешиваются логлинейно: оценка кандидата — логарифм взвешенной
 * суммы вероятностей источников. Бонусы добавляются к этому логарифму.
 */
internal object SuggestionConfig {

    // --- веса источников в логлинейной смеси ---------------------------------

    /** Вес n-грамм корпуса. */
    const val WEIGHT_NGRAM = 1.00

    /** Вес нейросети-переранжировщика. */
    const val WEIGHT_NEURAL = 0.55

    /** Вес пользовательской модели (растёт с объёмом выученного). */
    const val WEIGHT_USER = 0.90

    /** Вес частоты слова в базовом словаре. */
    const val WEIGHT_DICTIONARY = 0.35

    /** Вес поправок опечаток. */
    const val WEIGHT_TYPO = 1.30

    /** Вес слов из контекста приложения. */
    const val WEIGHT_CONTEXT = 0.55

    /** Вес исправления по попаданиям пальца. */
    const val WEIGHT_TOUCH = 1.60

    /** Вес кандидата, найденного по форме свайп-жеста. */
    const val WEIGHT_SWIPE = 1.20

    /**
     * Вес перевода по таблице раскладок.
     *
     * Перевод — единственный источник своего кандидата, поэтому его оценка
     * это логарифм веса. Весь большой: перевод по таблице раскладок
     * увереннее правки опечатки, и пробел заменяет слово именно им.
     */
    const val WEIGHT_LAYOUT = 6.00

    // --- бонусы (добавляются к логарифму смеси) -------------------------------

    /** Бонус за совпадение с введённым префиксом. */
    const val BONUS_PREFIX = 0.25

    /** Дополнительный бонус за каждый совпавший символ префикса. */
    const val BONUS_PREFIX_CHAR = 0.05

    /** Бонус за набранное слово: оно идёт в слот в кавычках. */
    const val BONUS_TYPED_VALID = 0.30

    /** Бонус за слово, которое пользователь вводил сам. */
    const val BONUS_USER_WORD = 0.20

    /** Бонус за восстановленную «ё»: вариант должен быть виден в строке. */
    const val BONUS_YO = 0.35

    // --- массы поправок опечаток ---------------------------------------------

    /** Масса поправки на расстоянии 1. */
    const val TYPO_MASS_DISTANCE_ONE = 6.0

    /** Масса поправки на расстоянии 2. */
    const val TYPO_MASS_DISTANCE_TWO = 2.0

    /** Добавка за замену буквы на соседнюю клавишу. */
    const val TYPO_MASS_NEIGHBOR = 3.0

    /** Масса гипотезы «пользователь написал слово верно». */
    const val TYPO_MASS_TYPED = 1.0

    /**
     * Во сколько раз исправление должно быть чаще набранного слова, чтобы
     * пробел его подставил.
     *
     * Настоящее слово словаря меняется только на намного более частое: опечатки
     * вроде «првиет» встречаются копейки раз, а «код» — не «кода».
     */
    const val CORRECTION_FREQUENCY_RATIO = 20.0

    // --- бюджеты -------------------------------------------------------------

    /** Общая задержка конвейера: поиск по попаданиям плюс расчёт подсказок. */
    const val TOTAL_BUDGET_MS = 20L

    /** Бюджет поиска исправления по попаданиям. */
    const val TOUCH_BUDGET_MS = 10L

    /** Бюджет расчёта подсказок. */
    const val COMPUTE_BUDGET_MS = TOTAL_BUDGET_MS - TOUCH_BUDGET_MS

    /** Подсказки пересчитываются не чаще раза в 50 мс. */
    const val COMPUTE_INTERVAL_MS = 50L

    /** Сколько результатов лежит в кеше по (контекст, префикс). */
    const val CACHE_SIZE = 48

    // --- решение об автопоправке ---------------------------------------------

    /**
     * Насколько логарифмов исправление должно быть лучше набранного слова,
     * чтобы пробел его подставил. 1.0 — примерно в три раза вероятнее.
     */
    const val AUTOCORRECT_MIN_MARGIN = 1.0

    /** Во сколько раз исправление должно быть популярнее начала слова. */
    const val AUTOCORRECT_MIN_RATIO = 1.5

    /**
     * Насколько уверенно контекст должен поддерживать «ё», чтобы пробел
     * восстановил его сам. 1.0 — примерно в три раза вероятнее набранного.
     */
    const val YO_AUTOCORRECT_MIN_GAIN = 1.0

    /**
     * Выигрыш перевода по таблице раскладок в логарифмах вероятности.
     *
     * Перевод вычислен точно: буква в букву по таблице клавиш. Поэтому он
     * увереннее любой правки опечатки.
     */
    const val LAYOUT_GAIN = 2.0

    /**
     * Насколько уверенно перевод по таблице раскладок должен заменить слово.
     * 1.0 — примерно в три раза вероятнее набранного.
     */
    const val LAYOUT_AUTOCORRECT_MIN_GAIN = 1.0
}

/**
 * Кандидат конвейера: слово и массы по источникам.
 *
 * Массы источников — сырые величины (частота, вес выученного, близость
 * правки). Перед смешиванием они приводятся к вероятностям делением на сумму
 * по общему списку кандидатов.
 */
internal class PipelineCandidate(val word: String) {

    /** Что показать на кнопке: у набранного слова — в кавычках. */
    var label: String = word

    /** Что сделать по нажатию. */
    var action: SuggestionAction = SuggestionAction.REPLACE_CURRENT

    /** Какое слово заменяем (для исправления после пробела). */
    var original: String = ""

    /** Признаки кандидата. */
    var flags: Int = 0

    /** Массы по источникам. */
    val masses = LinkedHashMap<SuggestionSource, Double>()

    /** Вероятность по каждому источнику — для отладочной панели. */
    val parts = LinkedHashMap<SuggestionSource, Double>()

    /** Вес, с которым источник вошёл в смесь. */
    val weights = LinkedHashMap<SuggestionSource, Double>()

    /** Итоговая оценка кандидата. */
    var score: Double = Double.NEGATIVE_INFINITY

    /** Расстояние правки (0 — не правка). */
    var distance: Int = 0

    /** Частота слова в словаре. */
    var frequency: Double = 0.0

    /** Выигрыш восстановления «ё» в логарифмах вероятности. */
    var yoGain: Double = 0.0

    /** Выигрыш перевода по таблице раскладок в логарифмах вероятности. */
    var layoutGain: Double = 0.0
}

/** Запрос конвейера: что и в каком контексте считаем. */
internal data class PipelineRequest(
    val before: String,
    val context: List<String>,
    val prefix: String,
    val typed: String,
    val language: Language,
    val inputContext: InputContext,
    /**
     * Вычисление, набранное перед курсором: его результат идёт первым
     * слотом строки подсказок.
     */
    val expression: ExpressionHints.Hint? = null,
    /**
     * Слова, найденные по форме свайп-жеста.
     *
     * Пока список не пуст, конвейер считает только их: строка подсказок
     * показывает варианты слова жеста, а не следующие слова по контексту.
     */
    val swipe: List<SwipeCandidate> = emptyList(),
    /** Номер свайпа: по нему видно, что результат ещё актуален. */
    val swipeId: Int = 0
)

/** Один слот строки подсказок: слева, в центре или справа. */
internal data class PipelineSlot(
    val word: String,
    val label: String,
    val action: SuggestionAction,
    val original: String,
    val highlighted: Boolean,
    val score: Double,
    /** Сколько символов под курсором заменяет слот. */
    val spanLength: Int = 0
)

/** Решение об автопоправке: какое слово поставить и насколько уверенно. */
internal data class AutocorrectDecision(
    val word: String,
    val confidence: Double,
    val margin: Double
)

/** Результат конвейера: слоты, отсортированные кандидаты и тайминги. */
internal data class PipelineResult(
    val slots: List<PipelineSlot>,
    val ranked: List<PipelineCandidate>,
    val decision: AutocorrectDecision?,
    val timings: Map<String, Long>,
    val total: Long,
    val cacheHit: Boolean,
    /** Номер свайпа, для которого посчитан результат. */
    val swipeId: Int = 0
)

/**
 * Снимок последнего расчёта: его показывает отладочная панель.
 */
internal data class SuggestionDebugSnapshot(
    val time: Long,
    val context: String,
    val prefix: String,
    val typed: String,
    val language: String,
    val type: String,
    val lines: List<String>,
    val timings: Map<String, Long>,
    val total: Long,
    val decision: String
)

/**
 * Хранилище снимка для отладочной панели.
 *
 * Приложение и служба клавиатуры живут в одном процессе, поэтому снимок
 * передаётся напрямую: файла и лишнего ввода-вывода не нужно.
 */
internal object SuggestionDebugStore {

    /** Последний снимок расчёта. */
    @Volatile
    var snapshot: SuggestionDebugSnapshot? = null
}

/**
 * Единый конвейер подсказок.
 *
 * Конвейер собирает кандидатов из всех источников, оценивает их одной
 * логлинейной смесью, убирает дубли, отсекает нецензурные слова, раскладывает
 * три слота и решает, стоит ли поправить слово по пробелу.
 *
 * Источники кандидатов:
 *  * n-граммы корпуса (`SuggestionEngine.corpusContinuations`);
 *  * нейросеть-переранжировщик (`NeuralReranker`);
 *  * пользовательская модель (`UserModel`);
 *  * поправки опечаток (расстояние Дамерау-Левенштейна, соседние клавиши);
 *  * слова из контекста приложения (свой словарь среза, домены);
 *  * исправление по попаданиям пальца (`TouchModel`).
 *
 * Всё считается в одном фоновом потоке: ввод букв никогда не ждёт расчёта.
 * Расчёты устаревают и отменяются, результаты кешируются по паре
 * (контекст, префикс).
 */
internal class SuggestionPipeline(private val engine: SuggestionEngine) {

    companion object {
        private const val TAG = "SUG"

        /** Сколько кандидатов берётся из одного источника. */
        const val CANDIDATE_LIMIT = 12

        /** Минимальная длина слова, для которого ищется исправление. */
        const val TYPO_MIN_LENGTH = 2
    }

    // --- потоки и состояние --------------------------------------------------

    /**
     * Единственный фоновый поток конвейера: расчёт подсказок и поиск
     * исправления по попаданиям идут в нём последовательно.
     */
    private val executor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "sug-pipeline").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY + 2
            }
        }

    /** Номер текущего расчёта: новая буква отменяет предыдущий. */
    private val generation = AtomicInteger(0)

    /** Кеш результатов по (контекст, префикс). */
    private val cache = object : LinkedHashMap<String, PipelineResult>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, PipelineResult>?
        ): Boolean = size > SuggestionConfig.CACHE_SIZE
    }

    private val cacheLock = Any()

    /** Последний посчитанный результат. */
    @Volatile
    private var lastResult: PipelineResult? = null

    /** Последний запрос: по нему ищется решение об автопоправке. */
    @Volatile
    private var lastRequest: PipelineRequest? = null

    /** Время последнего расчёта: по нему держится пауза в 50 мс. */
    @Volatile
    private var lastComputeUptime = 0L

    // --- публичный интерфейс -------------------------------------------------

    /**
     * Пересчёт подсказок. Вызывается с главного потока.
     *
     * Расчёт уходит в фон и не чаще раза в 50 мс: пока идёт расчёт, новый
     * запрос только перезаписывает ожидающий.
     */
    fun requestUpdate() {
        val service = engine.service
        if (service.suggestionButtons.isEmpty()) return
        if (service.isSensitiveInput() || !service.suggestionsEnabled ||
            service.page != Page.LETTERS
        ) {
            engine.setSuggestions(emptyList())
            return
        }
        val ic = service.currentInputConnection
        if (ic == null) {
            engine.setSuggestions(emptyList())
            return
        }
        val before = service.getTextBeforeCursor(ic, 200)
        val language = service.language
        val inputContext = service.currentInputContext
        val swipeState = engine.swipeCandidatesForRequest(before)
        // Вычисление ищем на главном потоке: разбор короткого текста стоит
        // меньше сотни микросекунд, зато результат сразу попадает в ключ
        // кеша — иначе два разных выражения делили бы один кеш.
        val expression = if (service.calculatorEnabled) {
            ExpressionHints.detect(before)
        } else {
            null
        }
        val request = PipelineRequest(
            before = before,
            context = engine.contextWords(before, language),
            prefix = engine.currentWordPrefix(before),
            typed = engine.currentTypedWord(before),
            language = language,
            inputContext = inputContext,
            expression = expression,
            swipe = swipeState?.candidates ?: emptyList(),
            swipeId = swipeState?.id ?: 0
        )
        lastRequest = request
        val key = cacheKey(request)
        // Новая метка отменяет расчёт, который уже идёт: он считает уже
        // неактуальное слово.
        val gen = generation.incrementAndGet()
        synchronized(cacheLock) {
            val cached = cache[key]
            if (cached != null) {
                val hit = cached.copy(cacheHit = true)
                lastResult = hit
                service.uiHandler.post {
                    if (!service.destroyed) engine.applyPipelineResult(hit)
                }
                return
            }
        }
        val delay = throttleDelay()
        try {
            executor.schedule({ runCompute(gen, request, key) }, delay, TimeUnit.MILLISECONDS)
        } catch (t: RejectedExecutionException) {
            Log.e(TAG, "очередь подсказок закрыта", t)
        }
    }

    /** Отмена текущего расчёта: следующий запрос всё равно будет новым. */
    fun invalidate() {
        generation.incrementAndGet()
    }

    /**
     * Запрос конвейера по свайпу: считается сразу, без паузы.
     *
     * Слово ждёт результата: пользователь отпустил палец, и в поле должно
     * встать слово. Поэтому обычная пауза в 50 мс здесь не делается.
     */
    fun requestSwipe(state: SuggestionEngine.SwipeState) {
        val service = engine.service
        if (service.suggestionButtons.isEmpty()) return
        if (service.isSensitiveInput() || !service.suggestionsEnabled) return
        val ic = service.currentInputConnection ?: return
        val before = service.getTextBeforeCursor(ic, 200)
        val language = service.language
        val request = PipelineRequest(
            before = before,
            context = engine.contextWords(before, language),
            prefix = engine.currentWordPrefix(before),
            typed = engine.currentTypedWord(before),
            language = language,
            inputContext = service.currentInputContext,
            swipe = state.candidates,
            swipeId = state.id
        )
        lastRequest = request
        val gen = generation.incrementAndGet()
        val key = cacheKey(request)
        try {
            executor.execute { runCompute(gen, request, key) }
        } catch (t: RejectedExecutionException) {
            Log.e(TAG, "очередь подсказок закрыта", t)
        }
    }

    /**
     * Поиск исправления по попаданиям: уходит в тот же фоновый поток.
     *
     * Ищется слово, которое лучше объясняет попадания пальца, чем набранное.
     * Поиск отменяется новой буквой.
     */
    fun scheduleTouchSearch() {
        val service = engine.service
        if (!service.suggestionsEnabled) return
        if (service.isSensitiveInput()) return
        if (service.page != Page.LETTERS) return
        val before = engine.latestBefore
        if (before.isEmpty()) return
        val typed = engine.currentTypedWord(before)
        if (typed.length < SuggestionEngine.TOUCH_MIN_WORD_LENGTH) return
        val language = service.language
        val type = service.currentInputContext.type
        try {
            executor.execute {
                try {
                    runTouchSearch(typed, language, type, engine.contextWords(before, language))
                } catch (t: Throwable) {
                    Log.e(TAG, "поиск по шумовому каналу не удался", t)
                }
            }
        } catch (t: RejectedExecutionException) {
            Log.e(TAG, "поиск по шумовому каналу отклонён", t)
        }
    }

    /**
     * Исправление по попаданиям для набранного слова.
     *
     * Если исправление для этого слова уже найдено, повторный поиск не
     * нужен: результат берётся из кеша. Иначе поиск идёт с бюджетом
     * конвейера, а новая буква его отменяет.
     */
    private fun runTouchSearch(
        typed: String,
        language: Language,
        type: InputContextType,
        context: List<String>
    ) {
        if (typed.length < SuggestionEngine.TOUCH_MIN_WORD_LENGTH) return
        if (engine.touchCorrection(typed) != null) return
        val gen = engine.touchGeneration.incrementAndGet()
        val result = engine.searchTouchCorrection(typed, language, type, context)
        if (gen != engine.touchGeneration.get()) return
        engine.cachedTouchCorrection = result
    }

    /**
     * Решение об автоправке для набранного слова.
     *
     * Решение принимает тот же конвейер: если результат для этого слова уже
     * посчитан, берётся он, иначе считается на месте тем же кодом. Пробел
     * заменяет слово только при высокой уверенности.
     */
    fun autocorrectDecision(
        word: String,
        language: Language,
        type: InputContextType
    ): AutocorrectDecision? {
        val typed = word.lowercase()
        if (typed.length < TYPO_MIN_LENGTH) return null
        val last = lastRequest
        if (last != null && last.typed == typed) {
            val key = cacheKey(last)
            synchronized(cacheLock) {
                val cached = cache[key]
                if (cached != null && cached.decision != null) return cached.decision
            }
        }
        val request = PipelineRequest(
            before = engine.latestBefore,
            context = engine.contextWords(engine.latestBefore, language),
            prefix = typed,
            typed = typed,
            language = language,
            inputContext = engine.service.currentInputContext.copy(type = type)
        )
        val result = computeAutocorrect(request) ?: return null
        return result.decision
    }

    /** Остановка фонового потока. */
    fun shutdown() {
        try {
            executor.shutdownNow()
        } catch (_: Throwable) {
        }
    }

    // --- расчёт ---------------------------------------------------------------

    /**
     * Расчёт в фоне: результат приходит на главный поток, если он ещё нужен.
     */
    private fun runCompute(gen: Int, request: PipelineRequest, key: String) {
        val service = engine.service
        if (service.destroyed) return
        if (gen != generation.get()) return
        lastComputeUptime = SystemClock.uptimeMillis()
        val startedAt = SystemClock.uptimeMillis()
        val deadline = startedAt + SuggestionConfig.COMPUTE_BUDGET_MS
        val result = try {
            compute(request, deadline)
        } catch (t: Throwable) {
            Log.e(TAG, "расчёт подсказок не удался", t)
            null
        }
        if (result == null) return
        // Расчёт устарел: пока считался, пришла новая буква.
        if (gen != generation.get()) return
        synchronized(cacheLock) {
            cache[key] = result
        }
        lastResult = result
        val total = SystemClock.uptimeMillis() - startedAt
        Log.d(
            TAG,
            "конвейер ${total} мс (сбор ${result.timings["сбор"] ?: 0}, " +
                "оценка ${result.timings["оценка"] ?: 0}, " +
                "отбор ${result.timings["отбор"] ?: 0}), префикс=${request.prefix}, " +
                "контекст=${request.context.joinToString(" ")}, " +
                "кандидатов=${result.ranked.size}"
        )
        service.uiHandler.post {
            if (service.destroyed) return@post
            if (gen != generation.get()) return@post
            engine.applyPipelineResult(result)
        }
    }

    /**
     * Полный расчёт: сбор кандидатов, оценка, отбор и раскладка по слотам.
     *
     * Открыт для проверки на JVM: там считается настоящий расчёт по настоящему
     * словарю, без телефона.
     */
    internal fun compute(request: PipelineRequest, deadline: Long): PipelineResult {
        val timings = LinkedHashMap<String, Long>()
        val candidates = LinkedHashMap<String, PipelineCandidate>()

        val gatherStarted = SystemClock.uptimeMillis()
        // Исправление по попаданиям ищется первым: поправка должна быть
        // свежей, иначе она попадёт в подсказки с запозданием.
        runTouchSearch(
            request.typed,
            request.language,
            request.inputContext.type,
            request.context
        )
        var translation: LayoutTranslation.Hint? = null
        when {
            // Свайп: в строке подсказок варианты слова жеста.
            request.swipe.isNotEmpty() -> gatherSwipe(request, candidates)
            // В числовом поле словесных подсказок нет, в пароле — тем более.
            request.inputContext.type == InputContextType.NUMBER ||
                request.inputContext.type == InputContextType.PASSWORD -> Unit
            request.inputContext.showsDomains -> gatherDomains(request, candidates)
            request.prefix.isEmpty() -> gatherNextWords(request, candidates, deadline)
            else -> translation = gatherPrefix(request, candidates, deadline)
        }
        timings["сбор"] = SystemClock.uptimeMillis() - gatherStarted

        val scoreStarted = SystemClock.uptimeMillis()
        score(candidates.values, request)
        timings["оценка"] = SystemClock.uptimeMillis() - scoreStarted

        val selectStarted = SystemClock.uptimeMillis()
        val ranked = rank(candidates.values, request)
        // Перевод по таблице раскладок занимает первый слот, вычисление — он
        // же: выражение пользователь набрал намеренно.
        var slots = applyLayoutHint(arrange(ranked, candidates, request), translation)
        slots = applyExpressionHint(slots, request.expression)
        val decision = decideAutocorrect(candidates, ranked, request)
        timings["отбор"] = SystemClock.uptimeMillis() - selectStarted

        val result = PipelineResult(
            slots = slots,
            ranked = ranked,
            decision = decision,
            timings = timings,
            total = SystemClock.uptimeMillis() - gatherStarted,
            cacheHit = false,
            swipeId = request.swipeId
        )
        publishDebug(result, request)
        return result
    }

    /**
     * Решение об автопоправке без полного расчёта: только правки опечаток и
     * исправление по попаданиям. Считается на месте, когда кеша нет.
     */
    private fun computeAutocorrect(request: PipelineRequest): PipelineResult? {
        val candidates = LinkedHashMap<String, PipelineCandidate>()
        gatherTypo(request, candidates)
        gatherTouch(request, candidates)
        gatherLayoutTranslation(request, candidates, layoutHint(request))
        val pool = engine.corpusPool(request.context, request.language)
        applyYoRestoration(request, candidates, pool)
        if (candidates.isEmpty()) return null
        score(candidates.values, request)
        val ranked = rank(candidates.values, request)
        val decision = decideAutocorrect(candidates, ranked, request) ?: return null
        return PipelineResult(
            slots = emptyList(),
            ranked = ranked,
            decision = decision,
            timings = mapOf("автопоправка" to 0L),
            total = 0L,
            cacheHit = false
        )
    }

    // --- сбор кандидатов ------------------------------------------------------

    /**
     * Кандидаты по введённому префиксу: слова словаря, продолжения
     * контекста, слова пользователя, поправки опечаток, исправление по
     * попаданиям и перевод по таблице раскладок.
     *
     * Возвращает перевод по таблице раскладок, если он есть: он занимает
     * первый слот строки подсказок.
     */
    private fun gatherPrefix(
        request: PipelineRequest,
        out: MutableMap<String, PipelineCandidate>,
        deadline: Long
    ): LayoutTranslation.Hint? {
        val engine = this.engine
        val language = request.language
        val type = request.inputContext.type
        val prefix = request.prefix
        val dictionary = engine.dictionaryFor(language)
        val allowProfanity = engine.service.profanitySuggestionsEnabled

        // Словарь: слова, продолжающие введённое.
        if (dictionary.isReady) {
            val range = dictionary.rangeForPrefix(prefix)
            val filter = if (allowProfanity) null else { index: Int ->
                !dictionary.isProfane(index)
            }
            for (entry in dictionary.topByFrequency(
                    range[0], range[1], CANDIDATE_LIMIT, filter
                )
            ) {
                val word = dictionary.wordAt(entry.index) ?: continue
                val candidate = candidate(out, word)
                candidate.masses[SuggestionSource.DICTIONARY] = maxOf(
                    candidate.masses[SuggestionSource.DICTIONARY] ?: 0.0,
                    entry.frequency.toDouble()
                )
                candidate.frequency = entry.frequency.toDouble()
            }
        }

        // N-граммы корпуса и нейросеть: продолжения контекста, подходящие под
        // префикс. Нейросеть оценивает ровно этот набор кандидатов.
        val pool = engine.corpusPool(request.context, language)
        val continuations = continuationsOf(pool)
        val neural = neuralScores(request, continuations.keys.toList(), deadline)
        var slot = 0
        for ((wordId, score) in continuations) {
            val probability = neural?.getOrNull(slot)?.toDouble()
            slot++
            val word = dictionary.wordAt(wordId) ?: continue
            if (!word.startsWith(prefix)) continue
            val candidate = candidate(out, word)
            candidate.masses[SuggestionSource.NGRAM] = maxOf(
                candidate.masses[SuggestionSource.NGRAM] ?: 0.0, score
            )
            if (probability != null && probability > 0.0) {
                candidate.masses[SuggestionSource.NEURAL] = probability
            }
        }

        // Пользовательская модель: слова, которые пользователь вводил в этом
        // контексте. Свои слова идут в источник контекста, знаковые — в
        // пользовательский.
        val model = engine.userModelFor(language)
        for ((word, weight) in model.wordsWithPrefix(prefix, type, CANDIDATE_LIMIT)) {
            if (!allowProfanity && dictionary.isProfaneWord(word)) continue
            val candidate = candidate(out, word)
            val source = if (dictionary.exactIndex(word) >= 0) {
                SuggestionSource.USER
            } else {
                SuggestionSource.CONTEXT
            }
            candidate.masses[source] = maxOf(candidate.masses[source] ?: 0.0, weight)
        }

        // Поправки опечаток и исправление по попаданиям.
        gatherTypo(request, out)
        gatherTouch(request, out)

        // Перевод по таблице раскладок: слово, набранное не в той раскладке.
        val translation = layoutHint(request)
        gatherLayoutTranslation(request, out, translation)

        // «Ё»: если словарь и n-граммы уверенно поддерживают вариант с «ё»,
        // он заменяет набранное слово в том же слоте. Дубль по «е»/«ё» не
        // появляется: у обоих написаний один ключ кандидата.
        applyYoRestoration(request, out, pool)
        return translation
    }

    /**
     * Кандидаты свайп-ввода: слова, найденные по форме жеста.
     *
     * Фон нашёл слова по геометрии, а конвейер решает их порядок: вес даёт
     * и язык (словарь, n-граммы контекста, модель пользователя), и сама
     * форма жеста. Поэтому в поле встаёт не самое похожее на жест слово, а
     * то, которое подходит по контексту.
     */
    private fun gatherSwipe(
        request: PipelineRequest,
        out: MutableMap<String, PipelineCandidate>
    ) {
        val dictionary = engine.dictionaryFor(request.language)
        val allowProfanity = engine.service.profanitySuggestionsEnabled
        val pool = engine.corpusPool(request.context, request.language)
        val model = engine.userModelFor(request.language)
        for (swipe in request.swipe) {
            if (!allowProfanity && dictionary.isProfaneWord(swipe.word)) continue
            val candidate = candidate(out, swipe.word)
            candidate.flags = candidate.flags or CandidateFlags.SWIPE
            candidate.action = SuggestionAction.REPLACE_CURRENT
            candidate.original = request.typed
            candidate.frequency = swipe.frequency.toDouble()
            candidate.masses[SuggestionSource.SWIPE] = swipeMass(swipe)
            candidate.masses[SuggestionSource.DICTIONARY] = maxOf(
                candidate.masses[SuggestionSource.DICTIONARY] ?: 0.0,
                swipe.frequency.toDouble()
            )
            // Языковая модель: слово продолжает контекст — вес корпуса.
            val index = dictionary.exactIndex(swipe.word)
            if (index >= 0) {
                val contextScore = pool.scoreIfPresent(index)
                if (contextScore > 0.0) {
                    candidate.masses[SuggestionSource.NGRAM] = contextScore
                }
            }
            // Пользовательская модель: слово, которое пользователь уже вводил.
            val learn = model.wordWeight(swipe.word, request.inputContext.type)
            if (learn > 0.0) {
                candidate.masses[SuggestionSource.USER] = learn
            }
        }
    }

    /**
     * Продолжения контекста: индекс слова и его оценка.
     */
    private fun continuationsOf(pool: NgramPool): Map<Int, Double> {
        if (pool.entries.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Int, Double>(pool.entries.size)
        for (entry in pool.entries) {
            result[entry.index] = entry.score
        }
        return result
    }

    /**
     * Восстановление «ё» по словарю и контексту.
     *
     * Кандидат набранного слова уже лежит в списке (словарь или поправка),
     * поэтому вариант с «ё» не добавляется вторым кандидатом, а заменяет
     * его. Это сохраняет правило «дубли по „е“/„ё“ сливаются» и позволяет
     * пробелу восстановить «ё» только при явном перевесе контекста.
     */
    private fun applyYoRestoration(
        request: PipelineRequest,
        out: MutableMap<String, PipelineCandidate>,
        pool: NgramPool
    ) {
        val typed = request.typed
        if (typed.isEmpty() || typed != request.prefix) return
        val restored = engine.restoreYo(
            typed,
            request.language,
            request.inputContext.type,
            pool
        ) ?: return
        val dictionary = engine.dictionaryFor(request.language)
        val index = dictionary.exactIndex(restored.word)
        if (index < 0) return
        val base = PipelineCandidate(restored.word)
        base.label = restored.word
        base.action = SuggestionAction.REPLACE_CURRENT
        base.original = typed
        base.flags = (base.flags and (CandidateFlags.TYPED or CandidateFlags.HIDDEN).inv()) or
            CandidateFlags.CORRECTION or CandidateFlags.YO
        base.frequency = restored.frequency
        base.distance = 0
        base.yoGain = restored.gain
        base.masses.clear()
        base.parts.clear()
        base.weights.clear()
        base.masses[SuggestionSource.DICTIONARY] = restored.frequency
        if (restored.contextScore > 0.0) {
            base.masses[SuggestionSource.NGRAM] = restored.contextScore
        }
        // Ключ кандидата — по «е»: «всё» и «все» это один кандидат. Вариант
        // с «ё» занимает место набранного слова, а не встаёт рядом вторым.
        out[normalize(restored.word)] = base
    }

    /**
     * Кандидаты после пробела: следующее слово по контексту и поправка
     * последнего слова.
     *
     * Сразу после точки, «!» и «?» подсказок нет: пользователь начинает новое
     * предложение, и слова прошлого его не продолжают.
     */
    private fun gatherNextWords(
        request: PipelineRequest,
        out: MutableMap<String, PipelineCandidate>,
        deadline: Long
    ) {
        val engine = this.engine
        val language = request.language
        val type = request.inputContext.type
        val dictionary = engine.dictionaryFor(language)
        val allowProfanity = engine.service.profanitySuggestionsEnabled

        // Конец предложения: контекст n-грамм обрывается.
        val trimmed = request.before.trimEnd()
        if (trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?") ||
            trimmed.endsWith("…")
        ) {
            return
        }

        val continuations = engine.corpusContinuations(request.context, language)
        val neural = neuralScores(request, continuations.keys.toList(), deadline)
        var slot = 0
        for ((wordId, score) in continuations) {
            val probability = neural?.getOrNull(slot)?.toDouble()
            slot++
            val word = dictionary.wordAt(wordId) ?: continue
            if (!allowProfanity && dictionary.isProfane(wordId)) continue
            val candidate = candidate(out, word)
            candidate.masses[SuggestionSource.NGRAM] = maxOf(
                candidate.masses[SuggestionSource.NGRAM] ?: 0.0, score
            )
            candidate.frequency = dictionary.frequencyAt(wordId).toDouble()
            if (probability != null && probability > 0.0) {
                candidate.masses[SuggestionSource.NEURAL] = probability
            }
        }

        // Пользовательская модель: что пользователь вводил после этих слов.
        val model = engine.userModelFor(language)
        for ((word, weight) in model.continuations(request.context, type)) {
            if (!allowProfanity && dictionary.isProfaneWord(word)) continue
            val candidate = candidate(out, word)
            val source = if (dictionary.exactIndex(word) >= 0) {
                SuggestionSource.USER
            } else {
                SuggestionSource.CONTEXT
            }
            candidate.masses[source] = maxOf(candidate.masses[source] ?: 0.0, weight)
        }

        // Продолжений нет — берём самые частотные слова словаря.
        if (continuations.isEmpty()) {
            for (entry in dictionary.topFrequent(CANDIDATE_LIMIT)) {
                val word = dictionary.wordAt(entry.index) ?: continue
                if (!allowProfanity && dictionary.isProfane(entry.index)) continue
                val candidate = candidate(out, word)
                candidate.masses[SuggestionSource.DICTIONARY] = maxOf(
                    candidate.masses[SuggestionSource.DICTIONARY] ?: 0.0,
                    entry.frequency.toDouble()
                )
                candidate.frequency = entry.frequency.toDouble()
            }
        }

        // Поправка последнего слова: после пробела кнопка исправления
        // остаётся в строке подсказок.
        val last = request.context.lastOrNull()
        if (!last.isNullOrEmpty() && last.length >= TYPO_MIN_LENGTH) {
            for (correction in engine.findCorrections(last, language, type)) {
                if (!allowProfanity && dictionary.isProfaneWord(correction.word)) continue
                val candidate = candidate(out, correction.word)
                candidate.flags = candidate.flags or CandidateFlags.CORRECTION
                candidate.action = SuggestionAction.REPLACE_PREVIOUS
                candidate.original = last
                candidate.distance = correction.distance
                candidate.frequency = correction.frequency
                candidate.masses[SuggestionSource.TYPO] = typoMass(correction)
                candidate.masses[SuggestionSource.DICTIONARY] = maxOf(
                    candidate.masses[SuggestionSource.DICTIONARY] ?: 0.0,
                    correction.frequency
                )
            }
        }
    }

    /**
     * Домены и расширения: в адресных полях вместо слов показываются они.
     *
     * Порядок списка сохраняется: чем ниже домен в списке, тем меньше его
     * масса.
     */
    private fun gatherDomains(
        request: PipelineRequest,
        out: MutableMap<String, PipelineCandidate>
    ) {
        val token = engine.currentRawToken(request.before)
        if (token.isEmpty()) {
            addDomains(out, DomainHints.DOMAINS.take(CANDIDATE_LIMIT))
            return
        }
        // Путь после домена подсказками не покрыт.
        if (token.contains('/')) return
        val at = token.indexOf('@')
        if (at >= 0) {
            val local = token.substring(0, at)
            val host = token.substring(at + 1)
            val dot = host.indexOf('.')
            if (dot >= 0) {
                val base = host.substring(0, dot)
                val extension = host.substring(dot + 1)
                val items = DomainHints.extensionsStartingWith(extension)
                    .map { "$local@$base.$it" }
                addDomains(out, items)
                return
            }
            val items = DomainHints.domainsStartingWith(host).map { "$local@$it" }
            addDomains(out, items)
            return
        }
        val dot = token.indexOf('.')
        if (dot >= 0) {
            val base = token.substring(0, dot)
            val extension = token.substring(dot + 1)
            val items = ArrayList<String>()
            for (item in DomainHints.extensionsStartingWith(extension)) {
                items.add("$base.$item")
            }
            for (domain in DomainHints.domainsStartingWith(token)) {
                if (!items.contains(domain)) items.add(domain)
            }
            addDomains(out, items)
            return
        }
        addDomains(out, DomainHints.domainsStartingWith(token))
    }

    /** Домены в список кандидатов: порядок списка задаёт их массу. */
    private fun addDomains(out: MutableMap<String, PipelineCandidate>, domains: List<String>) {
        var position = 0
        for (domain in domains) {
            val mass = 1.0 - position * 0.05
            val candidate = candidate(out, domain)
            candidate.masses[SuggestionSource.CONTEXT] = maxOf(
                candidate.masses[SuggestionSource.CONTEXT] ?: 0.0, mass
            )
            position++
        }
    }

    /**
     * Поправки опечаток: слова на расстоянии 1–2 от набранного.
     *
     * Набранное слово само становится кандидатом с массой «пользователь
     * написал верно»: по разнице масс и решается, стоит ли поправка.
     *
     * Правки ищутся и для настоящего слова словаря: опечатки вроде
     * «првиет» или «здраствуйте» в словаре тоже есть, но встречаются
     * копейки раз. Движок отдаёт только те правки, которые намного чаще
     * набранного слова, — обычное слово вроде «код» так не трогается.
     */
    private fun gatherTypo(
        request: PipelineRequest,
        out: MutableMap<String, PipelineCandidate>
    ) {
        val engine = this.engine
        val language = request.language
        val type = request.inputContext.type
        val typed = request.typed
        if (typed.length < TYPO_MIN_LENGTH) return
        if (typed != request.prefix) return
        val dictionary = engine.dictionaryFor(language)
        val allowProfanity = engine.service.profanitySuggestionsEnabled
        val known = engine.isKnownWord(typed, language)

        for (correction in engine.findCorrections(typed, language, type)) {
            if (!allowProfanity && dictionary.isProfaneWord(correction.word)) continue
            val candidate = candidate(out, correction.word)
            candidate.flags = candidate.flags or CandidateFlags.CORRECTION
            candidate.action = SuggestionAction.REPLACE_CURRENT
            candidate.distance = correction.distance
            candidate.frequency = correction.frequency
            candidate.masses[SuggestionSource.TYPO] = typoMass(correction)
            // Частота исправленного слова — тоже базовый вес.
            candidate.masses[SuggestionSource.DICTIONARY] = maxOf(
                candidate.masses[SuggestionSource.DICTIONARY] ?: 0.0,
                correction.frequency
            )
        }

        if (!known) {
            // Набранное слово — гипотеза «написано верно».
            val candidate = candidate(out, typed)
            candidate.flags = candidate.flags or CandidateFlags.TYPED or CandidateFlags.HIDDEN
            candidate.masses[SuggestionSource.TYPO] = maxOf(
                candidate.masses[SuggestionSource.TYPO] ?: 0.0,
                SuggestionConfig.TYPO_MASS_TYPED
            )
        } else {
            // Слово настоящее: оно само идёт кандидатом и показывается
            // в кавычках. В кавычках — как его написал пользователь.
            val candidate = candidate(out, typed)
            candidate.flags = candidate.flags or CandidateFlags.TYPED
            val raw = engine.currentRawToken(request.before)
            candidate.label = "\"${if (raw.isEmpty()) typed else raw}\""
            candidate.action = SuggestionAction.INSERT_SPACE
            candidate.frequency = engine.frequencyOf(typed, language)
            if (engine.isUserWord(typed, language, type)) {
                candidate.flags = candidate.flags or CandidateFlags.USER_WORD
            }
        }
    }

    /**
     * Исправление по попаданиям пальца: слово, которое лучше объясняет
     * попадания, чем набранное.
     */
    private fun gatherTouch(
        request: PipelineRequest,
        out: MutableMap<String, PipelineCandidate>
    ) {
        val engine = this.engine
        val typed = request.typed
        if (typed.length < SuggestionEngine.TOUCH_MIN_WORD_LENGTH) return
        val correction = engine.touchCorrection(typed) ?: return
        val candidate = candidate(out, correction.word)
        candidate.flags = candidate.flags or CandidateFlags.CORRECTION or
            CandidateFlags.TOUCH
        candidate.action = SuggestionAction.REPLACE_CURRENT
        candidate.masses[SuggestionSource.TOUCH] = 1.0
        candidate.frequency = correction.frequency
    }

    /**
     * Перевод набранного слова по таблице раскладок.
     *
     * Перевод ищется только для настоящего слова: весь набранный кусок
     * должен состоять из букв. Иначе это часть ссылки или почтового адреса,
     * а там слова нет вовсе.
     *
     * В адресных полях, в полях паролей и в числовых полях перевода нет:
     * там слов нет вовсе.
     */
    private fun layoutHint(request: PipelineRequest): LayoutTranslation.Hint? {
        val typed = request.typed
        if (typed.isEmpty() || typed != request.prefix) return null
        val type = request.inputContext.type
        if (type == InputContextType.PASSWORD || type == InputContextType.URL ||
            type == InputContextType.EMAIL || type == InputContextType.NUMBER
        ) {
            return null
        }
        return engine.layoutTranslation(typed, request.language, type)
    }

    /**
     * Перевод по таблице раскладок: кандидат в конвейер.
     *
     * Кандидат скрытый: он не соревнуется с обычными словами, а занимает
     * первый слот строки подсказок отдельно. Нажатие на него заменяет
     * набранное слово переводом.
     */
    private fun gatherLayoutTranslation(
        request: PipelineRequest,
        out: MutableMap<String, PipelineCandidate>,
        hint: LayoutTranslation.Hint?
    ) {
        if (hint == null) return
        val candidate = candidate(out, hint.word)
        candidate.flags = candidate.flags or CandidateFlags.TRANSLATION or
            CandidateFlags.CORRECTION or CandidateFlags.HIDDEN
        candidate.action = SuggestionAction.REPLACE_CURRENT
        candidate.original = hint.original
        candidate.frequency = hint.frequency
        candidate.layoutGain = SuggestionConfig.LAYOUT_GAIN
        candidate.masses[SuggestionSource.LAYOUT] = hint.frequency
    }

    /**
     * Оценки нейросети для кандидатов — если до них остаётся бюджет.
     *
     * Инференс занимает несколько миллисекунд, поэтому он не запускается,
     * когда общий бюджет конвейера уже почти исчерпан: подсказки лучше
     * посчитать без нейросети, чем не уложиться в время.
     */
    private fun neuralScores(
        request: PipelineRequest,
        candidates: List<Int>,
        deadline: Long
    ): FloatArray? {
        if (candidates.isEmpty()) return null
        if (SystemClock.uptimeMillis() + NeuralReranker.BUDGET_MS >= deadline) return null
        return engine.neuralProbabilities(request.context, request.language, candidates)
    }

    /** Масса поправки: чем ближе правка, тем больше вес. */
    private fun typoMass(correction: SuggestionEngine.Correction): Double {
        var mass = if (correction.distance <= 1) {
            SuggestionConfig.TYPO_MASS_DISTANCE_ONE
        } else {
            SuggestionConfig.TYPO_MASS_DISTANCE_TWO
        }
        mass += SuggestionConfig.TYPO_MASS_NEIGHBOR * correction.neighborMatches
        return mass
    }

    /**
     * Масса кандидата свайпа: чем ближе форма жеста, тем больше вес.
     *
     * Расстояние измеряется в долях длины пути, поэтому порог один и тот же
     * для слов любой длины.
     */
    private fun swipeMass(swipe: SwipeCandidate): Double {
        val limit = SwipeConfig.acceptLimit()
        if (limit <= 0f) return 0.0
        val quality = (1.0 - swipe.distance / limit).coerceIn(0.0, 1.0)
        return SwipeConfig.MASS_BASE * quality
    }

    // --- оценка ---------------------------------------------------------------

    /**
     * Логлинейная смесь источников.
     *
     * Массы каждого источника приводятся к вероятностям делением на сумму по
     * общему списку кандидатов, затем складываются с весами из конфига, а
     * логарифм суммы становится оценкой кандидата. Оценка измерима в
     * логарифмах: по ней считается доверие автопоправки.
     */
    private fun score(candidates: Collection<PipelineCandidate>, request: PipelineRequest) {
        if (candidates.isEmpty()) return
        val totals = LinkedHashMap<SuggestionSource, Double>()
        for (candidate in candidates) {
            for ((source, mass) in candidate.masses) {
                totals[source] = totals.getOrDefault(source, 0.0) + mass
            }
        }
        for (candidate in candidates) {
            var mix = 0.0
            for ((source, mass) in candidate.masses) {
                val total = totals[source] ?: 0.0
                if (total <= 0.0) continue
                val probability = mass / total
                val weight = weightOf(source, request)
                if (weight <= 0.0) continue
                mix += weight * probability
                candidate.parts[source] = ln(probability)
                candidate.weights[source] = weight
            }
            var score = if (mix > 0.0) ln(mix) else Double.NEGATIVE_INFINITY
            score += bonusOf(candidate, request)
            candidate.score = score
        }
    }

    /**
     * Вес источника в смеси.
     *
     * Вес пользовательской модели растёт с объёмом выученного: сначала
     * модель почти не влияет на подсказки, со временем её голос становится
     * заметнее, но словарь и корпус из смеси не исчезают.
     */
    private fun weightOf(
        source: SuggestionSource,
        request: PipelineRequest
    ): Double = when (source) {
        SuggestionSource.NGRAM -> SuggestionConfig.WEIGHT_NGRAM
        SuggestionSource.NEURAL -> SuggestionConfig.WEIGHT_NEURAL
        SuggestionSource.USER -> {
            val type = request.inputContext.type
            val maxBlend = InputContextRules.maxBlend(type)
            if (maxBlend <= 0.0) {
                0.0
            } else {
                val blend = engine.userModelFor(request.language).blendWeight(type)
                SuggestionConfig.WEIGHT_USER * (blend / maxBlend)
            }
        }
        SuggestionSource.DICTIONARY -> SuggestionConfig.WEIGHT_DICTIONARY
        SuggestionSource.TYPO -> SuggestionConfig.WEIGHT_TYPO
        SuggestionSource.CONTEXT -> SuggestionConfig.WEIGHT_CONTEXT
        SuggestionSource.TOUCH -> SuggestionConfig.WEIGHT_TOUCH
        SuggestionSource.SWIPE -> SuggestionConfig.WEIGHT_SWIPE
        SuggestionSource.LAYOUT -> SuggestionConfig.WEIGHT_LAYOUT
    }

    /** Бонусы кандидата: префикс, набранное слово, слово пользователя. */
    private fun bonusOf(
        candidate: PipelineCandidate,
        request: PipelineRequest
    ): Double {
        var bonus = 0.0
        if (request.prefix.isNotEmpty() && candidate.word.startsWith(request.prefix)) {
            bonus += SuggestionConfig.BONUS_PREFIX +
                SuggestionConfig.BONUS_PREFIX_CHAR * request.prefix.length
        }
        if (candidate.flags and CandidateFlags.TYPED != 0 &&
            candidate.flags and CandidateFlags.HIDDEN == 0
        ) {
            bonus += SuggestionConfig.BONUS_TYPED_VALID
        }
        if (candidate.flags and CandidateFlags.USER_WORD != 0) {
            bonus += SuggestionConfig.BONUS_USER_WORD
        }
        if (candidate.flags and CandidateFlags.YO != 0) {
            bonus += SuggestionConfig.BONUS_YO
        }
        return bonus
    }

    // --- отбор и раскладка ----------------------------------------------------

    /**
     * Отбор: нецензурные слова убираются, если настройка выключена, слова
     * пользователя отмечаются, кандидаты сортируются по оценке.
     */
    private fun rank(
        candidates: Collection<PipelineCandidate>,
        request: PipelineRequest
    ): List<PipelineCandidate> {
        val dictionary = engine.dictionaryFor(request.language)
        val allowProfanity = engine.service.profanitySuggestionsEnabled
        val result = ArrayList<PipelineCandidate>(candidates.size)
        for (candidate in candidates) {
            if (!allowProfanity && dictionary.isProfaneWord(candidate.word)) continue
            result.add(candidate)
        }
        for (candidate in result) {
            if (candidate.flags and CandidateFlags.USER_WORD != 0) continue
            if (candidate.flags and CandidateFlags.TYPED != 0) continue
            if (engine.isUserWord(candidate.word, request.language, request.inputContext.type)) {
                candidate.flags = candidate.flags or CandidateFlags.USER_WORD
            }
        }
        result.sortWith(
            compareByDescending<PipelineCandidate> { it.score }.thenBy { it.word }
        )
        return result
    }

    /**
     * Раскладка трёх слотов как у Gboard: в центре лучший вариант, слева и
     * справа следующие.
     *
     * Набранное слово, если оно настоящее, занимает один из слотов и
     * показывается в кавычках. Если вероятнее поправка, она оказывается в
     * центре и выделяется.
     */
    private fun arrange(
        ranked: List<PipelineCandidate>,
        candidates: Map<String, PipelineCandidate>,
        request: PipelineRequest
    ): List<PipelineSlot> {
        val visible = ranked.filter { it.flags and CandidateFlags.HIDDEN == 0 }
        val chosen = ArrayList<PipelineCandidate>(3)
        for (candidate in visible) {
            if (chosen.size >= 3) break
            chosen.add(candidate)
        }
        // Набранное слово показывается всегда, даже если оно не в тройке.
        val typed = request.typed
        if (typed.isNotEmpty()) {
            val typedCandidate = candidates[normalize(typed)]
            if (typedCandidate != null && typedCandidate.flags and CandidateFlags.HIDDEN == 0 &&
                !chosen.contains(typedCandidate)
            ) {
                if (chosen.size >= 3) chosen[2] = typedCandidate else chosen.add(typedCandidate)
            }
        }
        chosen.sortWith(
            compareByDescending<PipelineCandidate> { it.score }.thenBy { it.word }
        )
        return listOf(
            slotOf(chosen.getOrNull(1)),
            slotOf(chosen.getOrNull(0)),
            slotOf(chosen.getOrNull(2))
        )
    }

    /** Слот строки подсказок. */
    private fun slotOf(candidate: PipelineCandidate?): PipelineSlot {
        if (candidate == null) {
            return PipelineSlot("", "", SuggestionAction.REPLACE_CURRENT, "", false, 0.0)
        }
        val highlighted = candidate.flags and CandidateFlags.CORRECTION != 0
        return PipelineSlot(
            word = candidate.word,
            label = candidate.label,
            action = candidate.action,
            original = candidate.original,
            highlighted = highlighted,
            score = candidate.score
        )
    }

    // --- решение об автопоправке -----------------------------------------------

    /**
     * Решение об автопоправке: то же сравнение оценок, что и в строке
     * подсказок, только строже.
     *
     * Пробел заменяет слово, только когда исправление заметно вероятнее
     * набранного. Исправление по попаданиям сравнивается по своей оценке:
     * порог настраивается в настройках.
     */
    private fun decideAutocorrect(
        candidates: Map<String, PipelineCandidate>,
        ranked: List<PipelineCandidate>,
        request: PipelineRequest
    ): AutocorrectDecision? {
        val typed = request.typed
        if (typed.length < TYPO_MIN_LENGTH) return null
        val typedCandidate = candidates[normalize(typed)] ?: return null
        var best: PipelineCandidate? = null
        for (candidate in ranked) {
            if (candidate.flags and CandidateFlags.CORRECTION == 0) continue
            if (best == null || candidate.score > best.score) best = candidate
        }
        val correction = best ?: return null
        if (correction.flags and CandidateFlags.YO != 0) {
            // «Ё» восстанавливается по пробелу только при сильной поддержке
            // контекста: иначе слово остаётся как набрано.
            if (correction.yoGain < SuggestionConfig.YO_AUTOCORRECT_MIN_GAIN) return null
            return AutocorrectDecision(correction.word, correction.yoGain, correction.yoGain)
        }
        if (correction.flags and CandidateFlags.TOUCH != 0) {
            val gain = engine.touchGain(typed) ?: return null
            if (gain < engine.touchThreshold()) return null
            return AutocorrectDecision(correction.word, gain, gain)
        }
        if (correction.flags and CandidateFlags.TRANSLATION != 0) {
            // Перевод по таблице раскладок: слово посчитано буква в букву,
            // поэтому он увереннее любой правки опечатки.
            if (correction.layoutGain < SuggestionConfig.LAYOUT_AUTOCORRECT_MIN_GAIN) {
                return null
            }
            return AutocorrectDecision(
                correction.word,
                correction.layoutGain,
                correction.layoutGain
            )
        }
        val margin = correction.score - typedCandidate.score
        if (margin < SuggestionConfig.AUTOCORRECT_MIN_MARGIN) return null
        // Поправка должна быть популярнее того, что пользователь набирает.
        if (correction.frequency <= 0.0) return null
        // Настоящее слово словаря меняется только на намного более частое:
        // «првиет» — опечатка, а «код» — не «кода».
        if (typedCandidate.frequency > 0.0 &&
            correction.frequency <
            typedCandidate.frequency * SuggestionConfig.CORRECTION_FREQUENCY_RATIO
        ) {
            return null
        }
        return AutocorrectDecision(correction.word, margin, margin)
    }

    // --- служебное ------------------------------------------------------------

    /** Кандидат по ключу: регистр и «ё» в ключ не входят. */
    private fun candidate(
        out: MutableMap<String, PipelineCandidate>,
        word: String
    ): PipelineCandidate {
        val key = normalize(word)
        var candidate = out[key]
        if (candidate == null) {
            candidate = PipelineCandidate(word)
            out[key] = candidate
        }
        return candidate
    }

    /** Ключ кандидата: слово в нижнем регистре, «ё» приравнено к «е». */
    private fun normalize(word: String): String = word.lowercase().replace('ё', 'е')

    /** Ключ кеша: контекст, префикс, набранное слово и выражение. */
    private fun cacheKey(request: PipelineRequest): String = buildString {
        append(request.language.name)
        append('|')
        append(request.inputContext.type.name)
        append('|')
        append(request.context.joinToString(" "))
        append('|')
        append(request.prefix)
        // Набранное слово входит в ключ: префикс у «ghbdtn» и у «ghbdtn2»
        // один и тот же, а перевод по таблице раскладок — разный.
        append('|')
        append(request.typed)
        // Выражение входит в ключ: префикс у «25*4» и у «25*8» один и тот же,
        // а результаты разные.
        append('|')
        append(request.expression?.expression.orEmpty())
        // Свайп входит в ключ: у разных жестов разные слова.
        if (request.swipeId > 0) {
            append('|')
            append(request.swipeId)
        }
    }

    /** Пауза между расчётами: подсказки не пересчитываются чаще раза в 50 мс. */
    private fun throttleDelay(): Long {
        val elapsed = SystemClock.uptimeMillis() - lastComputeUptime
        return if (elapsed >= SuggestionConfig.COMPUTE_INTERVAL_MS) {
            0L
        } else {
            SuggestionConfig.COMPUTE_INTERVAL_MS - elapsed
        }
    }

    /** Снимок расчёта для отладочной панели. */
    private fun publishDebug(result: PipelineResult, request: PipelineRequest) {
        val lines = ArrayList<String>(result.ranked.size)
        var position = 1
        for (candidate in result.ranked) {
            val parts = StringBuilder()
            for ((source, probability) in candidate.parts) {
                if (parts.isNotEmpty()) parts.append(" | ")
                val weight = candidate.weights[source] ?: 0.0
                parts.append(source.name.lowercase())
                parts.append('=')
                parts.append(String.format(Locale.US, "%.2f", probability))
                parts.append(" w=")
                parts.append(String.format(Locale.US, "%.2f", weight))
            }
            val flags = StringBuilder()
            if (candidate.flags and CandidateFlags.CORRECTION != 0) flags.append("правка")
            if (candidate.flags and CandidateFlags.TYPED != 0) flags.append("набрано")
            if (candidate.flags and CandidateFlags.USER_WORD != 0) flags.append("своё")
            if (candidate.flags and CandidateFlags.SWIPE != 0) flags.append("свайп")
            if (candidate.flags and CandidateFlags.TRANSLATION != 0) flags.append("перевод")
            if (candidate.flags and CandidateFlags.HIDDEN != 0) flags.append("скрыто")
            val mark = if (flags.isNotEmpty()) " [${flags}]" else ""
            lines.add(
                "$position. ${candidate.word} " +
                    "score=${String.format(Locale.US, "%.3f", candidate.score)}$mark :: $parts"
            )
            position++
        }
        SuggestionDebugStore.snapshot = SuggestionDebugSnapshot(
            time = System.currentTimeMillis(),
            context = request.context.joinToString(" "),
            prefix = request.prefix,
            typed = request.typed,
            language = if (request.language == Language.RU) "ru" else "en",
            type = request.inputContext.type.name,
            lines = lines,
            timings = result.timings,
            total = result.total,
            decision = result.decision?.let {
                "${it.word} (уверенность ${String.format(Locale.US, "%.2f", it.confidence)})"
            } ?: "нет"
        )
    }
}

/**
 * Перевод по таблице раскладок занимает первый слот строки подсказок.
 *
 * Набранного слова нет в словаре текущей раскладки, а перевод по таблице
 * раскладок — слово словаря другой: «ghbdtn» вместо «привет». Такой перевод
 * показывается первым, и нажатие заменяет набранное слово переводом.
 *
 * Отдельная функция, а не метод конвейера: её считает юнит-тест на JVM.
 */
internal fun applyLayoutHint(
    slots: List<PipelineSlot>,
    hint: LayoutTranslation.Hint?
): List<PipelineSlot> {
    if (hint == null) return slots
    val result = ArrayList<PipelineSlot>(3)
    result.add(
        PipelineSlot(
            word = hint.word,
            label = hint.word,
            action = SuggestionAction.REPLACE_CURRENT,
            original = hint.original,
            highlighted = true,
            score = Double.POSITIVE_INFINITY
        )
    )
    for (index in 1 until 3) {
        result.add(
            slots.getOrNull(index) ?:
                PipelineSlot("", "", SuggestionAction.REPLACE_CURRENT, "", false, 0.0)
        )
    }
    return result
}

/**
 * Результат вычисления занимает первый слот строки подсказок.
 *
 * Набранное выражение («25*4», «5 км в мили») словом не является, и слова
 * вместо него бесполезны: в первом слоте стоит результат, а остальные
 * остаются как были.
 *
 * Отдельная функция, а не метод конвейера: её считает юнит-тест на JVM.
 */
internal fun applyExpressionHint(
    slots: List<PipelineSlot>,
    hint: ExpressionHints.Hint?
): List<PipelineSlot> {
    if (hint == null) return slots
    val result = ArrayList<PipelineSlot>(3)
    result.add(
        PipelineSlot(
            word = hint.result,
            label = hint.result,
            action = SuggestionAction.INSERT_RESULT,
            original = hint.expression,
            highlighted = false,
            score = Double.POSITIVE_INFINITY,
            spanLength = hint.length
        )
    )
    for (index in 1 until 3) {
        result.add(
            slots.getOrNull(index) ?:
                PipelineSlot("", "", SuggestionAction.REPLACE_CURRENT, "", false, 0.0)
        )
    }
    return result
}
