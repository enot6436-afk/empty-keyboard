#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Сборка языковой модели подсказок на ПК.

Скрипт собирает всё, что нужно клавиатуре, одной командой:

  * словарь словоформ и частот (`dict_ru.bin`, `dict_en.bin`) —
    `tools/build_dictionary.py`;
  * n-граммы контекста (`ngrams_ru.bin`) — `tools/build_ngrams.py`.

Источники и лицензии:

  * OpenCorpora — словоформы русского языка. В сборке используется
    очищенная выгрузка `weiss-d/russian-words-plain` (MIT), полученная из
    словаря OpenCorpora.
  * FrequencyWords (Hermit Dave, 2018) — частотные списки русского и
    английского, собранные из OpenSubtitles 2018. Это же источник
    разговорной лексики: списки собраны по субтитрам, поэтому в них есть
    слова, которых нет в книжных корпусах. Код проекта — MIT,
    содержимое списков — CC-BY-SA-4.0.
  * OpenSubtitles 2018 через OPUS — моноязычный корпус для n-грамм.
    Содержимое — CC-BY-SA-4.0.
  * russian-bad-words и ru-kk-swear-words — списки нецензурной лексики
    (MIT). Слова из них попадают в словарь и включаются настройкой
    «Нецензурные слова в подсказках».

Перед сборкой скрипт проверяет `app/src/main/assets/ATTRIBUTION.md`:
источники и лицензии должны быть перечислены. Собранные файлы кладутся в
каталог `lm/` — это исходники, в приложение они попадают сжатыми
(`tools/compress_assets.py`). Словарь должен содержать
не меньше 300 000 слов. N-граммы строятся лестницей Stupid Backoff:
биграммы по одному последнему слову, триграммы по двум, квадрирграммы по
трём. Каждый откат на уровень ниже умножает оценку на 0.4. Именно
четвёртый уровень даёт продолжение «дела» после «как у тебя»; без него
самая длинная триграмма даёт только «есть».

Формат файлов совпадает с тем, что читают `WordDictionary.kt` и
`SuggestionEngine.kt`: компактные бинарные таблицы, отсортированные для
бинарного поиска. Приложение отображает файлы в память (mmap) и не
загружает их целиком.

Пример запуска:

    python3 tools/build_lm.py --langs ru --src /tmp/lmsrc \
        --out lm --verify
"""

import argparse
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import build_dictionary as dictionary_builder  # noqa: E402
import build_ngrams as ngram_builder  # noqa: E402
import verify_dictionary  # noqa: E402

MIN_DICTIONARY_WORDS = 300_000

ATTRIBUTION_TERMS = (
    "OpenCorpora",
    "FrequencyWords",
    "OpenSubtitles",
    "CC-BY-SA-4.0",
    "MIT",
)

# Какому языку принадлежит источник: лишние языки не качаются.
SOURCE_LANG = {
    "oc_ru_forms.txt": "ru",
    "ru_full.txt": "ru",
    "roose_swears.json": "ru",
    "bad_words.tar.gz": "ru",
    "en_full.txt": "en",
}


def log(message):
    print("[lm] " + message, flush=True)


def check_attribution(path):
    """Лицензии и источники должны быть описаны."""
    if not os.path.exists(path):
        raise SystemExit("нет %s: опишите источники и лицензии" % path)
    with open(path, encoding="utf-8") as handle:
        text = handle.read()
    missing = [term for term in ATTRIBUTION_TERMS if term not in text]
    if missing:
        raise SystemExit(
            "в ATTRIBUTION.md не хватает: %s" % ", ".join(missing)
        )
    log("лицензии и источники в %s: ок" % path)


def download_sources(langs, src_dir):
    """Скачивает только нужные источники: лишние языки не качаются."""
    for name, url in dictionary_builder.SOURCES:
        language = SOURCE_LANG.get(name)
        if language is not None and language not in langs:
            continue
        dictionary_builder.download(url, os.path.join(src_dir, name))


def build_dictionaries(langs, src_dir, out_dir):
    download_sources(langs, src_dir)

    for lang in langs:
        path = os.path.join(out_dir, "dict_%s.bin" % lang)
        if lang == "ru":
            dictionary_builder.build_ru(src_dir, path)
        else:
            dictionary_builder.build_en(src_dir, path)
        count = verify_dictionary.Dictionary(path).count
        if count < MIN_DICTIONARY_WORDS:
            raise SystemExit(
                "%s словарь слишком мал: %d слов, нужно %d"
                % (lang, count, MIN_DICTIONARY_WORDS)
            )
        log("%s словарь: %d слов" % (lang, count))


def build_ngrams(langs, src_dir, out_dir, args):
    for lang in langs:
        if lang not in ngram_builder.SOURCES:
            raise SystemExit("неизвестный язык для n-грамм: " + lang)
        options = argparse.Namespace(
            max_bigrams=args.max_bigrams,
            max_trigrams=args.max_trigrams,
            max_quadgrams=args.max_quadgrams,
            min_count=args.min_count,
            prune_tokens=args.prune_tokens,
            max_tokens=args.max_tokens,
        )
        ngram_builder.build(lang, src_dir, out_dir, options)


def verify(out_dir, langs):
    import verify_ngrams

    for lang in langs:
        dictionary_path = os.path.join(out_dir, "dict_%s.bin" % lang)
        ngrams_path = os.path.join(out_dir, "ngrams_%s.bin" % lang)
        if not os.path.exists(ngrams_path):
            continue
        dictionary = verify_dictionary.Dictionary(dictionary_path)
        ngrams = verify_ngrams.NgramFile(ngrams_path)
        if ngrams.dictionary_words != dictionary.count:
            raise SystemExit("n-граммы %s не совпадают со словарём" % lang)
        verify_ngrams.check_order(ngrams)
        log(
            "%s: биграмм %d, триграмм %d, квадрирграмм %d"
            % (
                lang,
                ngrams.bigram_count,
                ngrams.trigram_count,
                ngrams.quadgram_count,
            )
        )
        # То, что обещает клавиатура: после «как у тебя» — «дела»,
        # после «спасибо за» — «помощь».
        verify_ngrams.check_predictions(ngrams, dictionary)


def main():
    parser = argparse.ArgumentParser(
        description="Собрать словарь и n-граммы подсказок из открытых корпусов"
    )
    parser.add_argument(
        "--langs", default="ru",
        help="языки через запятую (ru, en); en — корпус на 3 ГБ",
    )
    parser.add_argument("--src", default="/tmp/opencode/lmsrc")
    parser.add_argument("--out", default="lm")
    parser.add_argument(
        "--attribution",
        default="app/src/main/assets/ATTRIBUTION.md",
        help="файл с источниками и лицензиями",
    )
    parser.add_argument("--max-bigrams", type=int, default=120_000)
    parser.add_argument("--max-trigrams", type=int, default=120_000)
    parser.add_argument("--max-quadgrams", type=int, default=120_000)
    parser.add_argument("--min-count", type=int, default=3)
    parser.add_argument("--prune-tokens", type=int, default=5_000_000)
    parser.add_argument(
        "--max-tokens", type=int, default=0,
        help="читать только первые N токенов корпуса (0 — весь корпус)",
    )
    parser.add_argument(
        "--verify", action="store_true",
        help="проверить собранные файлы после сборки",
    )
    args = parser.parse_args()

    langs = [lang.strip() for lang in args.langs.split(",") if lang.strip()]
    for lang in langs:
        if lang not in ("ru", "en"):
            raise SystemExit("неизвестный язык: " + lang)

    os.makedirs(args.src, exist_ok=True)
    os.makedirs(args.out, exist_ok=True)
    check_attribution(args.attribution)

    build_dictionaries(langs, args.src, args.out)
    build_ngrams(langs, args.src, args.out, args)
    if args.verify:
        verify(args.out, langs)
    log("готово: файлы лежат в " + os.path.abspath(args.out))


if __name__ == "__main__":
    sys.exit(main())
