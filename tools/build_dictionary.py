#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Сборка бинарных словарей подсказок (app/src/main/assets/dict_ru.bin, dict_en.bin).

Источники (см. app/src/main/assets/ATTRIBUTION.md):
  * OpenCorpora — словоформы русского языка (MIT, выгрузка danakt/russian-words
    в виде «список всех морфологических форм», очищенная версия
    weiss-d/russian-words-plain).
  * FrequencyWords (Hermit Dave, 2018) — частотные списки русского и английского,
    собранные из OpenSubtitles 2018 (CC-BY-SA-4.0 для содержимого, MIT для кода).
  * russian-bad-words (Denis Mukhametov, MIT) и ru-kk-swear-words (MIT) —
    список нецензурной лексики.

Формат файла (little-endian, всё выровнено по 4 байта):

  header (64 байта)
  blockIndex : blockCount × u32   — смещение каждого блока в data
  summary    : blockCount × 32 байт — 4 лучших по частоте слова блока (u32 индекс + u32 частота)
  profanity  : profanityCount × u32 — индексы нецензурных слов (по возрастанию)
  top        : topCount × 8 байт — самые частотные слова словаря (u32 индекс + u32 частота)
  data       : блоки по 64 слова, внутри блока слова хранятся с общим префиксом

Слово внутри блока кодируется так:
  первый:  u8 len, байты слова, varint частота
  остальные: u8 общий префикс, u8 len суффикса, байты суффикса, varint частота

Формат позволяет искать по префиксу бинарным поиском по блокам, не читая
файл целиком в память.
"""

import argparse
import json
import os
import re
import shutil
import sys
import urllib.request

BLOCK_SIZE = 64
SUMMARY_PER_BLOCK = 4
TOP_WORDS = 256
MAGIC = b"EKWD"
VERSION = 1

RU_ALPHABET = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
EN_ALPHABET = "abcdefghijklmnopqrstuvwxyz"

# Корни нецензурных слов: отсекаются слова, начинающиеся с этих корней.
# Нужны, чтобы ловить падежные формы, которых нет в списке источника.
# Корни подобраны так, чтобы не задевать обычные слова: например, корень
# «бляд», а не «бля» — иначе под фильтр попали бы «благодарить» и «благо».
PROFANITY_STEMS = [
    "бляд", "блях", "бляц", "хуй", "хуес", "хуеб", "пизд", "еб", "заеб",
    "выеб", "съеб", "срака", "долбо", "мудак", "мудил", "мудить", "гандон",
    "дроч", "жоп", "пидор", "ублюдок", "шлюх", "залуп", "генито",
    "отвали", "отпизд", "членоголов", "говн", "сиськ", "сукин",
]

# Отдельные слова: их нельзя поймать корнем, иначе под фильтр попадут
# обычные слова («сраться», «мандарин», «сукарь»).
EXTRA_PROFANITY = [
    "бля", "блять", "срать", "срал", "срала", "срало", "срали",
    "манда", "манду", "манде", "мандой", "мандо",
]

SOURCES = [
    ("oc_ru_forms.txt",
     "https://raw.githubusercontent.com/weiss-d/russian-words-plain/master/russian.txt"),
    ("ru_full.txt",
     "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/ru/ru_full.txt"),
    ("en_full.txt",
     "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/en/en_full.txt"),
    ("roose_swears.json",
     "https://raw.githubusercontent.com/roose/ru-kk-swear-words/master/words.json"),
    ("bad_words.tar.gz",
     "https://codeload.github.com/denexapp/russian-bad-words/tar.gz/refs/heads/master"),
]


def log(message):
    print("[dict] " + message, flush=True)


def download(url, target):
    if os.path.exists(target) and os.path.getsize(target) > 0:
        log("кеш " + os.path.basename(target))
        return target
    log("скачиваю " + url)
    tmp = target + ".part"
    with urllib.request.urlopen(url, timeout=180) as response, open(tmp, "wb") as out:
        shutil.copyfileobj(response, out, 1024 * 1024)
    os.replace(tmp, target)
    return target


def extract_bad_words(archive):
    """Достаёт все словоформы из TypeScript-словаря russian-bad-words."""
    import tarfile

    words = set()
    with tarfile.open(archive) as tar:
        for member in tar.getmembers():
            if not member.isfile() or "/src/words/" not in member.name:
                continue
            if not member.name.endswith(".ts"):
                continue
            text = tar.extractfile(member).read().decode("utf-8")
            for value in re.findall(r"'([^']+)'", text):
                words.add(value.strip().lower())
    return words


def normalize_ru(word):
    word = word.strip().lower()
    if not word or len(word) > 32:
        return None
    for char in word:
        if not ("а" <= char <= "я" or char == "ё"):
            return None
    return word


def normalize_en(word):
    word = word.strip().lower()
    if not word or len(word) > 32:
        return None
    for char in word:
        if "a" <= char <= "z":
            continue
        return None
    return word


def is_profane(word, exact):
    if word in exact:
        return True
    for stem in PROFANITY_STEMS:
        if word.startswith(stem):
            return True
    return False


def read_frequency(path, normalize):
    """Читает частотный список: слово -> число вхождений."""
    result = {}
    with open(path, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            head, _, tail = line.rpartition(" ")
            if not head:
                continue
            try:
                count = int(tail)
            except ValueError:
                continue
            word = normalize(head)
            if word is None or count <= 0:
                continue
            if count > result.get(word, 0):
                result[word] = count
    return result


def build_ru_forms(path):
    forms = set()
    with open(path, encoding="utf-8", errors="replace") as handle:
        for line in handle:
            word = normalize_ru(line)
            if word:
                forms.add(word)
    return forms


def write_varint(out, value):
    while True:
        byte = value & 0x7F
        value >>= 7
        if value:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return


def pack(words, frequencies, profane_indexes, lang_id):
    """Собирает бинарный файл словаря."""
    count = len(words)
    block_count = (count + BLOCK_SIZE - 1) // BLOCK_SIZE

    # Блоки: первое слово блока хранится целиком, остальные — общим префиксом.
    blocks = []
    summary = []
    for start in range(0, count, BLOCK_SIZE):
        chunk = words[start:start + BLOCK_SIZE]
        payload = bytearray()
        payload.append(len(chunk))
        first = chunk[0].encode("utf-8")
        payload.append(len(first))
        payload += first
        write_varint(payload, frequencies[chunk[0]])
        previous = first
        for word in chunk[1:]:
            encoded = word.encode("utf-8")
            shared = 0
            limit = min(len(previous), len(encoded), 255)
            while shared < limit and previous[shared] == encoded[shared]:
                shared += 1
            suffix = encoded[shared:]
            payload.append(shared)
            payload.append(len(suffix))
            payload += suffix
            write_varint(payload, frequencies[word])
            previous = encoded
        blocks.append(bytes(payload))

        # 4 самых частотных слова блока — быстрый ответ на запрос по префиксу.
        ranked = sorted(range(len(chunk)), key=lambda i: (-frequencies[chunk[i]], chunk[i]))
        entries = []
        for position in ranked[:SUMMARY_PER_BLOCK]:
            entries.append((start + position, frequencies[chunk[position]]))
        while len(entries) < SUMMARY_PER_BLOCK:
            entries.append((0xFFFFFFFF, 0))
        summary.append(entries)

    # Самые частотные слова словаря целиком.
    top_ranked = sorted(range(count), key=lambda i: (-frequencies[words[i]], words[i]))
    top = [(i, frequencies[words[i]]) for i in top_ranked[:TOP_WORDS]]

    header_size = 64
    index_size = block_count * 4
    summary_size = block_count * SUMMARY_PER_BLOCK * 8
    profanity_size = len(profane_indexes) * 4
    top_size = len(top) * 8

    index_offset = header_size
    summary_offset = index_offset + index_size
    profanity_offset = summary_offset + summary_size
    top_offset = profanity_offset + profanity_size
    data_offset = top_offset + top_size

    out = bytearray()
    out += MAGIC
    out += VERSION.to_bytes(4, "little")
    out += lang_id.to_bytes(4, "little")
    out += count.to_bytes(4, "little")
    out += BLOCK_SIZE.to_bytes(4, "little")
    out += block_count.to_bytes(4, "little")
    out += index_offset.to_bytes(4, "little")
    out += summary_offset.to_bytes(4, "little")
    out += profanity_offset.to_bytes(4, "little")
    out += len(profane_indexes).to_bytes(4, "little")
    out += data_offset.to_bytes(4, "little")
    out += top_offset.to_bytes(4, "little")
    out += len(top).to_bytes(4, "little")
    out += (33 if lang_id == 0 else 26).to_bytes(4, "little")
    out += b"\x00" * (64 - len(out))

    block_offsets = []
    position = data_offset
    for payload in blocks:
        block_offsets.append(position)
        position += len(payload)

    for offset in block_offsets:
        out += offset.to_bytes(4, "little")
    for entries in summary:
        for index, frequency in entries:
            out += index.to_bytes(4, "little")
            out += frequency.to_bytes(4, "little")
    for index in profane_indexes:
        out += index.to_bytes(4, "little")
    for index, frequency in top:
        out += index.to_bytes(4, "little")
        out += frequency.to_bytes(4, "little")
    for payload in blocks:
        out += payload
    return bytes(out)


def build_ru(src_dir, out_path):
    log("читаю словоформы OpenCorpora")
    forms = build_ru_forms(os.path.join(src_dir, "oc_ru_forms.txt"))
    log("словоформ: %d" % len(forms))

    log("читаю FrequencyWords ru")
    frequencies = read_frequency(os.path.join(src_dir, "ru_full.txt"), normalize_ru)
    log("частотных слов: %d" % len(frequencies))

    log("читаю списки нецензурной лексики")
    exact = extract_bad_words(os.path.join(src_dir, "bad_words.tar.gz"))
    with open(os.path.join(src_dir, "roose_swears.json"), encoding="utf-8") as handle:
        for entry in json.load(handle)["words"]:
            value = entry["ru"].strip().lower()
            if " " not in value:
                exact.add(value)
    exact = {normalize_ru(word) for word in exact}
    exact.discard(None)
    exact.update(word for word in EXTRA_PROFANITY if normalize_ru(word))
    log("нецензурных слов в списках: %d" % len(exact))

    words = set(forms)
    words.update(frequencies)
    words.update(exact)
    # Слова из списка мата, которых нет в источниках, тоже попадают в словарь.
    for word in exact:
        words.add(word)

    merged = {}
    for word in words:
        merged[word] = frequencies.get(word, 1)
    for word in exact:
        merged.setdefault(word, 1)

    ordered = sorted(merged)
    profane_indexes = [
        index for index, word in enumerate(ordered) if is_profane(word, exact)
    ]
    log("слов в словаре: %d, нецензурных: %d" % (len(ordered), len(profane_indexes)))

    data = pack(ordered, merged, profane_indexes, 0)
    with open(out_path, "wb") as handle:
        handle.write(data)
    log("записан %s (%.1f Мб)" % (out_path, len(data) / 1048576.0))


def build_en(src_dir, out_path):
    log("читаю FrequencyWords en")
    frequencies = read_frequency(os.path.join(src_dir, "en_full.txt"), normalize_en)
    log("частотных слов: %d" % len(frequencies))
    ordered = sorted(frequencies)
    data = pack(ordered, frequencies, [], 1)
    with open(out_path, "wb") as handle:
        handle.write(data)
    log("записан %s (%.1f Мб)" % (out_path, len(data) / 1048576.0))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--src", default="/tmp/opencode/dictsrc")
    parser.add_argument("--out", default="app/src/main/assets")
    args = parser.parse_args()

    os.makedirs(args.src, exist_ok=True)
    os.makedirs(args.out, exist_ok=True)
    for name, url in SOURCES:
        download(url, os.path.join(args.src, name))

    build_ru(args.src, os.path.join(args.out, "dict_ru.bin"))
    build_en(args.src, os.path.join(args.out, "dict_en.bin"))


if __name__ == "__main__":
    sys.exit(main())
