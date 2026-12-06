package com.example.emptykeyboard

import com.example.emptykeyboard.EmptyKeyboardService.Language

/**
 * Возможности языков подсказок: единая таблица для кода, тестов и README.
 *
 * Таблица отвечает на один вопрос: какие части офлайн-предсказания реально
 * поставляются для языка. Словарь нужен всегда, n-граммы и нейросеть —
 * необязательные надстройки: без их файлов клавиатура работает, но
 * подсказки беднее (см. [SuggestionEngine.NgramStore] и [NeuralReranker]).
 *
 * Имена файлов здесь — источник истины. Таблица проверяется тестом
 * [LanguageAssetsTest]: заявленная возможность должна совпадать с наличием
 * сжатого asset, а отсутствующая модель не должна упоминаться в README.
 */
internal object LanguageAssets {

    /** Вид данных языка. */
    enum class Capability {
        /** Бинарный словарь словоформ и частот. */
        DICTIONARY,

        /** N-граммы корпуса: предсказание следующего слова. */
        NGRAMS,

        /** Нейросетевой переранжировщик кандидатов n-грамм. */
        NEURAL
    }

    const val DICT_RU = "dict_ru.bin"
    const val DICT_EN = "dict_en.bin"
    const val NGRAMS_RU = "ngrams_ru.bin"
    const val NGRAMS_EN = "ngrams_en.bin"
    const val NEURAL_RU_MODEL = "neural_ru.tflite"
    const val NEURAL_RU_MAP = "neural_ru.map"
    const val NEURAL_EN_MODEL = "neural_en.tflite"
    const val NEURAL_EN_MAP = "neural_en.map"

    /**
     * Что поставляется для языка.
     *
     * [ngramAsset] и [neuralModelAsset] равны `null`, если данных нет:
     * движок тогда не пытается открыть файл и не обещает функцию.
     */
    data class Support(
        val language: Language,
        val dictionaryAsset: String,
        val ngramAsset: String?,
        val neuralModelAsset: String?,
        val neuralMapAsset: String?
    ) {
        fun has(capability: Capability): Boolean = when (capability) {
            Capability.DICTIONARY -> true
            Capability.NGRAMS -> ngramAsset != null
            Capability.NEURAL -> neuralModelAsset != null && neuralMapAsset != null
        }

        val capabilities: Set<Capability>
            get() = Capability.values().filterTo(LinkedHashSet()) { has(it) }
    }

    /** Русский: словарь, n-граммы и нейросеть поставляются. */
    val RU = Support(
        language = Language.RU,
        dictionaryAsset = DICT_RU,
        ngramAsset = NGRAMS_RU,
        neuralModelAsset = NEURAL_RU_MODEL,
        neuralMapAsset = NEURAL_RU_MAP
    )

    /**
     * Английский: словарь и n-граммы. Нейросети нет — её файлы не
     * поставляются, и таблица это честно отражает.
     */
    val EN = Support(
        language = Language.EN,
        dictionaryAsset = DICT_EN,
        ngramAsset = NGRAMS_EN,
        neuralModelAsset = null,
        neuralMapAsset = null
    )

    val ALL: List<Support> = listOf(RU, EN)

    fun of(language: Language): Support =
        if (language == Language.RU) RU else EN

    /** Имя файла словаря языка: используется открытием словаря. */
    fun dictionaryAsset(language: Language): String = of(language).dictionaryAsset
}
