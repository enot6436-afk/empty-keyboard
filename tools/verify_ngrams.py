#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Проверка бинарных n-грамм: читает файл тем же способом, что и приложение.

Открывает ngrams_ru.bin как массив записей, ищет продолжения бинарным
поиском (первое слово биграммы, два первых слова триграммы, три первых
слова квадрирграммы) и собирает кандидатов по Stupid Backoff: продолжения
берутся из самой длинной n-граммы, у которой они есть, каждый откат на
уровень вниз умножает оценку на 0.4. Проверяет порядок в файле и то, что
клавиатура обещает: после «как у тебя» подсказывается «дела», после
«спасибо за» — «помощь», а при префиксе слово дописывается.
"""

import struct
import sys

MAGIC = b"EKNG"
BIGRAM_ENTRY = 12
TRIGRAM_ENTRY = 16
QUADGRAM_ENTRY = 20
CANDIDATE_LIMIT = 12
BIGRAM_BACKOFF = 0.4
UNIGRAM_BACKOFF = 0.16
NGRAM_CONTEXT_WEIGHT = 1000.0
PREFIX_MATCH_BONUS = 50_000.0
PREFIX_LENGTH_BONUS = 5_000.0

sys.path.insert(0, __file__.rsplit("/", 1)[0])
from verify_dictionary import Dictionary  # noqa: E402


class NgramFile:
    def __init__(self, path):
        with open(path, "rb") as handle:
            self.data = handle.read()
        (magic, version, lang, dictionary_words, bigram_count, trigram_count,
         quadgram_count, bigram_offset, trigram_offset, quadgram_offset,
         tokens) = struct.unpack_from("<4s10I", self.data, 0)
        assert magic == MAGIC, magic
        assert version == 2, version
        self.dictionary_words = dictionary_words
        self.bigram_count = bigram_count
        self.trigram_count = trigram_count
        self.quadgram_count = quadgram_count
        self.bigram_offset = bigram_offset
        self.trigram_offset = trigram_offset
        self.quadgram_offset = quadgram_offset
        expected = (quadgram_offset + quadgram_count * QUADGRAM_ENTRY)
        assert expected == len(self.data), "файл короче таблиц"

    def bigram_at(self, index):
        base = self.bigram_offset + index * BIGRAM_ENTRY
        return struct.unpack_from("<III", self.data, base)

    def trigram_at(self, index):
        base = self.trigram_offset + index * TRIGRAM_ENTRY
        return struct.unpack_from("<IIII", self.data, base)

    def quadgram_at(self, index):
        base = self.quadgram_offset + index * QUADGRAM_ENTRY
        return struct.unpack_from("<IIIII", self.data, base)

    def bigrams_after(self, word_id):
        """Продолжения биграммы бинарным поиском — как NgramStore.bigramsAfter."""
        low, high = 0, self.bigram_count
        while low < high:
            middle = (low + high) // 2
            if self.bigram_at(middle)[0] < word_id:
                low = middle + 1
            else:
                high = middle
        result = []
        while low < self.bigram_count and len(result) < CANDIDATE_LIMIT:
            first, second, count = self.bigram_at(low)
            if first != word_id:
                break
            result.append((second, count))
            low += 1
        return result

    def trigrams_after(self, first_id, second_id):
        """Продолжения триграммы бинарным поиском — как NgramStore.trigramsAfter."""
        low, high = 0, self.trigram_count
        while low < high:
            middle = (low + high) // 2
            first, second, _, _ = self.trigram_at(middle)
            if first < first_id or (first == first_id and second < second_id):
                low = middle + 1
            else:
                high = middle
        result = []
        while low < self.trigram_count and len(result) < CANDIDATE_LIMIT:
            first, second, third, count = self.trigram_at(low)
            if first != first_id or second != second_id:
                break
            result.append((third, count))
            low += 1
        return result

    def quadgrams_after(self, first_id, second_id, third_id):
        """Продолжения квадрирграммы — как NgramStore.quadrigramsAfter."""
        low, high = 0, self.quadgram_count
        while low < high:
            middle = (low + high) // 2
            first, second, third, _, _ = self.quadgram_at(middle)
            if (first < first_id or (first == first_id and second < second_id) or
                    (first == first_id and second == second_id and third < third_id)):
                low = middle + 1
            else:
                high = middle
        result = []
        while low < self.quadgram_count and len(result) < CANDIDATE_LIMIT:
            first, second, third, fourth, count = self.quadgram_at(low)
            if first != first_id or second != second_id or third != third_id:
                break
            result.append((fourth, count))
            low += 1
        return result


def check_order(ngrams):
    """Порядок в файле: группы по первым словам, внутри — частота по убыванию."""
    previous = (-1, -1, 0)
    for index in range(ngrams.bigram_count):
        first, _, count = ngrams.bigram_at(index)
        assert first >= previous[0], "биграммы: нарушен порядок первых слов"
        if first == previous[0]:
            assert count <= previous[2], "биграммы: частота не по убыванию в группе"
        previous = (first, -1, count)
    previous = (-1, -1, -1, 0)
    for index in range(ngrams.trigram_count):
        first, second, _, count = ngrams.trigram_at(index)
        assert (first, second) >= previous[:2], "триграммы: нарушен порядок первых слов"
        if (first, second) == previous[:2]:
            assert count <= previous[3], "триграммы: частота не по убыванию в группе"
        previous = (first, second, -1, count)
    previous = (-1, -1, -1, 0)
    for index in range(ngrams.quadgram_count):
        first, second, third, _, count = ngrams.quadgram_at(index)
        key = (first, second, third)
        assert key >= previous[:3], "квадрирграммы: нарушен порядок первых слов"
        if key == previous[:3]:
            assert count <= previous[3], "квадрирграммы: частота не по убыванию в группе"
        previous = (first, second, third, count)
    print("порядок в файле: ок")


def continuations(ngrams, dictionary, context):
    """Продолжения контекста по лестнице Stupid Backoff — как
    SuggestionEngine.corpusContinuations."""
    last = dictionary.exact_index(context[-1])
    if last < 0:
        return {}
    previous = dictionary.exact_index(context[-2]) if len(context) >= 2 else -1
    before_previous = dictionary.exact_index(context[-3]) if len(context) >= 3 else -1

    def rated(entries, scale):
        return {word_id: scale * count for word_id, count in entries}

    if before_previous >= 0 and previous >= 0:
        quad = ngrams.quadgrams_after(before_previous, previous, last)
        if quad:
            return rated(quad, 1.0)
        tri = ngrams.trigrams_after(previous, last)
        if tri:
            return rated(tri, BIGRAM_BACKOFF)
        bi = ngrams.bigrams_after(last)
        return rated(bi, UNIGRAM_BACKOFF) if bi else {}
    if previous >= 0:
        tri = ngrams.trigrams_after(previous, last)
        if tri:
            return rated(tri, 1.0)
        bi = ngrams.bigrams_after(last)
        return rated(bi, BIGRAM_BACKOFF) if bi else {}
    bi = ngrams.bigrams_after(last)
    return rated(bi, 1.0)


def next_word_top(ngrams, dictionary, context):
    """Топ следующего слова — как SuggestionEngine.corpusPool."""
    pool = continuations(ngrams, dictionary, context)
    if not pool:
        pool = {index: UNIGRAM_BACKOFF * frequency
                for index, frequency in dictionary.top[:12]}
    rated = {dictionary.word(word_id): score for word_id, score in pool.items()}
    return sorted(rated.items(), key=lambda pair: (-pair[1], pair[0]))[:3]


def word_frequency(dictionary, index):
    """Частота слова словаря по индексу — как WordDictionary.frequencyAt."""
    return dictionary.block(index // dictionary.block_size)[index % dictionary.block_size][1]


def prefix_top(ngrams, dictionary, context, prefix):
    """Топ дописывания слова — как конвейер подсказок.

    Кандидаты словаря по префиксу плюс продолжения n-грамм контекста, которые
    начинаются с префикса: контекст поднимает слово вверх.
    """
    lo, hi = dictionary.range_for_prefix(prefix)
    candidates = {}
    for index, frequency in dictionary.top_by_frequency(lo, hi, CANDIDATE_LIMIT):
        candidates[dictionary.word(index)] = frequency
    cont_scores = {}
    for word_id, score in continuations(ngrams, dictionary, context).items():
        word = dictionary.word(word_id)
        if not word.startswith(prefix):
            continue
        cont_scores[word] = score
        if word not in candidates:
            candidates[word] = word_frequency(dictionary, word_id)
    bonus = PREFIX_MATCH_BONUS + len(prefix) * PREFIX_LENGTH_BONUS
    rated = {
        word: frequency + bonus + NGRAM_CONTEXT_WEIGHT * cont_scores.get(word, 0.0)
        for word, frequency in candidates.items()
    }
    return sorted(rated.items(), key=lambda pair: (-pair[1], pair[0]))[:3]


def check_predictions(ngrams, dictionary):
    """Проверки, которые обещает клавиатура.

    После «как у тебя» подсказывается «дела», после «спасибо за» — «помощь»,
    а при префиксе слово дописывается по контексту.
    """
    for context in ["как у тебя", "спасибо за", "я не", "не за что", "я тебя"]:
        top = next_word_top(ngrams, dictionary, context.split())
        print("%-12s -> %s" % (context, " ".join(word for word, _ in top)))

    for context, prefix in [("как у тебя", "д"), ("спасибо за", "п")]:
        top = prefix_top(ngrams, dictionary, context.split(), prefix)
        print("%-12s + %s -> %s" % (context, prefix, " ".join(word for word, _ in top)))

    top = next_word_top(ngrams, dictionary, "как у тебя".split())
    words = [word for word, _ in top]
    assert "дела" in words, "после «как у тебя» нет «дела»: %s" % words
    assert words[0] == "дела", "после «как у тебя» первым не «дела»: %s" % words

    top = next_word_top(ngrams, dictionary, "спасибо за".split())
    words = [word for word, _ in top]
    assert "помощь" in words, "после «спасибо за» нет «помощь»: %s" % words
    assert words[0] == "помощь", "после «спасибо за» первым не «помощь»: %s" % words

    top = prefix_top(ngrams, dictionary, "как у тебя".split(), "д")
    words = [word for word, _ in top]
    assert words[0] == "дела", "после «как у тебя» + «д» первым не «дела»: %s" % words

    print("предсказания по контексту: ок")


def main():
    dictionary = Dictionary("app/src/main/assets/dict_ru.bin")
    ngrams = NgramFile("app/src/main/assets/ngrams_ru.bin")
    assert ngrams.dictionary_words == dictionary.count, "n-граммы не совпадают со словарём"
    print("биграмм:", ngrams.bigram_count, "триграмм:", ngrams.trigram_count,
          "квадрирграмм:", ngrams.quadgram_count,
          "слов словаря:", ngrams.dictionary_words)
    check_order(ngrams)
    check_predictions(ngrams, dictionary)

    print("\nвсе проверки пройдены")


if __name__ == "__main__":
    main()
