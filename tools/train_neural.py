#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Обучение нейросети-переранжировщика подсказок (tools/train_neural.py).

Нейросеть не генерирует слова сама: кандидатов предлагает n-граммная
модель (топ-20 продолжений со Stupid Backoff, ровно тот же список, что
показывает SuggestionEngine), а сеть оценивает каждого кандидата по
контексту — последним 12 словам — и переупорядочивает список. Итоговая
оценка в приложении — смесь оценки n-граммы и вероятности нейросети.

Слова задаются индексами общего словаря с n-граммной моделью (dict_ru.bin /
dict_en.bin). Эмбеддинг знает топ-K самых частотных слов словаря
(K = --vocab-size), остальным словам соответствует строка UNK, паддингу —
строка PAD; соответствие строк и индексов словаря лежит в файле
neural_<lang>.map рядом с моделью.

Архитектура: GRU из базовых операций (matmul, sigmoid, tanh, mul, add),
поэтому конвертация в TFLite не требует fused-операторов:
  * эмбеддинг (K + 2) × embed, общий для контекста и кандидатов;
  * GRU: embed → hidden за 12 шагов (гейты z, r, n без peephole);
  * голова: concat[скрытое состояние; эмбеддинг кандидата] → head →
    tanh → оценка кандидата.
По умолчанию ~3.3 млн параметров (embed 64, hidden 128, head 64),
после int8-квантования файл ≈ 3.4 МБ (лимит 10 МБ).

Инструкция запуска (ПК, Python 3.10+):

    python3 -m venv .venv
    .venv/bin/pip install torch numpy tensorflow
    .venv/bin/python tools/train_neural.py \
        --lang ru --src /tmp/neuralsrc --out lm

Скрипт сам скачивает корпус OpenSubtitles (тот же, из которого собраны
словарь и n-граммы), читает dict_<lang>.bin и ngrams_<lang>.bin из
каталога --out, учит модель на потоке примеров «контекст + кандидаты
n-грамм + правильное продолжение», меряет качество на отложенной части
корпуса (точность топ-1 чистой n-граммы против смеси) и экспортирует:

  * <out>/neural_<lang>.tflite — int8 (полностью int8, если получилось,
    иначе веса int8 и float-активации; вход — индексы int32);
  * <out>/neural_<lang>.map — карта строк эмбеддинга (int32 little-endian).

Параметры:
  --max-tokens N   сколько токенов корпуса читать (0 = весь корпус;
                   ru.txt.gz — 1.6 ГБ текста, на CPU начинайте с 20-40 млн)
  --steps-cap N   предел шагов обучения (0 = без предела)
  --epochs N      проходов по корпусу (по умолчанию 1)
  --batch 512     размер батча
  --lr 3e-3        Adam с косинусным затуханием
  --alpha 0.5      вес нейросети в смеси (должен совпадать с
                   NEURAL_WEIGHT в SuggestionEngine.kt)
  --quant full     full — полностью int8 (по умолчанию), dynamic — только
                   веса int8 (если полная конвертация не удалась)
  --export-only    не учить: экспортировать веса neural_<lang>.pt из --src
  --device auto    cpu | cuda | auto

Приложение работает и без этих файлов: если neural_<lang>.tflite в assets
нет, NeuralReranker не активируется и подсказки остаются только от n-грамм.
"""

import argparse
import gzip
import math
import os
import queue
import re
import shutil
import struct
import sys
import threading
import time
import urllib.request

import numpy as np
import torch
import torch.nn as nn
import torch.nn.functional as F

# Конец предложения и токены — те же, что в build_ngrams.py. Перевод строки
# тоже конец предложения: так считает движок подсказок (SENTENCE_END).
SENTENCE_SPLIT = re.compile(r"[.!?…]+")
RU_TOKEN = re.compile(r"[а-яё]+")
EN_TOKEN = re.compile(r"[a-z]+")

SOURCES = {
    "ru": ("ru.txt.gz",
           "https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2018/mono/ru.txt.gz"),
    "en": ("en.txt.gz",
           "https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2018/mono/en.txt.gz"),
}

DICT_MAGIC = b"EKWD"
NGRAM_MAGIC = b"EKNG"
MODEL_MAGIC = b"EKNM"
MODEL_VERSION = 1

# Откаты Stupid Backoff — как в SuggestionEngine.kt.
BIGRAM_BACKOFF = 0.4
UNIGRAM_BACKOFF = 0.16

TOKEN_UNKNOWN = -2
SENTENCE_BREAK = -1

CHUNK_SIZE = 150_000


def log(message):
    print("[neural] " + message, flush=True)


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
    """Слова словаря в порядке индексов и их частоты (как build_ngrams.py)."""
    with open(path, "rb") as handle:
        data = handle.read()
    (magic, version, lang_id, count, block_size, block_count, index_off,
     summary_off, prof_off, prof_count, data_off, top_off, top_count,
     alphabet) = struct.unpack_from("<4s13I", data, 0)
    assert magic == DICT_MAGIC, magic
    assert version == 1, version
    words = []
    freqs = []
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
        freqs.append(freq)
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
            freqs.append(freq)
    assert len(words) == count, "словарь прочитан не полностью"
    return [w.decode("utf-8") for w in words], np.asarray(freqs, dtype=np.int64)


class NgramTables:
    """Бинарные n-граммы (ngrams_<lang>.bin) с поиском продолжений.

    Лестница Stupid Backoff повторяет corpusContinuations из
    SuggestionEngine.kt: квадрирграмма по трём последним словам,
    триграмма по двум, биграмма по одному; каждый откат вниз умножает
    оценку на 0.4. Внутри группы продолжения лежат по убыванию частоты,
    поэтому кандидаты — первые записи группы.
    """

    def __init__(self, path, word_count):
        with open(path, "rb") as handle:
            data = handle.read()
        (magic, version, lang_id, dict_words, bigram_count, trigram_count,
         quadgram_count, bigram_offset, trigram_offset, quadgram_offset,
         tokens) = struct.unpack_from("<4s10I", data, 0)
        assert magic == NGRAM_MAGIC, magic
        assert version == 2, version
        assert dict_words == word_count, "n-граммы не совпадают со словарём"
        self.bi = np.frombuffer(data, dtype=np.dtype(
            [("a", "<u4"), ("b", "<u4"), ("c", "<u4")]),
            count=bigram_count, offset=bigram_offset)
        self.tri = np.frombuffer(data, dtype=np.dtype(
            [("a", "<u4"), ("b", "<u4"), ("c", "<u4"), ("d", "<u4")]),
            count=trigram_count, offset=trigram_offset)
        self.quad = np.frombuffer(data, dtype=np.dtype(
            [("a", "<u4"), ("b", "<u4"), ("c", "<u4"), ("d", "<u4"),
             ("e", "<u4")]),
            count=quadgram_count, offset=quadgram_offset)
        # Ключи для бинарного поиска групп: (a) у биграмм, (a, b) у триграмм
        # и квадрирграмм — сортировка файлов это допускает.
        self.bi_a = np.ascontiguousarray(self.bi["a"])
        base = np.int64(word_count)
        self.tri_k2 = np.ascontiguousarray(
            self.tri["a"].astype(np.int64) * base + self.tri["b"])
        self.quad_k2 = np.ascontiguousarray(
            self.quad["a"].astype(np.int64) * base + self.quad["b"])
        self.quad_c = np.ascontiguousarray(self.quad["c"])
        self.base = base

    def _take(self, rows, id_field, count_field):
        if len(rows) == 0:
            return np.empty(0, np.int64), np.empty(0, np.float64)
        rows = rows[:20]
        return rows[id_field].astype(np.int64), rows[count_field].astype(np.float64)

    def bigrams_after(self, w1):
        key = np.int64(w1)
        lo = int(np.searchsorted(self.bi_a, key, "left"))
        hi = int(np.searchsorted(self.bi_a, key, "right"))
        if hi <= lo:
            return np.empty(0, np.int64), np.empty(0, np.float64)
        return self._take(self.bi[lo:hi], "b", "c")

    def trigrams_after(self, w2, w1):
        key = np.int64(w2) * self.base + np.int64(w1)
        lo = int(np.searchsorted(self.tri_k2, key, "left"))
        hi = int(np.searchsorted(self.tri_k2, key, "right"))
        if hi <= lo:
            return np.empty(0, np.int64), np.empty(0, np.float64)
        return self._take(self.tri[lo:hi], "c", "d")

    def quadgrams_after(self, w3, w2, w1):
        key = np.int64(w3) * self.base + np.int64(w2)
        lo2 = int(np.searchsorted(self.quad_k2, key, "left"))
        hi2 = int(np.searchsorted(self.quad_k2, key, "right"))
        if hi2 <= lo2:
            return np.empty(0, np.int64), np.empty(0, np.float64)
        # Внутри группы (a, b) третье слово идёт по возрастанию.
        lo = int(np.searchsorted(self.quad_c[lo2:hi2], w1, "left"))
        hi = int(np.searchsorted(self.quad_c[lo2:hi2], w1, "right"))
        if hi <= lo:
            return np.empty(0, np.int64), np.empty(0, np.float64)
        return self._take(self.quad[lo2 + lo:lo2 + hi], "d", "e")

    def ladder(self, w3, w2, w1):
        """Кандидаты и оценки Stupid Backoff для позиции после (w3, w2, w1).

        Слово None — слова нет в словаре или предложение кончилось: уровень
        лестницы выпадает, как в corpusContinuations. Возвращает None, если
        продолжений нет вовсе.
        """
        if w1 is None:
            return None
        if w3 is not None and w2 is not None:
            ids, freqs = self.quadgrams_after(w3, w2, w1)
            if len(ids):
                return ids, freqs
            ids, freqs = self.trigrams_after(w2, w1)
            if len(ids):
                return ids, freqs * BIGRAM_BACKOFF
            ids, freqs = self.bigrams_after(w1)
            if len(ids):
                return ids, freqs * UNIGRAM_BACKOFF
            return None
        if w2 is not None:
            ids, freqs = self.trigrams_after(w2, w1)
            if len(ids):
                return ids, freqs
            ids, freqs = self.bigrams_after(w1)
            if len(ids):
                return ids, freqs * BIGRAM_BACKOFF
            return None
        ids, freqs = self.bigrams_after(w1)
        if len(ids):
            return ids, freqs
        return None


def tokenize_corpus(corpus_path, token_re, word_ids, max_tokens, cache_path):
    """Корпус в поток индексов: id слова, -2 неизвестное, -1 конец предложения."""
    if os.path.exists(cache_path):
        ids = np.load(cache_path, mmap_mode="r")
        log("кеш токенов: %d" % len(ids))
        return ids, len(ids)
    log("токенизирую корпус")
    started = time.time()
    chunks = []
    total = 0
    concatenated = 0
    with gzip.open(corpus_path, "rt", encoding="utf-8", errors="replace") as handle:
        for line in handle:
            for sentence in SENTENCE_SPLIT.split(line.lower()):
                tokens = token_re.findall(sentence)
                if not tokens:
                    continue
                mapped = np.fromiter(
                    (word_ids.get(t, TOKEN_UNKNOWN) for t in tokens),
                    dtype=np.int32, count=len(tokens))
                chunks.append(mapped)
                total += len(mapped)
                if max_tokens and total >= max_tokens:
                    break
            if max_tokens and total >= max_tokens:
                break
            if total - concatenated >= 5_000_000:
                merged = np.concatenate(chunks)
                chunks = [merged]
                concatenated = total
                log("токенов: %d (%.0f с)" % (total, time.time() - started))
    ids = np.concatenate(chunks) if chunks else np.empty(0, dtype=np.int32)
    np.save(cache_path, ids)
    log("токенов: %d за %.0f с" % (len(ids), time.time() - started))
    return np.load(cache_path, mmap_mode="r"), len(ids)


class ExampleProducer(threading.Thread):
    """Генерирует примеры «контекст + кандидаты + правильное слово» в фоне.

    Каждый пример: 12 строк эмбеддинга контекста (PAD слева), до 20 строк
    кандидатов в порядке n-граммы (PAD справа), индекс правильного слова
    среди кандидатов и оценки n-грамм для валидации.
    """

    def __init__(self, ids, start, end, tables, row_of, args):
        super().__init__(daemon=True)
        self.ids = ids
        self.start_pos = start
        self.end_pos = end
        self.tables = tables
        self.row_of = row_of
        self.args = args
        self.queue = queue.Queue(maxsize=3)
        self.stop_flag = threading.Event()
        self.examples_seen = 0

    def run(self):
        try:
            self._produce()
        except BaseException as error:  # noqa: BLE001
            self.queue.put(error)
        else:
            self.queue.put(None)

    def _put(self, item):
        while True:
            try:
                self.queue.put(item, timeout=0.5)
                return
            except queue.Full:
                if self.stop_flag.is_set():
                    raise KeyboardInterrupt()

    def _produce(self):
        ids = self.ids
        ctx = np.full((CHUNK_SIZE, self.args.context), self.args.pad_row, np.int32)
        cand = np.full((CHUNK_SIZE, self.args.candidates), self.args.pad_row,
                       np.int32)
        scores = np.zeros((CHUNK_SIZE, self.args.candidates), np.float32)
        positives = np.zeros(CHUNK_SIZE, np.int32)
        counts = np.zeros(CHUNK_SIZE, np.int32)
        filled = 0
        row_of = self.row_of
        tables = self.tables
        limit = self.args.candidates
        for p in range(max(self.start_pos, 1), self.end_pos):
            if self.stop_flag.is_set():
                return
            target = ids[p]
            if target < 0:
                continue
            w1 = ids[p - 1] if ids[p - 1] >= 0 else None
            w2 = ids[p - 2] if w1 is not None and p >= 2 and ids[p - 2] >= 0 else None
            w3 = ids[p - 3] if w2 is not None and p >= 3 and ids[p - 3] >= 0 else None
            found = tables.ladder(w3, w2, w1)
            if found is None:
                continue
            cand_ids, cand_scores = found
            cand_ids = cand_ids[:limit]
            cand_scores = cand_scores[:limit]
            if len(cand_ids) == 0:
                continue
            hit = np.flatnonzero(cand_ids == target)
            if hit.size == 0:
                continue
            cand_rows = row_of[cand_ids]
            # Контекст нейросети: до 12 слов текущего предложения,
            # неизвестные слова — UNK, конец предложения обрезает.
            rows = []
            j = p - 1
            while j >= 0 and len(rows) < self.args.context and ids[j] != SENTENCE_BREAK:
                rows.append(row_of[ids[j]] if ids[j] >= 0 else self.args.unk_row)
                j -= 1
            ctx[filled, self.args.context - len(rows):] = rows[::-1]
            count = len(cand_ids)
            cand[filled, :count] = cand_rows
            scores[filled, :count] = cand_scores
            positives[filled] = hit[0]
            counts[filled] = count
            filled += 1
            self.examples_seen += 1
            if filled == CHUNK_SIZE:
                self._put((ctx.copy(), cand.copy(), scores.copy(),
                           positives.copy(), counts.copy()))
                filled = 0
        if filled > 0:
            self._put((ctx[:filled].copy(), cand[:filled].copy(),
                       scores[:filled].copy(), positives[:filled].copy(),
                       counts[:filled].copy()))

    def chunks(self):
        while True:
            item = self.queue.get()
            if item is None:
                return
            if isinstance(item, BaseException):
                raise item
            yield item


class Reranker(nn.Module):
    """GRU-переранжировщик кандидатов.

    Все операции базовые (matmul/sigmoid/tanh/mul/add), чтобы граф
    конвертировался в TFLite без fused-операторов и квантовался в int8.
    """

    def __init__(self, rows, embed, hidden, head, context, candidates):
        super().__init__()
        self.embedding = nn.Embedding(rows, embed)
        self.hidden_size = hidden
        self.context = context
        self.candidates = candidates
        nn.init.normal_(self.embedding.weight, std=0.04)
        for name in ("z", "r", "n"):
            bound = (3.0 / (embed + hidden)) ** 0.5
            setattr(self, "w" + name,
                    nn.Parameter(torch.empty(embed, hidden).uniform_(-bound, bound)))
            setattr(self, "u" + name,
                    nn.Parameter(torch.empty(hidden, hidden).uniform_(-bound, bound)))
            setattr(self, "b" + name, nn.Parameter(torch.zeros(hidden)))
        bound = (3.0 / (hidden + embed + head)) ** 0.5
        self.w1 = nn.Parameter(
            torch.empty(hidden + embed, head).uniform_(-bound, bound))
        self.b1 = nn.Parameter(torch.zeros(head))
        self.w2 = nn.Parameter(torch.zeros(head, 1))
        self.b2 = nn.Parameter(torch.zeros(1))

    def forward(self, ctx, cand):
        both = torch.cat([ctx, cand], dim=1)
        e_all = self.embedding(both)
        e = e_all[:, :ctx.size(1)]
        h = e.new_zeros(ctx.size(0), self.hidden_size)
        for step in range(self.context):
            x = e[:, step]
            z = torch.sigmoid(x @ self.wz + h @ self.uz + self.bz)
            r = torch.sigmoid(x @ self.wr + h @ self.ur + self.br)
            n = torch.tanh(x @ self.wn + (r * h) @ self.un + self.bn)
            h = (1 - z) * h + z * n
        e_c = e_all[:, ctx.size(1):]
        h_c = h.unsqueeze(1).expand(-1, cand.size(1), -1)
        f = torch.cat([h_c, e_c], dim=2)
        u = torch.tanh(f @ self.w1 + self.b1)
        return (u @ self.w2 + self.b2).squeeze(-1)

    def parameter_count(self):
        return sum(p.numel() for p in self.parameters())


def batch_stream(producer, args, epochs):
    """Батчи из чанков с локальным перемешиванием внутри чанка."""
    for _ in range(epochs):
        for ctx, cand, scores, positives, counts in producer.chunks():
            order = np.random.permutation(len(ctx))
            for start in range(0, len(order), args.batch):
                take = order[start:start + args.batch]
                yield (torch.from_numpy(ctx[take]).long(),
                       torch.from_numpy(cand[take]).long(),
                       torch.from_numpy(positives[take]).long())


def evaluate(model, arrays, args, device):
    """Точность топ-1/топ-3: чистая n-грамма, чистая нейросеть и смесь."""
    ctx, cand, scores, positives, counts = arrays
    model.eval()
    total = len(ctx)
    if total == 0:
        return None
    ngram1 = ngram3 = nn1 = blend1 = blend3 = 0
    loss_sum = 0.0
    pad_row = args.pad_row
    with torch.no_grad():
        for start in range(0, total, args.batch):
            take = slice(start, min(start + args.batch, total))
            ctx_b = torch.from_numpy(ctx[take]).long().to(device)
            cand_b = torch.from_numpy(cand[take]).long().to(device)
            pos_b = torch.from_numpy(positives[take]).long().to(device)
            logits = model(ctx_b, cand_b)
            mask = cand_b == pad_row
            logits = logits.masked_fill(mask, -1e4)
            loss_sum += F.cross_entropy(logits, pos_b, reduction="sum").item()
            probs = F.softmax(logits, dim=1).cpu().numpy()
            mask_np = mask.cpu().numpy()
            scores_b = np.where(mask_np, -1.0, scores[take])
            max_scores = np.maximum(scores_b.max(axis=1, keepdims=True), 1e-9)
            blend = (1.0 - args.alpha) * scores_b + args.alpha * max_scores * probs
            order_ngram = np.argsort(-scores_b, axis=1)
            order_nn = np.argsort(-probs, axis=1)
            order_blend = np.argsort(-blend, axis=1)
            targets = positives[take]
            ngram1 += int((order_ngram[:, 0] == targets).sum())
            nn1 += int((order_nn[:, 0] == targets).sum())
            blend1 += int((order_blend[:, 0] == targets).sum())
            for row in range(len(targets)):
                ngram3 += targets[row] in order_ngram[row, :3]
                blend3 += targets[row] in order_blend[row, :3]
    return {
        "total": total,
        "ngram_top1": ngram1 / total,
        "ngram_top3": ngram3 / total,
        "nn_top1": nn1 / total,
        "blend_top1": blend1 / total,
        "blend_top3": blend3 / total,
        "loss": loss_sum / total,
    }


def train(model, producer, args, device, steps_total):
    model.train()
    optimizer = torch.optim.Adam(model.parameters(), lr=args.lr,
                                 betas=(0.9, 0.98), weight_decay=1e-6)
    pad_row = args.pad_row
    step = 0
    loss_acc = 0.0
    acc_acc = 0.0
    seen = 0
    started = time.time()
    try:
        for ctx, cand, positives in batch_stream(producer, args, args.epochs):
            if steps_total and step >= steps_total:
                break
            ctx = ctx.to(device)
            cand = cand.to(device)
            positives = positives.to(device)
            progress = min(step / max(steps_total - 1, 1), 1.0)
            lr_scale = 0.05 + 0.95 * 0.5 * (1.0 + math.cos(math.pi * progress))
            for group in optimizer.param_groups:
                group["lr"] = args.lr * lr_scale
            logits = model(ctx, cand)
            logits = logits.masked_fill(cand == pad_row, -1e4)
            loss = F.cross_entropy(logits, positives)
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            loss_acc += loss.item()
            acc_acc += (logits.argmax(dim=1) == positives).float().mean().item()
            seen += len(ctx)
            step += 1
            if step % 200 == 0:
                rate = seen / max(time.time() - started, 1e-9)
                log("шаг %d: loss %.3f, точность %.3f, %d прим/с" %
                    (step, loss_acc / 200, acc_acc / 200, rate))
                loss_acc = 0.0
                acc_acc = 0.0
    finally:
        producer.stop_flag.set()
    return step


def collect_validation(producer, limit):
    """Собирает примеры валидации в память один раз."""
    ctx_parts, cand_parts, score_parts, pos_parts, count_parts = [], [], [], [], []
    total = 0
    try:
        for ctx, cand, scores, positives, counts in producer.chunks():
            ctx_parts.append(ctx)
            cand_parts.append(cand)
            score_parts.append(scores)
            pos_parts.append(positives)
            count_parts.append(counts)
            total += len(ctx)
            if total >= limit:
                break
    finally:
        producer.stop_flag.set()
    if total == 0:
        return None
    return (np.concatenate(ctx_parts), np.concatenate(cand_parts),
            np.concatenate(score_parts), np.concatenate(pos_parts),
            np.concatenate(count_parts))


def export_tflite(model, args, dict_words, top_ids, examples, out_dir, lang):
    """Экспорт в TFLite int8 и карта словаря neural_<lang>.map.

    Граф повторяет torch-модель оператор в оператор: тот же порядок
    умножений и активаций, чтобы квантованные числа совпали.
    """
    import tensorflow as tf

    weights = {
        "E": model.embedding.weight.detach().cpu().numpy(),
        "Wz": model.wz.detach().cpu().numpy(),
        "Uz": model.uz.detach().cpu().numpy(),
        "bz": model.bz.detach().cpu().numpy(),
        "Wr": model.wr.detach().cpu().numpy(),
        "Ur": model.ur.detach().cpu().numpy(),
        "br": model.br.detach().cpu().numpy(),
        "Wn": model.wn.detach().cpu().numpy(),
        "Un": model.un.detach().cpu().numpy(),
        "bn": model.bn.detach().cpu().numpy(),
        "W1": model.w1.detach().cpu().numpy(),
        "b1": model.b1.detach().cpu().numpy(),
        "W2": model.w2.detach().cpu().numpy(),
        "b2": model.b2.detach().cpu().numpy(),
    }
    context = args.context
    candidates = args.candidates

    constants = {key: tf.constant(value, tf.float32)
                 for key, value in weights.items()}

    @tf.function(input_signature=[
        tf.TensorSpec([1, context + candidates], tf.int32),
    ])
    def forward(ids):
        # Один gather на объединённый вход: конвертер TFLite иначе
        # дублирует таблицу эмбеддинга для каждого использования.
        e_all = tf.gather(constants["E"], ids)
        e = e_all[:, :context, :]
        h = tf.zeros([1, model.hidden_size], tf.float32)
        for step in range(context):
            x = e[:, step, :]
            z = tf.sigmoid(tf.matmul(x, constants["Wz"]) +
                           tf.matmul(h, constants["Uz"]) + constants["bz"])
            r = tf.sigmoid(tf.matmul(x, constants["Wr"]) +
                           tf.matmul(h, constants["Ur"]) + constants["br"])
            n = tf.tanh(tf.matmul(x, constants["Wn"]) +
                        tf.matmul(tf.multiply(r, h), constants["Un"]) +
                        constants["bn"])
            h = (1.0 - z) * h + tf.multiply(z, n)
        e_c = e_all[:, context:, :]
        h_c = tf.tile(h[:, None, :], [1, candidates, 1])
        f = tf.concat([h_c, e_c], axis=2)
        u = tf.tanh(tf.matmul(f, constants["W1"]) + constants["b1"])
        s = tf.matmul(u, constants["W2"]) + constants["b2"]
        return tf.reshape(s, [1, candidates])

    concrete = forward.get_concrete_function(
        tf.TensorSpec([1, context + candidates], tf.int32))

    def representative():
        for index in range(min(len(examples[0]), 300)):
            ids = np.concatenate([examples[0][index],
                                  examples[1][index]]).astype(np.int32)
            yield [np.ascontiguousarray(ids[None, :], np.int32)]

    def convert(quant):
        converter = tf.lite.TFLiteConverter.from_concrete_functions([concrete])
        converter.optimizations = [tf.lite.Optimize.DEFAULT]
        if quant == "full":
            converter.representative_dataset = representative
            converter.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS_INT8]
            # Выход оставляем float32: смесь оценок считается в приложении.
            converter.inference_output_type = tf.float32
        return converter.convert()

    mode = args.quant
    try:
        tflite_model = convert(mode)
    except BaseException as error:  # noqa: BLE001
        if mode != "dynamic":
            log("полное int8 не удалось (%s), пробую только веса int8" % error)
            mode = "dynamic"
            tflite_model = convert(mode)
        else:
            raise
    tflite_path = os.path.join(out_dir, "neural_%s.tflite" % lang)
    with open(tflite_path, "wb") as handle:
        handle.write(tflite_model)
    log("записан %s (%.1f Мб, квантование %s)" %
        (tflite_path, len(tflite_model) / 1048576.0, mode))

    # Карта словаря: какие индексы dict_<lang>.bin попали в строки эмбеддинга.
    map_path = os.path.join(out_dir, "neural_%s.map" % lang)
    with open(map_path, "wb") as handle:
        handle.write(struct.pack("<4sIII", MODEL_MAGIC, MODEL_VERSION,
                                 dict_words, len(top_ids)))
        handle.write(np.asarray(top_ids, dtype="<u4").tobytes())
    log("записан %s (%d строк)" % (map_path, len(top_ids)))
    return tflite_path, map_path


def verify_tflite(model, tflite_path, examples):
    """Прогон интерпретатора: сходство с torch-моделью и скорость."""
    import tensorflow as tf
    interpreter = tf.lite.Interpreter(model_path=tflite_path)
    interpreter.allocate_tensors()
    input_details = interpreter.get_input_details()
    output_details = interpreter.get_output_details()
    log("входы TFLite: %s" % [
        (d["name"], d["shape"].tolist(), d["dtype"].__name__) for d in input_details])
    ctx_all, cand_all = examples[0], examples[1]
    diffs = []
    model.eval()
    with torch.no_grad():
        for index in range(min(200, len(ctx_all))):
            ctx = np.ascontiguousarray(ctx_all[index:index + 1], np.int32)
            cand = np.ascontiguousarray(cand_all[index:index + 1], np.int32)
            ids = np.ascontiguousarray(
                np.concatenate([ctx[0], cand[0]]).astype(np.int32)[None, :])
            interpreter.set_tensor(input_details[0]["index"], ids)
            interpreter.invoke()
            got = interpreter.get_tensor(output_details[0]["index"])[0]
            want = model(torch.from_numpy(ctx).long(),
                         torch.from_numpy(cand).long())[0].numpy()
            p_got = np.exp(got - got.max())
            p_got /= p_got.sum()
            p_want = np.exp(want - want.max())
            p_want /= p_want.sum()
            diffs.append(float(np.abs(p_got - p_want).max()))
    log("максимальное расхождение вероятностей после квантования: %.3f" %
        max(diffs))
    started = time.time()
    runs = 100
    ctx = np.ascontiguousarray(ctx_all[:1], np.int32)
    cand = np.ascontiguousarray(cand_all[:1], np.int32)
    ids = np.ascontiguousarray(
        np.concatenate([ctx[0], cand[0]]).astype(np.int32)[None, :])
    for _ in range(runs):
        interpreter.set_tensor(input_details[0]["index"], ids)
        interpreter.invoke()
    per_run = (time.time() - started) / runs * 1000.0
    log("инференс на этом ПК: %.2f мс" % per_run)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--lang", default="ru", choices=list(SOURCES))
    parser.add_argument("--src", default="/tmp/neuralsrc")
    parser.add_argument("--out", default="lm")
    parser.add_argument("--max-tokens", type=int, default=0)
    parser.add_argument("--steps-cap", type=int, default=0)
    parser.add_argument("--epochs", type=int, default=1)
    parser.add_argument("--batch", type=int, default=512)
    parser.add_argument("--lr", type=float, default=3e-3)
    parser.add_argument("--alpha", type=float, default=0.5)
    parser.add_argument("--quant", default="full", choices=["full", "dynamic"])
    parser.add_argument("--export-only", action="store_true")
    parser.add_argument("--device", default="auto", choices=["auto", "cpu", "cuda"])
    parser.add_argument("--vocab-size", type=int, default=50_000)
    parser.add_argument("--embed", type=int, default=64)
    parser.add_argument("--hidden", type=int, default=128)
    parser.add_argument("--head", type=int, default=64)
    parser.add_argument("--context", type=int, default=12)
    parser.add_argument("--candidates", type=int, default=20)
    parser.add_argument("--val-fraction", type=float, default=0.03)
    parser.add_argument("--val-examples", type=int, default=120_000)
    parser.add_argument("--seed", type=int, default=7)
    args = parser.parse_args()

    np.random.seed(args.seed)
    torch.manual_seed(args.seed)

    os.makedirs(args.src, exist_ok=True)
    os.makedirs(args.out, exist_ok=True)
    dictionary_path = os.path.join(args.out, "dict_%s.bin" % args.lang)
    ngrams_path = os.path.join(args.out, "ngrams_%s.bin" % args.lang)
    if not os.path.exists(dictionary_path):
        raise SystemExit("нет словаря %s — сначала tools/build_dictionary.py" %
                         dictionary_path)
    if not os.path.exists(ngrams_path):
        raise SystemExit("нет n-грамм %s — сначала tools/build_ngrams.py" %
                         ngrams_path)

    words, freqs = read_dictionary(dictionary_path)
    dict_words = len(words)
    log("язык %s: слов в словаре %d" % (args.lang, dict_words))

    # Топ-K слов словаря по частоте: строки эмбеддинга. Порядок стабильный:
    # при равной частоте побеждает меньший индекс.
    top = np.argsort(-freqs, kind="stable")[:args.vocab_size]
    top_ids = top.astype(np.int64)
    row_of = np.full(dict_words, args.vocab_size, dtype=np.int32)
    row_of[top_ids] = np.arange(len(top_ids), dtype=np.int32)
    args.unk_row = args.vocab_size
    args.pad_row = args.vocab_size + 1

    if args.device == "auto":
        args.device = "cuda" if torch.cuda.is_available() else "cpu"
    device = torch.device(args.device)
    log("устройство: %s" % args.device)

    model = Reranker(args.vocab_size + 2, args.embed, args.hidden, args.head,
                     args.context, args.candidates).to(device)
    log("параметров: %d" % model.parameter_count())
    if model.parameter_count() > 4_000_000:
        raise SystemExit("модель больше 4 млн параметров — уменьшите --embed или --vocab-size")

    weights_path = os.path.join(args.src, "neural_%s.pt" % args.lang)

    def build_validation():
        tables = NgramTables(ngrams_path, dict_words)
        asset, url = SOURCES[args.lang]
        corpus = download(url, os.path.join(args.src, asset))
        word_ids = {word: index for index, word in enumerate(words)}
        token_re = RU_TOKEN if args.lang == "ru" else EN_TOKEN
        cache = os.path.join(args.src, "ids_%s_%d.npy" % (args.lang,
                                                          args.max_tokens))
        ids, total_tokens = tokenize_corpus(corpus, token_re, word_ids,
                                            args.max_tokens, cache)
        val_start = int(total_tokens * (1.0 - args.val_fraction))
        producer = ExampleProducer(ids, val_start, total_tokens, tables,
                                   row_of, args)
        producer.start()
        return collect_validation(producer, args.val_examples)

    def load_stream():
        tables = NgramTables(ngrams_path, dict_words)
        asset, url = SOURCES[args.lang]
        corpus = download(url, os.path.join(args.src, asset))
        word_ids = {word: index for index, word in enumerate(words)}
        token_re = RU_TOKEN if args.lang == "ru" else EN_TOKEN
        cache = os.path.join(args.src, "ids_%s_%d.npy" % (args.lang,
                                                          args.max_tokens))
        ids, total_tokens = tokenize_corpus(corpus, token_re, word_ids,
                                            args.max_tokens, cache)
        val_start = int(total_tokens * (1.0 - args.val_fraction))
        return tables, ids, val_start, total_tokens

    val_arrays = None
    if args.export_only:
        if not os.path.exists(weights_path):
            raise SystemExit("нет весов %s — сначала обучите модель" % weights_path)
        model.load_state_dict(torch.load(weights_path, map_location=device))
        log("веса загружены из %s" % weights_path)
        tables, ids, val_start, total_tokens = load_stream()
        val_producer = ExampleProducer(ids, val_start, total_tokens, tables,
                                       row_of, args)
        val_producer.start()
        val_arrays = collect_validation(val_producer, args.val_examples)
        if val_arrays is None:
            raise SystemExit("в валидационной части не нашлось ни одного примера")
    else:
        tables, ids, val_start, total_tokens = load_stream()
        log("обучающих токенов %d, валидационных %d" %
            (val_start, total_tokens - val_start))
        val_producer = ExampleProducer(ids, val_start, total_tokens, tables,
                                       row_of, args)
        val_producer.start()
        val_arrays = collect_validation(val_producer, args.val_examples)
        if val_arrays is None:
            raise SystemExit("в валидационной части не нашлось ни одного примера")
        producer = ExampleProducer(ids, 0, val_start, tables, row_of, args)
        producer.start()
        steps_total = args.steps_cap if args.steps_cap else 10 ** 9
        done = train(model, producer, args, device, steps_total)
        log("обучение закончено: %d шагов, %d примеров" %
            (done, producer.examples_seen))
        torch.save(model.state_dict(), weights_path)
        log("веса сохранены в %s" % weights_path)

    if val_arrays is not None:
        report = evaluate(model, val_arrays, args, device)
        if report is not None:
            log("валидация: примеров %d" % report["total"])
            log("  топ-1 n-граммы     %.4f" % report["ngram_top1"])
            log("  топ-1 нейросети    %.4f" % report["nn_top1"])
            log("  топ-1 смеси        %.4f" % report["blend_top1"])
            log("  топ-3 n-граммы     %.4f" % report["ngram_top3"])
            log("  топ-3 смеси        %.4f" % report["blend_top3"])
            if report["blend_top1"] >= report["ngram_top1"]:
                log("смесь не хуже чистой n-граммы: модель годится для поставки")
            else:
                log("ВНИМАНИЕ: смесь хуже чистой n-граммы — модель лучше не поставлять")

    tflite_path, _ = export_tflite(model, args, dict_words, top_ids,
                                   val_arrays, args.out, args.lang)
    verify_tflite(model, tflite_path, val_arrays)
    size = os.path.getsize(tflite_path)
    if size > 10 * 1024 * 1024:
        raise SystemExit("модель больше 10 МБ — уменьшите --embed или --vocab-size")
    return 0


if __name__ == "__main__":
    sys.exit(main())
