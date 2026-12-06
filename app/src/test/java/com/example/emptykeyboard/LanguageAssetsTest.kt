package com.example.emptykeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Возможности языков и честная деградация.
 *
 * Проверяется главное обещание P6: таблица [LanguageAssets] совпадает с
 * тем, что реально поставляется в assets, а отсутствие необязательных
 * файлов (n-грамм или нейросети) не ломает подсказки.
 */
class LanguageAssetsTest {

    private fun assetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
            File("../app/src/main/assets")
        )
        for (candidate in candidates) {
            if (File(candidate, "dict_ru.bin.br").exists()) return candidate
        }
        throw AssertionError("не найден каталог со сжатыми ассетами")
    }

    /** Каталог с распакованными бинарниками: тест запускается из корня модуля. */
    private fun lmDir(): File {
        val candidates = listOf(
            File("lm"),
            File("../lm"),
            File("app/lm"),
            File("src/main/assets"),
            File("app/src/main/assets"),
            File("../app/src/main/assets")
        )
        for (candidate in candidates) {
            if (File(candidate, "dict_ru.bin").exists()) return candidate
        }
        throw AssertionError("не найден каталог с бинарниками словаря")
    }

    @Test
    fun таблицаСовпадаетСАссетами() {
        val assets = assetsDir()
        for (support in LanguageAssets.ALL) {
            for (capability in LanguageAssets.Capability.values()) {
                val names = when (capability) {
                    LanguageAssets.Capability.DICTIONARY ->
                        listOf(support.dictionaryAsset)
                    LanguageAssets.Capability.NGRAMS ->
                        listOfNotNull(support.ngramAsset)
                    LanguageAssets.Capability.NEURAL ->
                        listOfNotNull(support.neuralModelAsset, support.neuralMapAsset)
                }
                val present = names.isNotEmpty() &&
                    names.all { File(assets, "$it.br").isFile }
                assertEquals(
                    "${support.language} / $capability: таблица говорит " +
                        "${support.has(capability)}, а файлы ($names) " +
                        (if (present) "есть" else "отсутствуют"),
                    support.has(capability),
                    present
                )
            }
        }
    }

    @Test
    fun уКаждогоЯзыкаЕстьСловарьИNграммы() {
        for (support in LanguageAssets.ALL) {
            assertTrue(
                "${support.language}: нет словаря",
                support.has(LanguageAssets.Capability.DICTIONARY)
            )
            assertTrue(
                "${support.language}: нет n-грамм",
                support.has(LanguageAssets.Capability.NGRAMS)
            )
        }
    }

    @Test
    fun английскаяНейросетьНеЗаявленаБезФайлов() {
        assertFalse(
            "нейросеть EN заявлена, хотя её файлы не поставляются",
            LanguageAssets.EN.has(LanguageAssets.Capability.NEURAL)
        )
        assertNull(LanguageAssets.EN.neuralModelAsset)
        assertNull(LanguageAssets.EN.neuralMapAsset)
        assertTrue(
            "русская нейросеть должна остаться",
            LanguageAssets.RU.has(LanguageAssets.Capability.NEURAL)
        )
    }

    @Test
    fun безNграммПодсказкиДеградируютБезПадения() {
        val dictionary = WordDictionary()
        assertTrue(
            "словарь EN не открылся",
            dictionary.openFile(File(lmDir(), LanguageAssets.DICT_EN))
        )
        val ngrams = SuggestionEngine.NgramStore()
        try {
            assertFalse(
                "отсутствующий файл n-грамм не должен открываться",
                ngrams.openFile(File(lmDir(), "ngrams_en_missing.bin"), dictionary)
            )
            assertFalse("n-граммы не должны быть готовы", ngrams.isReady)
            val pool = ngrams.continuations(-1, -1, -1)
            assertTrue(
                "без n-грамм пул продолжений должен быть пустым",
                pool.entries.isEmpty()
            )
            val word = dictionary.exactIndex("hello")
            assertTrue("словарь EN работает без n-грамм", word >= 0)
            assertTrue("пул по одному слову пуст", ngrams.continuations(-1, -1, word).entries.isEmpty())
        } finally {
            ngrams.close()
            dictionary.close()
        }
    }

    @Test
    fun безНейросетиОценкиНеПодменяются() {
        val neural = NeuralReranker(
            modelAsset = "neural_en_missing.tflite",
            mapAsset = "neural_en_missing.map"
        )
        val dictionary = WordDictionary()
        try {
            assertFalse("нейросеть без файлов не готова", neural.isReady)
            assertNull(
                "без модели оценок быть не должно",
                neural.score(listOf("i"), listOf(1), dictionary)
            )
        } finally {
            dictionary.close()
            neural.close()
        }
    }

    @Test
    fun словарьИNграммыАнглийскогоСовместимы() {
        val dictionary = WordDictionary()
        val ngrams = SuggestionEngine.NgramStore()
        try {
            assertTrue(
                "словарь EN не открылся",
                dictionary.openFile(File(lmDir(), LanguageAssets.DICT_EN))
            )
            assertTrue(
                "n-граммы EN не открылись",
                ngrams.openFile(File(lmDir(), LanguageAssets.NGRAMS_EN), dictionary)
            )
            assertTrue("n-граммы EN пусты", ngrams.isReady)
        } finally {
            ngrams.close()
            dictionary.close()
        }
    }

    @Test
    fun английскиеСловаПредсказываютсяПоКонтексту() {
        val dictionary = WordDictionary()
        val ngrams = SuggestionEngine.NgramStore()
        try {
            assertTrue(dictionary.openFile(File(lmDir(), LanguageAssets.DICT_EN)))
            assertTrue(ngrams.openFile(File(lmDir(), LanguageAssets.NGRAMS_EN), dictionary))
            val afterILove = words(dictionary, ngrams, listOf("i", "love"))
            assertTrue("после «i love» нет «you»: $afterILove", afterILove.contains("you"))
            val afterThankYou = words(dictionary, ngrams, listOf("thank", "you"))
            assertTrue(
                "после «thank you» нет «for»: $afterThankYou",
                afterThankYou.contains("for")
            )
            val afterHowAre = words(dictionary, ngrams, listOf("how", "are"))
            assertTrue("после «how are» нет «you»: $afterHowAre", afterHowAre.contains("you"))
        } finally {
            ngrams.close()
            dictionary.close()
        }
    }

    @Test
    fun английскийСловарьДописываетСлова() {
        val dictionary = WordDictionary()
        try {
            assertTrue(dictionary.openFile(File(lmDir(), LanguageAssets.DICT_EN)))
            val range = dictionary.rangeForPrefix("hel")
            val top = dictionary.topByFrequency(range[0], range[1], 5)
                .mapNotNull { dictionary.wordAt(it.index) }
            assertTrue("по префиксу «hel» нет «hello»: $top", top.contains("hello"))
        } finally {
            dictionary.close()
        }
    }

    /** Слова пула продолжений в порядке убывания оценки. */
    private fun words(
        dictionary: WordDictionary,
        ngrams: SuggestionEngine.NgramStore,
        context: List<String>
    ): List<String> {
        val ids = context.map { dictionary.exactIndex(it) }
        val pool = ngrams.continuations(
            ids.getOrNull(ids.size - 3) ?: -1,
            ids.getOrNull(ids.size - 2) ?: -1,
            ids.lastOrNull() ?: -1
        )
        return pool.entries
            .sortedByDescending { it.score }
            .mapNotNull { dictionary.wordAt(it.index) }
    }
}
