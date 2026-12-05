#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Проверка бинарного словаря: читает файл тем же способом, что и приложение."""

import struct
import sys

BLOCK_SIZE = 64
SUMMARY_PER_BLOCK = 4


class Dictionary:
    def __init__(self, path):
        self.data = open(path, "rb").read()
        head = self.data[:64]
        (magic, version, lang, count, block_size, block_count, index_off,
         summary_off, prof_off, prof_count, data_off, top_off, top_count,
         alphabet) = struct.unpack_from("<4s13I", head, 0)
        assert magic == b"EKWD", magic
        self.count = count
        self.block_size = block_size
        self.block_count = block_count
        self.index_off = index_off
        self.summary_off = summary_off
        self.prof_off = prof_off
        self.prof_count = prof_count
        self.data_off = data_off
        self.top_off = top_off
        self.top_count = top_count
        self.blocks = [
            struct.unpack_from("<I", self.data, index_off + b * 4)[0]
            for b in range(block_count)
        ]
        self.profanity = set(
            struct.unpack_from("<I", self.data, prof_off + i * 4)[0]
            for i in range(prof_count)
        )
        self.top = [
            struct.unpack_from("<II", self.data, top_off + i * 8)
            for i in range(top_count)
        ]

    def block(self, index):
        pos = self.blocks[index]
        count = self.data[pos]
        pos += 1
        length = self.data[pos]
        pos += 1
        word = bytearray(self.data[pos:pos + length])
        pos += length
        freq, pos = self.varint(pos)
        words = [(bytes(word), freq)]
        for _ in range(count - 1):
            shared = self.data[pos]
            pos += 1
            length = self.data[pos]
            pos += 1
            suffix = self.data[pos:pos + length]
            pos += length
            freq, pos = self.varint(pos)
            word = bytes(word[:shared]) + suffix
            words.append((word, freq))
        return words

    def varint(self, pos):
        value = 0
        shift = 0
        while True:
            byte = self.data[pos]
            pos += 1
            value |= (byte & 0x7F) << shift
            if not byte & 0x80:
                return value, pos
            shift += 7

    def word(self, index):
        return self.block(index // self.block_size)[index % self.block_size][0].decode("utf-8")

    def lower_bound(self, target):
        lo, hi, found = 0, self.block_count - 1, -1
        while lo <= hi:
            mid = (lo + hi) // 2
            first = self.block(mid)[0][0].decode("utf-8")
            if first <= target:
                found = mid
                lo = mid + 1
            else:
                hi = mid - 1
        if found < 0:
            return 0
        for i, (word, _) in enumerate(self.block(found)):
            if word.decode("utf-8") >= target:
                return found * self.block_size + i
        return min((found + 1) * self.block_size, self.count)

    def range_for_prefix(self, prefix):
        lo = self.lower_bound(prefix)
        hi = self.lower_bound(prefix + "￿")
        return lo, hi

    def exact_index(self, word):
        lo, hi = self.range_for_prefix(word)
        for index in range(lo, hi):
            if self.word(index) == word:
                return index
        return -1

    def top_by_frequency(self, from_, to_, limit):
        """Тот же алгоритм, что в приложении: сводка блоков + полный разбор краёв."""
        if from_ >= to_ or limit <= 0:
            return []
        first_block = from_ // self.block_size
        last_block = (to_ - 1) // self.block_size
        best = []

        def offer(index, frequency):
            if index < from_ or index >= to_:
                return
            position = len(best)
            while position > 0 and (
                frequency > best[position - 1][1]
                or (frequency == best[position - 1][1] and index < best[position - 1][0])
            ):
                position -= 1
            if position < limit:
                best.insert(position, (index, frequency))
                if len(best) > limit:
                    best.pop()

        if first_block == last_block:
            for i, (_, frequency) in enumerate(self.block(first_block)):
                offer(first_block * self.block_size + i, frequency)
        else:
            for i, (_, frequency) in enumerate(self.block(first_block)):
                offer(first_block * self.block_size + i, frequency)
            for block in range(first_block + 1, last_block):
                base = self.summary_off + block * SUMMARY_PER_BLOCK * 8
                for k in range(SUMMARY_PER_BLOCK):
                    index, frequency = struct.unpack_from("<II", self.data, base + k * 8)
                    if index != 0xFFFFFFFF:
                        offer(index, frequency)
            for i, (_, frequency) in enumerate(self.block(last_block)):
                offer(last_block * self.block_size + i, frequency)
        return best

    def brute_top(self, from_, to_, limit):
        words = []
        for index in range(from_, to_):
            word, frequency = self.block(index // self.block_size)[index % self.block_size]
            words.append((frequency, word.decode("utf-8")))
        words.sort(key=lambda pair: (-pair[0], pair[1]))
        return [word for _, word in words[:limit]]


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/assets/dict_ru.bin"
    dictionary = Dictionary(path)
    print("файл:", path)
    print("слов:", dictionary.count, "блоков:", dictionary.block_count)
    print("нецензурных:", dictionary.prof_count)

    # Порядок и уникальность.
    previous = ""
    checked = 0
    for block in range(dictionary.block_count):
        for word, freq in dictionary.block(block):
            text = word.decode("utf-8")
            assert text > previous, "порядок нарушен: %r <= %r" % (text, previous)
            assert freq >= 1, "нулевая частота: %r" % text
            previous = text
            checked += 1
    print("проверено слов:", checked, "— порядок и частоты в порядке")

    # Диапазоны по префиксу и лучшие слова.
    for prefix in ["ма", "маши", "при", "здо", "ёж", "a", "b", "zz"]:
        lo, hi = dictionary.range_for_prefix(prefix)
        inside = [dictionary.word(i) for i in range(lo, min(hi, lo + 5))]
        print("префикс %-6s диапазон %d..%d (%d слов) начало: %s"
              % (prefix, lo, hi, hi - lo, inside[:3]))

    print("топ слов:", [dictionary.word(i) for i, _ in dictionary.top[:8]])
    print("частоты топ:", [f for _, f in dictionary.top[:8]])

    sample = sorted(dictionary.profanity)[:5]
    print("пример нецензурных:", [dictionary.word(i) for i in sample])

    # Сводка блоков должна давать тот же результат, что и полный перебор.
    print("\nпроверка лучших слов по частоте:")
    for prefix in ["м", "ма", "маш", "маши", "при", "здо", "ёж", "что", "с", "я"]:
        lo, hi = dictionary.range_for_prefix(prefix)
        fast = [dictionary.word(index) for index, _ in dictionary.top_by_frequency(lo, hi, 3)]
        slow = dictionary.brute_top(lo, hi, 3)
        status = "ok" if fast == slow else "РАСХОЖДЕНИЕ"
        print("  %-6s %-8s быстро=%s полный=%s" % (prefix, status, fast, slow))
        assert fast == slow, prefix

    print("\nвсе проверки пройдены")


if __name__ == "__main__":
    main()
