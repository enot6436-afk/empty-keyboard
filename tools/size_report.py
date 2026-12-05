#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Разбор размера APK или AAB по частям пакета.

Показывает, сколько места занимают ассеты (словари и модели), код (dex),
ресурсы (res и resources.arsc) и нативные библиотеки (lib) — отдельно
сжатый и несжатый размер.

Пример запуска:

    python3 tools/size_report.py app/build/outputs/apk/release/app-release.apk
    python3 tools/size_report.py app/build/outputs/bundle/release/app-release.aab
"""

import os
import sys
import zipfile

# Что считать «ресурсами»: всё, что живёт в res/, плюс таблица ресурсов.
RESOURCE_NAMES = ("resources.arsc", "res/")


def classify(name):
    if name.startswith("BUNDLE-METADATA/"):
        return "bundle-metadata (карта обфускации)"
    if name == "BundleConfig.pb":
        return "прочее (конфигурация бандла)"
    # В бандле всё лежит под base/ — дальше путь такой же, как в APK.
    if name.startswith("base/"):
        name = name[len("base/"):]
    if name.startswith("lib/"):
        return "lib (нативные библиотеки)"
    if name.startswith("assets/"):
        return "assets (словари и модели)"
    if name.startswith("res/") or name in ("resources.arsc", "resources.pb"):
        return "res (ресурсы)"
    if name.endswith(".dex"):
        return "dex (код)"
    if name.startswith("META-INF/"):
        return "meta-inf (подпись и служебное)"
    return "прочее (манифест и служебное)"


def abi_sizes(archive):
    """Сколько нативных библиотек придётся на каждую архитектуру."""
    sizes = {}
    for info in archive.infolist():
        name = info.filename
        if name.startswith("base/"):
            name = name[len("base/"):]
        if not name.startswith("lib/"):
            continue
        parts = name.split("/")
        if len(parts) < 3:
            continue
        abi = parts[1]
        sizes[abi] = sizes.get(abi, 0) + info.compress_size
    return sizes


def human(size):
    return "%.2f МБ" % (size / 1024.0 / 1024.0)


def report(path):
    print("=" * 72)
    print("Файл: %s" % path)
    print("Размер на диске: %s (%d байт)" % (human(os.path.getsize(path)), os.path.getsize(path)))
    print("=" * 72)
    with zipfile.ZipFile(path) as archive:
        buckets = {}
        total_compressed = 0
        total_uncompressed = 0
        for info in archive.infolist():
            key = classify(info.filename)
            entry = buckets.setdefault(key, [0, 0, 0])
            entry[0] += info.compress_size
            entry[1] += info.file_size
            entry[2] += 1
            total_compressed += info.compress_size
            total_uncompressed += info.file_size
        print("%-32s %12s %12s %8s" % ("Часть", "В пакете", "Исходный", "Файлов"))
        print("-" * 72)
        for key in sorted(buckets, key=lambda k: -buckets[k][0]):
            compressed, uncompressed, count = buckets[key]
            print(
                "%-32s %12s %12s %8d"
                % (key, human(compressed), human(uncompressed), count)
            )
        print("-" * 72)
        print(
            "%-32s %12s %12s %8d"
            % ("ИТОГО", human(total_compressed), human(total_uncompressed), len(zipfile.ZipFile(path).infolist()))
        )
        print()
        print("Крупнейшие файлы:")
        infos = sorted(archive.infolist(), key=lambda i: -i.compress_size)[:12]
        for info in infos:
            print(
                "  %-44s %10s в пакете, %10s исходный"
                % (info.filename, human(info.compress_size), human(info.file_size))
            )
        abis = abi_sizes(archive)
        if abis:
            print()
            print("Нативные библиотеки по архитектурам (в бандле приходит только своя):")
            for abi in sorted(abis):
                print("  %-16s %10s" % (abi, human(abis[abi])))


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 1
    for path in sys.argv[1:]:
        report(path)
        print()
    return 0


if __name__ == "__main__":
    sys.exit(main())
