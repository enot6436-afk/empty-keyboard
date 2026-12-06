#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Сборка бинарных n-грамм подсказок (app/src/main/assets/ngrams_ru.bin).

Источник — OpenSubtitles 2018 (выгрузка OPUS, моноязычный текст), тот же
корпус, из которого собраны частоты слов в dict_ru.bin (см.
app/src/main/assets/ATTRIBUTION.md). Taiga не подходит: новостные тексты
распространяются только для некоммерческого использования, а OpenSubtitles
уже используется словарём подсказок.

Слова в n-граммах — индексы слов словаря dict_ru.bin, поэтому файл не хранит
текст слов и остаётся компактным. Слова, которых нет в словаре, разрывают
цепочку: ровно так же движок подсказок не может продолжить n-грамму словом
без индекса.

Формат файла (little-endian):

  header (64 байта)
  bigrams : bigramCount × 12 байт — u32 id1, u32 id2, u32 частота,
            отсортировано по (id1, частота по убыванию, id2)
  trigrams: trigramCount × 16 байт — u32 id1, u32 id2, u32 id3, u32 частота,
            отсортировано по (id1, id2, частота по убыванию, id3)
  quadrams: quadgramCount × 20 байт — u32 id1..id4, u32 частота,
            отсортировано по (id1, id2, id3, частота по убыванию, id4)

Квадрирграммы дают предсказание по трём последним словам контекста: чистой
триграммы (по двум словам) для этого мало — после «как у тебя» самое частое
продолжение «есть», а по трём словам — «дела». Движок берёт продолжения из
самой длинной n-граммы, у которой они есть, — Stupid Backoff.

Внутри группы с одинаковым первым словом (у триграмм — двумя первыми, у
квадрирграмм — тремя) продолжения лежат по убыванию частоты: бинарный поиск
по индексам слов находит группу, а её начало — самые частые продолжения,
так что читаются первые записи, а не вся группа. Файл не читается целиком:
приложение отображает его в память и читает нужные записи.

Подсчёт идёт потоком с обрезкой памяти: каждые PRUNE_TOKENS токенов счётчики
редкие сочетания отбрасываются, поэтому память остаётся ограниченной даже
на корпусе в сотни миллионов токенов. Параметр --max-tokens ограничивает
чтение первыми N токенами: это позволяет воспроизвести сборку на меньшем
объёме и явно указывает, что корпус прочитан не целиком.
"""

import argparse
import gzip
import os
import re
import shutil
import struct
import sys
import urllib.request

MAGIC = b"EKNG"
VERSION = 2

BLOCK_SIZE = 64

# Токены: подряд идущие буквы. Регистр приводится к нижнему заранее.
RU_TOKEN = re.compile(r"[а-яё]+")
EN_TOKEN = re.compile(r"[a-z]+")

# Конец предложения: после него n-грамма не продолжается. Перевод строки
# концом предложения не считается — реплики субтитров часто делят одно
# предложение на несколько строк.
SENTENCE_SPLIT = re.compile(r"[.!?…]+")

SOURCES = {
    "ru": ("ru.txt.gz",
           "https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2018/mono/ru.txt.gz"),
    "en": ("en.txt.gz",
           "https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2018/mono/en.txt.gz"),
}


def log(message):
    print("[ngram] " + message, flush=True)


def download(url, target):
    if os.path.exists(target) and os.path.getsize(target) > 0:
        log("кеш " + os.path.basename(target))
        return target
    log("скачиваю " + url)
    tmp = target + ".part"
    with urllib.request.urlopen(url, timeout=300) as response, open(tmp, "wb") as out:
        shutil.copyfileobj(response, out, 1024 * 1024)
    os.replace(tmp, target)
    return target


def varint(data, pos):
    value = 0
    shift = 0
    while True:
        byte = data[pos]
        pos += 1
        value |= (byte & 0x7F) << shift
        if not byte & 0x80:
            return value, pos
        shift += 7


def read_dictionary(path):
    """Слова словаря в порядке индексов: по ним n-грамма получает индексы слов."""
    with open(path, "rb") as handle:
        data = handle.read()
    (magic, version, lang, count, block_size, block_count, index_off,
     summary_off, prof_off, prof_count, data_off, top_off, top_count,
     alphabet) = struct.unpack_from("<4s13I", data, 0)
    assert magic == b"EKWD", magic
    assert version == 1, version
    words = []
    for block in range(block_count):
        pos = struct.unpack_from("<I", data, index_off + block * 4)[0]
        entries = data[pos]
        pos += 1
        length = data[pos]
        pos += 1
        word = data[pos:pos + length]
        pos += length
        freq, pos = varint(data, pos)
        words.append(word)
        for _ in range(entries - 1):
            shared = data[pos]
            pos += 1
            length = data[pos]
            pos += 1
            suffix = data[pos:pos + length]
            pos += length
            freq, pos = varint(data, pos)
            word = word[:shared] + suffix
            words.append(word)
    assert len(words) == count, "словарь прочитан не полностью"
    return [w.decode("utf-8") for w in words]


def prune(counter, keep):
    """Оставляет самые частые сочетания: память не растёт без предела."""
    if len(counter) <= keep:
        return counter
    ranked = sorted(counter.items(), key=lambda item: -item[1])
    return dict(ranked[:keep])


def count_ngrams(corpus_path, vocabulary, token_re,
                 max_bigrams, max_trigrams, max_quadgrams, prune_tokens,
                 max_tokens=0):
    """Считает биграммы, триграммы и квадрирграммы корпуса.

    Ключи счётчиков — упакованные индексы слов словаря, поэтому записи
    разных n-грамм не перемешиваются. Слова без индекса и концы
    предложений разрывают цепочку.

    max_tokens > 0 ограничивает чтение первыми токенами корпуса: так можно
    повторить сборку на меньшем объёме, не скачивая и не читая весь корпус.
    """
    base = len(vocabulary)
    bigrams = {}
    trigrams = {}
    quadgrams = {}
    prev1 = -1
    prev2 = -1
    prev3 = -1
    tokens = 0
    since_prune = 0
    truncated = False
    with gzip.open(corpus_path, "rt", encoding="utf-8", errors="replace") as handle:
        for line in handle:
            for sentence in SENTENCE_SPLIT.split(line.lower()):
                prev1 = -1
                prev2 = -1
                prev3 = -1
                for token in token_re.findall(sentence):
                    tid = vocabulary.get(token)
                    if tid is None:
                        # Слова без индекса цепочку разрывают: движок не может
                        # продолжить n-грамму словом, которого нет в словаре.
                        prev1 = -1
                        prev2 = -1
                        prev3 = -1
                        continue
                    if prev1 >= 0:
                        key = prev1 * base + tid
                        bigrams[key] = bigrams.get(key, 0) + 1
                        if prev2 >= 0:
                            key = (prev2 * base + prev1) * base + tid
                            trigrams[key] = trigrams.get(key, 0) + 1
                            if prev3 >= 0:
                                key = ((prev3 * base + prev2) * base + prev1) * base + tid
                                quadgrams[key] = quadgrams.get(key, 0) + 1
                    prev3 = prev2
                    prev2 = prev1
                    prev1 = tid
                    tokens += 1
                    since_prune += 1
                    if max_tokens and tokens >= max_tokens:
                        truncated = True
                        break
                if truncated:
                    break
            if since_prune >= prune_tokens:
                since_prune = 0
                bigrams = prune(bigrams, max_bigrams * 2)
                trigrams = prune(trigrams, max_trigrams * 2)
                quadgrams = prune(quadgrams, max_quadgrams * 2)
            if truncated:
                break
    log("токенов в корпусе: %d%s" % (tokens, " (лимит)" if truncated else ""))
    log("различных биграмм: %d, триграмм: %d, квадрирграмм: %d"
        % (len(bigrams), len(trigrams), len(quadgrams)))
    return tokens, bigrams, trigrams, quadgrams


def top_entries(counter, limit, min_count, base, depth):
    """Топ сочетаний по частоте: [(индексы слов, частота), ...]."""
    ranked = sorted(
        ((key, count) for key, count in counter.items() if count >= min_count),
        key=lambda item: -item[1],
    )[:limit]
    result = []
    for key, count in ranked:
        ids = []
        for _ in range(depth):
            ids.append(key % base)
            key //= base
        ids.reverse()
        result.append((tuple(ids), count))
    return result


def pack(bigrams, trigrams, quadgrams, word_count, lang_id, tokens, out_path):
    """Собирает бинарный файл n-грамм."""
    # Сортировка: по индексам слов, внутри группы — по убыванию частоты.
    bigrams.sort(key=lambda entry: (entry[0][0], -entry[1], entry[0][1]))
    trigrams.sort(
        key=lambda entry: (entry[0][0], entry[0][1], -entry[1], entry[0][2])
    )
    quadgrams.sort(
        key=lambda entry: (entry[0][0], entry[0][1], entry[0][2], -entry[1], entry[0][3])
    )

    bigram_offset = 64
    trigram_offset = bigram_offset + len(bigrams) * 12
    quadgram_offset = trigram_offset + len(trigrams) * 16
    header = bytearray(64)
    struct.pack_into("<4s", header, 0, MAGIC)
    struct.pack_into("<I", header, 4, VERSION)
    struct.pack_into("<I", header, 8, lang_id)
    struct.pack_into("<I", header, 12, word_count)
    struct.pack_into("<I", header, 16, len(bigrams))
    struct.pack_into("<I", header, 20, len(trigrams))
    struct.pack_into("<I", header, 24, len(quadgrams))
    struct.pack_into("<I", header, 28, bigram_offset)
    struct.pack_into("<I", header, 32, trigram_offset)
    struct.pack_into("<I", header, 36, quadgram_offset)
    struct.pack_into("<I", header, 40, tokens)

    out = bytearray(header)
    for (ids, count) in bigrams:
        out += struct.pack("<III", ids[0], ids[1], count)
    for (ids, count) in trigrams:
        out += struct.pack("<IIII", ids[0], ids[1], ids[2], count)
    for (ids, count) in quadgrams:
        out += struct.pack("<IIIII", ids[0], ids[1], ids[2], ids[3], count)
    with open(out_path, "wb") as handle:
        handle.write(out)
    log("записан %s (%.1f Мб): биграмм %d, триграмм %d, квадрирграмм %d"
        % (out_path, len(out) / 1048576.0,
           len(bigrams), len(trigrams), len(quadgrams)))


def build(lang, src_dir, out_dir, args):
    asset, url = SOURCES[lang]
    corpus = download(url, os.path.join(src_dir, asset))
    dictionary_path = os.path.join(out_dir, "dict_%s.bin" % lang)
    if not os.path.exists(dictionary_path):
        raise SystemExit("нет словаря %s — сначала tools/build_dictionary.py" %
                         dictionary_path)

    words = read_dictionary(dictionary_path)
    vocabulary = {word: index for index, word in enumerate(words)}
    log("язык %s: слов в словаре %d" % (lang, len(words)))

    token_re = RU_TOKEN if lang == "ru" else EN_TOKEN
    tokens, bigrams, trigrams, quadgrams = count_ngrams(
        corpus, vocabulary, token_re,
        args.max_bigrams, args.max_trigrams, args.max_quadgrams,
        args.prune_tokens, args.max_tokens,
    )

    top_bigrams = top_entries(bigrams, args.max_bigrams, args.min_count,
                              len(words), 2)
    top_trigrams = top_entries(trigrams, args.max_trigrams, args.min_count,
                               len(words), 3)
    top_quadgrams = top_entries(quadgrams, args.max_quadgrams, args.min_count,
                                len(words), 4)
    del bigrams, trigrams, quadgrams
    log("оставлено: биграмм %d, триграмм %d, квадрирграмм %d"
        % (len(top_bigrams), len(top_trigrams), len(top_quadgrams)))

    pack(top_bigrams, top_trigrams, top_quadgrams, len(words),
         0 if lang == "ru" else 1,
         tokens, os.path.join(out_dir, "ngrams_%s.bin" % lang))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--langs", default="ru",
                        help="языки через запятую (ru, en); en — корпус на 3 ГБ")
    parser.add_argument("--src", default="/tmp/opencode/ngramsrc")
    parser.add_argument("--out", default="app/src/main/assets")
    parser.add_argument("--max-bigrams", type=int, default=120000)
    parser.add_argument("--max-trigrams", type=int, default=120000)
    parser.add_argument("--max-quadgrams", type=int, default=120000)
    parser.add_argument("--min-count", type=int, default=3)
    parser.add_argument("--prune-tokens", type=int, default=5_000_000)
    parser.add_argument(
        "--max-tokens", type=int, default=0,
        help="читать только первые N токенов корпуса (0 — весь корпус)",
    )
    args = parser.parse_args()

    os.makedirs(args.src, exist_ok=True)
    os.makedirs(args.out, exist_ok=True)
    for lang in args.langs.split(","):
        lang = lang.strip()
        if lang not in SOURCES:
            raise SystemExit("неизвестный язык: " + lang)
        build(lang, args.src, args.out, args)


if __name__ == "__main__":
    sys.exit(main())
