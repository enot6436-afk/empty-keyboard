#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Упаковка словарей и моделей в сжатый формат.

Сырые файлы языковой модели лежат в каталоге `lm/` (их собирает
`tools/build_lm.py`), а в приложение они попадают сжатыми: словарь
русского языка — 14 МБ в исходном виде и 3,5 МБ в сжатом.

Формат сжатого файла (`app/src/main/assets/<имя>.br`):

    0   4 байта  "EKBR"
    4   4 байта  версия формата (little-endian)
    8   8 байт   размер исходного файла (little-endian)
    16  4 байта  контрольная сумма crc32 исходного файла
    20  ...      поток brotli

Заголовок лежит перед потоком и не сжимается: по нему приложение сразу
знает, какой файл распаковывать и куда. Имя распакованного файла
собирается из размера и контрольной суммы, поэтому после обновления
словаря старый файл не подхватывается, а содержимое проверять заново не
надо.

Сжатие идёт brotli: он жмёт словарь и бинарные модели лучше deflate
примерно в полтора раза, а распаковывает их чистый Java-декодер
`org.brotli:dec` (98 КБ) прямо на устройстве.

Пример запуска:

    python3 tools/compress_assets.py
    python3 tools/compress_assets.py --quality 11
"""

import argparse
import binascii
import os
import struct
import subprocess
import sys
import tempfile

MAGIC = b"EKBR"
VERSION = 1
HEADER_SIZE = 20

DEFAULT_SOURCE = "lm"
DEFAULT_TARGET = "app/src/main/assets"

# Что упаковывать: словари, n-граммы и модель нейросети.
PATTERNS = ("dict_*.bin", "ngrams_*.bin", "neural_*.tflite", "neural_*.map")


def log(message):
    print("[assets] " + message, flush=True)


def brotli_compress(data, quality):
    """Сжимает данные brotli: модулем python, а если его нет — командой brotli."""
    try:
        import brotli as brotli_module
    except ImportError:
        brotli_module = None
    if brotli_module is not None:
        return brotli_module.compress(data, quality=quality)
    command = ["brotli", "-q", str(quality), "-c"]
    try:
        result = subprocess.run(
            command, input=data, stdout=subprocess.PIPE, check=True
        )
    except FileNotFoundError:
        raise SystemExit(
            "нет brotli: поставь пакет brotli или модуль python-brotli"
        )
    except subprocess.CalledProcessError as error:
        raise SystemExit("brotli не сработал: " + str(error))
    return result.stdout


def pack(source_path, target_path, quality):
    with open(source_path, "rb") as handle:
        raw = handle.read()
    crc = binascii.crc32(raw) & 0xFFFFFFFF
    body = brotli_compress(raw, quality)
    header = MAGIC + struct.pack("<iqI", VERSION, len(raw), crc)
    temporary = target_path + ".tmp"
    with open(temporary, "wb") as handle:
        handle.write(header)
        handle.write(body)
    os.replace(temporary, target_path)
    return len(raw), len(header) + len(body), crc


def main():
    parser = argparse.ArgumentParser(
        description="Упаковать словари и модели в сжатый формат brotli"
    )
    parser.add_argument("--source", default=DEFAULT_SOURCE, help="каталог с исходными файлами")
    parser.add_argument("--target", default=DEFAULT_TARGET, help="каталог assets приложения")
    parser.add_argument("--quality", type=int, default=11, help="уровень сжатия brotli (0-11)")
    args = parser.parse_args()

    if not os.path.isdir(args.source):
        raise SystemExit("нет каталога с исходниками: " + args.source)
    os.makedirs(args.target, exist_ok=True)

    names = []
    for pattern in PATTERNS:
        import glob

        names.extend(glob.glob(os.path.join(args.source, pattern)))
    names.sort()
    if not names:
        raise SystemExit("в каталоге " + args.source + " нечего упаковывать")

    total_raw = 0
    total_packed = 0
    for source_path in names:
        name = os.path.basename(source_path)
        target_path = os.path.join(args.target, name + ".br")
        raw_size, packed_size, crc = pack(source_path, target_path, args.quality)
        total_raw += raw_size
        total_packed += packed_size
        log(
            "%-22s %8.2f МБ -> %8.2f МБ  (crc32 %08x)"
            % (
                name,
                raw_size / 1024.0 / 1024.0,
                packed_size / 1024.0 / 1024.0,
                crc,
            )
        )
    log(
        "итого: %.2f МБ -> %.2f МБ"
        % (total_raw / 1024.0 / 1024.0, total_packed / 1024.0 / 1024.0)
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
