package com.example.emptykeyboard

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Синтез звуков нажатия: короткие PCM-фрагменты 20–70 мс, моно, 44,1 кГц.
 *
 * Все наборы генерируются кодом на устройстве при первом запуске и кешируются
 * в приватную папку приложения (см. [KeySounds]): готовых звуковых файлов в APK
 * нет, сети синтез не требует. Формулы наборов собраны ниже в одном месте.
 */
internal object KeySoundSynth {

    const val SAMPLE_RATE = 44100

    /** Версия формул: изменился синтез — кеш перегенерируется. */
    const val VERSION = 2

    private enum class Wave { SINE, SQUARE, SAW, TRIANGLE }

    fun generate(setId: String, kind: KeySoundKind): ShortArray {
        val builder = build(setId, kind)
        builder.normalize()
        return builder.data
    }

    fun fileName(setId: String, kind: KeySoundKind): String =
        setId + "_" + kind.name.lowercase() + ".wav"

    /** Запись WAV: PCM 16 бит, моно, без сжатия. */
    fun writeWav(file: File, samples: ShortArray) {
        val parent = file.parentFile
        if (parent != null && !parent.isDirectory) parent.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            val byteCount = samples.size * 2
            val header = ByteArray(44)
            ascii(header, 0, "RIFF")
            intLe(header, 4, 36 + byteCount)
            ascii(header, 8, "WAVE")
            ascii(header, 12, "fmt ")
            intLe(header, 16, 16)
            shortLe(header, 20, 1)
            shortLe(header, 22, 1)
            intLe(header, 24, SAMPLE_RATE)
            intLe(header, 28, SAMPLE_RATE * 2)
            shortLe(header, 32, 2)
            shortLe(header, 34, 16)
            ascii(header, 36, "data")
            intLe(header, 40, byteCount)
            raf.write(header)
            val bytes = ByteArray(byteCount)
            for (i in samples.indices) {
                val v = samples[i].toInt()
                bytes[i * 2] = (v and 0xFF).toByte()
                bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            raf.write(bytes)
        }
    }

    private fun ascii(target: ByteArray, offset: Int, value: String) {
        for (i in value.indices) target[offset + i] = value[i].code.toByte()
    }

    private fun intLe(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
        target[offset + 2] = ((value shr 16) and 0xFF).toByte()
        target[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun shortLe(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    // ------------------------------------------------------------------
    // Наборы звуков. Для каждого — свои звуки букв, пробела, Backspace и Enter.
    // ------------------------------------------------------------------

    private fun build(setId: String, kind: KeySoundKind): SoundBuilder = when (setId) {
        "blue" -> blue(kind)
        "red" -> red(kind)
        "brown" -> brown(kind)
        "typewriter" -> typewriter(kind)
        "drop" -> drop(kind)
        "bubble" -> bubble(kind)
        "wood" -> wood(kind)
        "glass" -> glass(kind)
        "bell" -> bell(kind)
        "mouse" -> mouse(kind)
        "bit8" -> bit8(kind)
        "laser" -> laser(kind)
        "drum" -> drum(kind)
        "bongo" -> bongo(kind)
        "piano" -> piano(kind)
        "guitar" -> guitar(kind)
        "cat" -> cat(kind)
        "ping" -> ping(kind)
        "tap" -> tap(kind)
        "vacuum" -> vacuum(kind)
        "cosmos" -> cosmos(kind)
        "snap" -> snap(kind)
        "pop" -> pop(kind)
        "woodpecker" -> woodpecker(kind)
        "beep" -> beep(kind)
        "cricket" -> cricket(kind)
        else -> soft(kind)
    }

    /** Мягкий клик: короткий шумовой щелчок с приглушённым верхом. */
    private fun soft(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 30, 40, 35, 45), 0.9, "soft", kind)
        when (kind) {
            KeySoundKind.LETTER ->
                b.addNoise(0.85, 0.002, 6.0, lpStart = 3600.0, lpEnd = 1800.0)
            KeySoundKind.SPACE ->
                b.addNoise(0.85, 0.004, 5.0, lpStart = 2400.0, lpEnd = 1200.0)
            KeySoundKind.BACKSPACE -> {
                b.addNoise(0.8, 0.002, 7.0, lpStart = 3400.0)
                b.addNoise(0.7, 0.002, 7.0, at = 0.45, lpStart = 2600.0)
            }
            KeySoundKind.ENTER -> {
                b.addNoise(0.8, 0.004, 4.0, lpStart = 1900.0)
                b.addSine(150.0, 0.3, 0.004, 5.0)
            }
        }
        return b
    }

    /** Синяя механика: резкий высокий клик с коротким звоном. */
    private fun blue(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 25, 35, 30, 40), 0.95, "blue", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addNoise(0.8, 0.001, 8.0, hp = 1500.0)
                b.addSine(2400.0, 0.25, 0.001, 5.0)
            }
            KeySoundKind.SPACE -> {
                b.addNoise(0.8, 0.002, 6.0, lpStart = 4000.0, lpEnd = 1500.0)
                b.addSine(1800.0, 0.2, 0.002, 4.0)
            }
            KeySoundKind.BACKSPACE -> {
                b.addNoise(0.75, 0.001, 9.0, hp = 1200.0)
                b.addNoise(0.6, 0.001, 9.0, at = 0.5, lpStart = 3000.0)
            }
            KeySoundKind.ENTER -> {
                b.addNoise(0.8, 0.002, 6.0, lpStart = 2500.0, lpEnd = 1400.0)
                b.addSine(2000.0, 0.2, 0.001, 4.0)
                b.addSine(2650.0, 0.12, 0.001, 3.0)
            }
        }
        return b
    }

    /** Красная механика: ровный линейный щелчок без звона. */
    private fun red(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 25, 32, 28, 38), 0.9, "red", kind)
        when (kind) {
            KeySoundKind.LETTER ->
                b.addNoise(0.85, 0.002, 7.0, lpStart = 2800.0, lpEnd = 1600.0)
            KeySoundKind.SPACE ->
                b.addNoise(0.85, 0.003, 6.0, lpStart = 2200.0, lpEnd = 1200.0)
            KeySoundKind.BACKSPACE -> {
                b.addNoise(0.8, 0.002, 8.0, lpStart = 2600.0)
                b.addNoise(0.65, 0.002, 8.0, at = 0.45, lpStart = 2000.0)
            }
            KeySoundKind.ENTER -> {
                b.addNoise(0.8, 0.003, 5.0, lpStart = 2000.0, lpEnd = 1000.0)
                b.addSine(130.0, 0.25, 0.003, 5.0)
            }
        }
        return b
    }

    /** Коричневая механика: приглушённый «ток» с низким ударом. */
    private fun brown(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 30, 40, 32, 45), 1.0, "brown", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addNoise(0.8, 0.002, 6.0, lpStart = 1200.0, lpEnd = 600.0)
                b.addSine(170.0, 0.35, 0.001, 5.0)
            }
            KeySoundKind.SPACE -> {
                b.addNoise(0.8, 0.003, 5.0, lpStart = 900.0)
                b.addSine(130.0, 0.4, 0.002, 4.5)
            }
            KeySoundKind.BACKSPACE -> {
                b.addNoise(0.75, 0.002, 7.0, lpStart = 1000.0)
                b.addNoise(0.6, 0.002, 7.0, at = 0.45, lpStart = 800.0)
            }
            KeySoundKind.ENTER -> {
                b.addSine(110.0, 0.5, 0.002, 4.0)
                b.addNoise(0.5, 0.003, 5.0, lpStart = 700.0)
            }
        }
        return b
    }

    /** Пишущая машинка: удар по литере, у Enter — звонок каретки. */
    private fun typewriter(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 35, 40, 30, 70), 0.95, "typewriter", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addNoise(0.7, 0.001, 8.0, hp = 2000.0)
                b.addNoise(0.45, 0.002, 6.0, lpStart = 500.0)
                b.addSine(3000.0, 0.12, 0.001, 3.0)
            }
            KeySoundKind.SPACE -> {
                b.addNoise(0.75, 0.002, 7.0, lpStart = 3000.0, lpEnd = 1000.0)
                b.addNoise(0.45, 0.002, 6.0, lpStart = 400.0)
            }
            KeySoundKind.BACKSPACE -> b.addNoise(0.7, 0.001, 8.0, hp = 2500.0)
            KeySoundKind.ENTER -> b.addTones(
                doubleArrayOf(1200.0, 1200.0 * 2.4, 1200.0 * 3.9),
                doubleArrayOf(1.0, 0.5, 0.25),
                0.75, 0.002, 2.2
            )
        }
        return b
    }

    /** Капля: падающий частотный «блюп». */
    private fun drop(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 40, 55, 35, 60), 0.9, "drop", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addSweep(1000.0, 350.0, 0.85, 0.002, 2.5)
            KeySoundKind.SPACE -> b.addSweep(700.0, 200.0, 0.9, 0.002, 2.2)
            KeySoundKind.BACKSPACE -> b.addSweep(400.0, 900.0, 0.7, 0.002, 3.0)
            KeySoundKind.ENTER -> {
                b.addSweep(900.0, 300.0, 0.8, 0.002, 2.5, lenMs = 25)
                b.addSweep(650.0, 220.0, 0.7, 0.002, 2.5, at = 0.45, lenMs = 25)
            }
        }
        return b
    }

    /** Пузырь: всплывающий «бульк». */
    private fun bubble(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 30, 45, 30, 55), 0.85, "bubble", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addSweep(300.0, 800.0, 0.8, 0.002, 2.2)
            KeySoundKind.SPACE -> b.addSweep(180.0, 600.0, 0.85, 0.002, 2.0)
            KeySoundKind.BACKSPACE -> b.addSweep(500.0, 1100.0, 0.6, 0.002, 2.5)
            KeySoundKind.ENTER -> {
                b.addSweep(250.0, 700.0, 0.75, 0.002, 2.2, lenMs = 24)
                b.addSweep(350.0, 900.0, 0.65, 0.002, 2.2, at = 0.5, lenMs = 24)
            }
        }
        return b
    }

    /** Дерево: глухой деревянный стук. */
    private fun wood(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 30, 40, 45, 50), 1.0, "wood", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addSine(190.0, 0.7, 0.001, 4.0)
                b.addNoise(0.5, 0.001, 8.0, lpStart = 1000.0)
            }
            KeySoundKind.SPACE -> {
                b.addSine(150.0, 0.75, 0.001, 3.5)
                b.addNoise(0.45, 0.002, 7.0, lpStart = 800.0)
            }
            KeySoundKind.BACKSPACE -> {
                b.addSine(210.0, 0.6, 0.001, 5.0, lenMs = 22)
                b.addSine(190.0, 0.55, 0.001, 5.0, at = 0.45, lenMs = 22)
                b.addNoise(0.4, 0.001, 8.0, lpStart = 900.0)
            }
            KeySoundKind.ENTER -> {
                b.addSine(120.0, 0.8, 0.002, 3.5)
                b.addNoise(0.6, 0.002, 6.0, lpStart = 600.0)
            }
        }
        return b
    }

    /** Стекло: высокий звонкий «дзынь». */
    private fun glass(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 35, 45, 30, 60), 0.8, "glass", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addTones(
                    doubleArrayOf(3400.0, 6800.0, 10200.0),
                    doubleArrayOf(1.0, 0.5, 0.25),
                    0.75, 0.001, 3.0
                )
                b.addNoise(0.4, 0.001, 8.0, hp = 2500.0)
            }
            KeySoundKind.SPACE -> b.addTones(
                doubleArrayOf(2600.0, 5200.0),
                doubleArrayOf(1.0, 0.45),
                0.8, 0.001, 2.5
            )
            KeySoundKind.BACKSPACE -> {
                b.addNoise(0.7, 0.001, 8.0, hp = 3000.0)
                b.addSine(3800.0, 0.3, 0.001, 3.0)
            }
            KeySoundKind.ENTER -> b.addTones(
                doubleArrayOf(2100.0, 2100.0 * 2.4, 2100.0 * 3.9),
                doubleArrayOf(1.0, 0.6, 0.3),
                0.8, 0.001, 2.0
            )
        }
        return b
    }

    /** Колокольчик: гармонический звон с затуханием. */
    private fun bell(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 55, 70, 40, 70), 0.8, "bell", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addTones(
                doubleArrayOf(1568.0, 1568.0 * 2.0, 1568.0 * 2.4, 1568.0 * 3.0),
                doubleArrayOf(1.0, 0.55, 0.3, 0.15),
                0.8, 0.002, 1.8
            )
            KeySoundKind.SPACE -> b.addTones(
                doubleArrayOf(1175.0, 1175.0 * 2.0, 1175.0 * 2.4),
                doubleArrayOf(1.0, 0.5, 0.25),
                0.8, 0.002, 1.6
            )
            KeySoundKind.BACKSPACE -> b.addTones(
                doubleArrayOf(1975.0, 1975.0 * 2.0),
                doubleArrayOf(1.0, 0.4),
                0.7, 0.001, 2.5
            )
            KeySoundKind.ENTER -> {
                b.addTones(
                    doubleArrayOf(1568.0, 1568.0 * 2.0, 1568.0 * 2.4),
                    doubleArrayOf(1.0, 0.5, 0.25),
                    0.8, 0.002, 1.7
                )
                b.addTones(
                    doubleArrayOf(2093.0, 2093.0 * 2.0),
                    doubleArrayOf(0.7, 0.35),
                    0.6, 0.002, 1.9, at = 0.35
                )
            }
        }
        return b
    }

    /** Мышь: сухой короткий щелчок кнопки. */
    private fun mouse(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 20, 30, 25, 35), 0.9, "mouse", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addNoise(0.8, 0.001, 10.0, hp = 2000.0)
                b.addSweep(3000.0, 1500.0, 0.15, 0.001, 3.0)
            }
            KeySoundKind.SPACE -> {
                b.addNoise(0.8, 0.002, 8.0, lpStart = 5000.0, lpEnd = 2500.0)
                b.addNoise(0.6, 0.002, 8.0, at = 0.55, hp = 1800.0)
            }
            KeySoundKind.BACKSPACE -> {
                b.addNoise(0.7, 0.001, 10.0, hp = 2500.0)
                b.addNoise(0.6, 0.001, 10.0, at = 0.5, hp = 2500.0)
            }
            KeySoundKind.ENTER -> {
                b.addNoise(0.75, 0.001, 9.0, hp = 2200.0)
                b.addSweep(2200.0, 2600.0, 0.18, 0.02, 2.0)
            }
        }
        return b
    }

    /** 8-бит: прямоугольные бипы в духе старых консолей. */
    private fun bit8(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 30, 40, 35, 50), 0.75, "bit8", kind)
        when (kind) {
            KeySoundKind.LETTER ->
                b.addSweep(440.0, 440.0, 0.7, 0.02, 0.6, wave = Wave.SQUARE)
            KeySoundKind.SPACE ->
                b.addSweep(294.0, 294.0, 0.7, 0.02, 0.5, wave = Wave.SQUARE)
            KeySoundKind.BACKSPACE ->
                b.addSweep(523.0, 262.0, 0.65, 0.02, 0.8, wave = Wave.SQUARE)
            KeySoundKind.ENTER -> {
                b.addSweep(330.0, 330.0, 0.65, 0.02, 0.5, wave = Wave.SQUARE, lenMs = 24)
                b.addSweep(494.0, 494.0, 0.65, 0.02, 0.5, wave = Wave.SQUARE, at = 0.5, lenMs = 24)
            }
        }
        return b
    }

    /** Лазер: свип вниз с «фазером». */
    private fun laser(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 45, 60, 35, 65), 0.7, "laser", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addSweep(2400.0, 180.0, 0.6, 0.002, 1.2, wave = Wave.SAW)
            KeySoundKind.SPACE -> b.addSweep(1800.0, 90.0, 0.65, 0.002, 1.0, wave = Wave.SAW)
            KeySoundKind.BACKSPACE -> b.addSweep(2800.0, 300.0, 0.55, 0.002, 1.4, wave = Wave.SAW)
            KeySoundKind.ENTER -> b.addSweep(1500.0, 60.0, 0.65, 0.002, 0.9, wave = Wave.SAW)
        }
        return b
    }

    /** Барабан: бочка с шумовым ударом. */
    private fun drum(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 40, 45, 30, 60), 1.0, "drum", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addSweep(150.0, 55.0, 0.9, 0.001, 2.2)
                b.addNoise(0.3, 0.001, 7.0, lpStart = 3000.0)
            }
            KeySoundKind.SPACE -> {
                b.addSweep(120.0, 50.0, 0.8, 0.001, 2.0)
                b.addNoise(0.75, 0.001, 5.0, hp = 400.0)
            }
            KeySoundKind.BACKSPACE -> b.addNoise(0.6, 0.001, 6.0, hp = 800.0)
            KeySoundKind.ENTER -> {
                b.addSweep(170.0, 45.0, 0.95, 0.001, 2.0)
                b.addNoise(0.4, 0.001, 6.0, lpStart = 4000.0, lpEnd = 1500.0)
            }
        }
        return b
    }

    /** Бонго: мембранные удары с уходящей высотой. */
    private fun bongo(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 45, 55, 35, 60), 0.95, "bongo", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addSweep(340.0, 270.0, 0.85, 0.001, 2.8)
                b.addNoise(0.35, 0.001, 8.0, lpStart = 1500.0)
            }
            KeySoundKind.SPACE -> b.addSweep(240.0, 190.0, 0.9, 0.001, 2.6)
            KeySoundKind.BACKSPACE -> b.addSweep(420.0, 330.0, 0.7, 0.001, 3.0)
            KeySoundKind.ENTER -> {
                b.addSweep(300.0, 240.0, 0.8, 0.001, 2.6, lenMs = 30)
                b.addSweep(380.0, 300.0, 0.7, 0.001, 2.6, at = 0.45, lenMs = 30)
            }
        }
        return b
    }

    /** Пианино: удар по струне с гармониками, у Enter — арпеджио. */
    private fun piano(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 60, 70, 40, 70), 0.85, "piano", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addTones(
                doubleArrayOf(262.0, 524.0, 786.0, 1048.0, 1310.0),
                doubleArrayOf(1.0, 0.6, 0.35, 0.2, 0.1),
                0.85, 0.002, 1.8
            )
            KeySoundKind.SPACE -> b.addTones(
                doubleArrayOf(196.0, 392.0, 588.0, 784.0),
                doubleArrayOf(1.0, 0.55, 0.3, 0.15),
                0.85, 0.002, 1.6
            )
            KeySoundKind.BACKSPACE -> b.addTones(
                doubleArrayOf(330.0, 660.0, 990.0),
                doubleArrayOf(1.0, 0.5, 0.2),
                0.7, 0.002, 2.4
            )
            KeySoundKind.ENTER -> {
                b.addTones(
                    doubleArrayOf(262.0, 524.0, 786.0),
                    doubleArrayOf(1.0, 0.55, 0.25),
                    0.8, 0.002, 1.8, lenMs = 45
                )
                b.addTones(
                    doubleArrayOf(392.0, 784.0),
                    doubleArrayOf(1.0, 0.45),
                    0.8, 0.002, 1.8, at = 0.3, lenMs = 45
                )
                b.addTones(
                    doubleArrayOf(523.0, 1046.0),
                    doubleArrayOf(1.0, 0.4),
                    0.8, 0.002, 1.8, at = 0.6, lenMs = 28
                )
            }
        }
        return b
    }

    /** Гитара: щипок струны (Карплус — Стронг). */
    private fun guitar(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 65, 70, 45, 70), 0.85, "guitar", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addKarplus(329.0, 0.85, damping = 0.997)
            KeySoundKind.SPACE -> b.addKarplus(164.0, 0.9, damping = 0.998)
            KeySoundKind.BACKSPACE -> b.addKarplus(440.0, 0.75, damping = 0.994)
            KeySoundKind.ENTER -> {
                b.addKarplus(262.0, 0.8, damping = 0.996, lenMs = 45)
                b.addKarplus(392.0, 0.7, damping = 0.996, at = 0.3, lenMs = 45)
            }
        }
        return b
    }

    /** Кошка: короткое мягкое «мяу» из свипов. */
    private fun cat(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 45, 60, 35, 65), 0.7, "cat", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addSweep(650.0, 950.0, 0.5, 0.15, 1.5)
            KeySoundKind.SPACE -> b.addSweep(600.0, 1000.0, 0.5, 0.2, 1.2)
            KeySoundKind.BACKSPACE -> b.addSweep(700.0, 400.0, 0.45, 0.05, 2.0)
            KeySoundKind.ENTER -> {
                b.addSweep(450.0, 800.0, 0.45, 0.15, 1.6, lenMs = 32)
                b.addSweep(800.0, 400.0, 0.4, 0.05, 1.8, at = 0.5, lenMs = 32)
            }
        }
        return b
    }

    /** Пинг: сонар с тихим эхом. */
    private fun ping(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 65, 70, 45, 70), 0.75, "ping", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addSine(1250.0, 0.7, 0.002, 1.5)
                b.addSine(1250.0, 0.25, 0.002, 2.0, at = 0.4)
            }
            KeySoundKind.SPACE -> {
                b.addSine(900.0, 0.7, 0.002, 1.3)
                b.addSine(900.0, 0.22, 0.002, 1.8, at = 0.45)
            }
            KeySoundKind.BACKSPACE -> b.addSine(1500.0, 0.6, 0.002, 2.0)
            KeySoundKind.ENTER -> {
                b.addSine(1050.0, 0.7, 0.002, 1.2)
                b.addSine(1050.0, 0.25, 0.002, 1.6, at = 0.35)
                b.addSine(1050.0, 0.1, 0.002, 1.8, at = 0.65)
            }
        }
        return b
    }

    /** Тихий тап: едва слышный приглушённый стук. */
    private fun tap(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 22, 30, 26, 35), 0.45, "tap", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addNoise(0.8, 0.002, 6.0, lpStart = 800.0)
            KeySoundKind.SPACE -> b.addNoise(0.8, 0.003, 5.0, lpStart = 600.0)
            KeySoundKind.BACKSPACE -> {
                b.addNoise(0.7, 0.002, 6.0, lpStart = 900.0)
                b.addNoise(0.6, 0.002, 6.0, at = 0.5, lpStart = 700.0)
            }
            KeySoundKind.ENTER -> {
                b.addNoise(0.7, 0.003, 4.0, lpStart = 500.0)
                b.addSine(120.0, 0.3, 0.003, 4.0)
            }
        }
        return b
    }

    /** Вакуум: шумовое «вжух» с уходящим фильтром. */
    private fun vacuum(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 50, 60, 40, 65), 0.65, "vacuum", kind)
        when (kind) {
            KeySoundKind.LETTER ->
                b.addNoise(0.9, 0.1, 0.9, lpStart = 400.0, lpEnd = 3000.0)
            KeySoundKind.SPACE ->
                b.addNoise(0.9, 0.12, 0.8, lpStart = 300.0, lpEnd = 2500.0)
            KeySoundKind.BACKSPACE ->
                b.addNoise(0.9, 0.05, 1.2, lpStart = 2500.0, lpEnd = 500.0)
            KeySoundKind.ENTER ->
                b.addNoise(0.9, 0.15, 0.7, lpStart = 200.0, lpEnd = 3500.0)
        }
        return b
    }

    /** Космос: расстроенные синусы с биениями. */
    private fun cosmos(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 55, 70, 40, 70), 0.7, "cosmos", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addSine(660.0, 0.5, 0.08, 1.5)
                b.addSine(663.5, 0.4, 0.08, 1.5)
                b.addSine(990.0, 0.15, 0.1, 2.0)
            }
            KeySoundKind.SPACE -> {
                b.addSine(440.0, 0.5, 0.1, 1.3)
                b.addSine(442.0, 0.4, 0.1, 1.3)
                b.addSine(880.0, 0.12, 0.12, 1.8)
            }
            KeySoundKind.BACKSPACE -> {
                b.addSine(880.0, 0.5, 0.05, 2.0)
                b.addSine(883.0, 0.4, 0.05, 2.0)
            }
            KeySoundKind.ENTER -> {
                b.addSine(330.0, 0.5, 0.12, 1.2)
                b.addSine(332.0, 0.4, 0.12, 1.2)
                b.addSine(660.0, 0.15, 0.12, 1.6)
                b.addSweep(1200.0, 300.0, 0.2, 0.1, 1.0)
            }
        }
        return b
    }

    /** Щелчок пальцев: резкий крэк и низкий поп. */
    private fun snap(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 22, 30, 26, 35), 0.95, "snap", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addNoise(0.8, 0.001, 12.0, hp = 1500.0)
                b.addSine(220.0, 0.4, 0.001, 4.0)
            }
            KeySoundKind.SPACE -> {
                b.addNoise(0.8, 0.001, 12.0, hp = 1200.0)
                b.addSine(170.0, 0.5, 0.001, 3.5)
            }
            KeySoundKind.BACKSPACE -> {
                b.addNoise(0.7, 0.001, 12.0, hp = 1800.0)
                b.addNoise(0.6, 0.001, 12.0, at = 0.5, hp = 1500.0)
            }
            KeySoundKind.ENTER -> {
                b.addNoise(0.8, 0.001, 12.0, hp = 1400.0)
                b.addSine(140.0, 0.5, 0.001, 3.0)
            }
        }
        return b
    }

    /** Поп: лопающийся шарик. */
    private fun pop(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 25, 35, 22, 40), 0.85, "pop", kind)
        when (kind) {
            KeySoundKind.LETTER -> b.addSweep(180.0, 420.0, 0.9, 0.001, 1.8)
            KeySoundKind.SPACE -> b.addSweep(120.0, 320.0, 0.9, 0.001, 1.6)
            KeySoundKind.BACKSPACE -> b.addSweep(300.0, 700.0, 0.8, 0.001, 2.2)
            KeySoundKind.ENTER -> {
                b.addSweep(180.0, 420.0, 0.85, 0.001, 1.8, lenMs = 18)
                b.addSweep(200.0, 480.0, 0.75, 0.001, 1.8, at = 0.5, lenMs = 18)
            }
        }
        return b
    }

    /** Дятел: быстрая серия деревянных стуков. */
    private fun woodpecker(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 45, 55, 35, 65), 0.95, "woodpecker", kind)
        val knock = { bld: SoundBuilder, at: Double, freq: Double ->
            bld.addSine(freq, 0.6, 0.001, 6.0, at = at, lenMs = 12)
            bld.addNoise(0.35, 0.001, 8.0, at = at, lenMs = 10, lpStart = 900.0)
        }
        when (kind) {
            KeySoundKind.LETTER -> {
                knock(b, 0.0, 260.0)
                knock(b, 0.33, 240.0)
                knock(b, 0.66, 220.0)
            }
            KeySoundKind.SPACE -> {
                knock(b, 0.0, 250.0)
                knock(b, 0.28, 235.0)
                knock(b, 0.56, 220.0)
                knock(b, 0.82, 205.0)
            }
            KeySoundKind.BACKSPACE -> {
                knock(b, 0.0, 270.0)
                knock(b, 0.5, 250.0)
            }
            KeySoundKind.ENTER -> {
                knock(b, 0.0, 280.0)
                knock(b, 0.25, 265.0)
                knock(b, 0.5, 250.0)
                knock(b, 0.78, 230.0)
            }
        }
        return b
    }

    /** Ретро-бип: писк старого ПК-спикера. */
    private fun beep(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 30, 45, 35, 55), 0.6, "beep", kind)
        when (kind) {
            KeySoundKind.LETTER ->
                b.addSweep(880.0, 880.0, 0.55, 0.03, 0.4, wave = Wave.SQUARE)
            KeySoundKind.SPACE ->
                b.addSweep(660.0, 660.0, 0.55, 0.03, 0.3, wave = Wave.SQUARE)
            KeySoundKind.BACKSPACE ->
                b.addSweep(990.0, 740.0, 0.55, 0.03, 0.5, wave = Wave.SQUARE)
            KeySoundKind.ENTER -> {
                b.addSweep(880.0, 880.0, 0.55, 0.03, 0.4, wave = Wave.SQUARE, lenMs = 24)
                b.addSweep(1320.0, 1320.0, 0.55, 0.03, 0.4, wave = Wave.SQUARE, at = 0.55, lenMs = 24)
            }
        }
        return b
    }

    /** Сверчок: быстрые пички высокой частоты. */
    private fun cricket(kind: KeySoundKind): SoundBuilder {
        val b = SoundBuilder(msFor(kind, 45, 60, 35, 65), 0.55, "cricket", kind)
        when (kind) {
            KeySoundKind.LETTER -> {
                b.addSine(4500.0, 0.6, 0.002, 5.0, lenMs = 9)
                b.addSine(4500.0, 0.6, 0.002, 5.0, at = 0.33, lenMs = 9)
                b.addSine(4500.0, 0.6, 0.002, 5.0, at = 0.66, lenMs = 9)
            }
            KeySoundKind.SPACE -> {
                b.addSine(4200.0, 0.6, 0.002, 5.0, lenMs = 10)
                b.addSine(4200.0, 0.6, 0.002, 5.0, at = 0.26, lenMs = 10)
                b.addSine(4200.0, 0.6, 0.002, 5.0, at = 0.52, lenMs = 10)
                b.addSine(4200.0, 0.6, 0.002, 5.0, at = 0.78, lenMs = 10)
            }
            KeySoundKind.BACKSPACE -> {
                b.addSine(4700.0, 0.55, 0.002, 5.0, lenMs = 10)
                b.addSine(4700.0, 0.55, 0.002, 5.0, at = 0.5, lenMs = 10)
            }
            KeySoundKind.ENTER -> {
                b.addSine(4500.0, 0.6, 0.002, 5.0, lenMs = 9)
                b.addSine(4500.0, 0.6, 0.002, 5.0, at = 0.2, lenMs = 9)
                b.addSine(4500.0, 0.6, 0.002, 5.0, at = 0.4, lenMs = 9)
                b.addSine(4700.0, 0.5, 0.002, 5.0, at = 0.68, lenMs = 9)
                b.addSine(4700.0, 0.5, 0.002, 5.0, at = 0.85, lenMs = 9)
            }
        }
        return b
    }

    /** Длительность звука в мс для набора. */
    private fun msFor(
        kind: KeySoundKind,
        letter: Int,
        space: Int,
        backspace: Int,
        enter: Int
    ): Int = when (kind) {
        KeySoundKind.LETTER -> letter
        KeySoundKind.SPACE -> space
        KeySoundKind.BACKSPACE -> backspace
        KeySoundKind.ENTER -> enter
    }.coerceIn(20, 70)

    // ------------------------------------------------------------------
    // Построитель одного звука.
    // ------------------------------------------------------------------

    /**
     * Буфер одного звука: компоненты (синусы, шум, свипы) смешиваются
     * в конце нормализацией по пику. Огибающая — атакя и степенное затухание,
     * поэтому звук всегда заканчивается в нуле без щелчка на обрыве.
     */
    private class SoundBuilder(
        val ms: Int,
        val gain: Double,
        setId: String,
        kind: KeySoundKind
    ) {
        val n = (SAMPLE_RATE * ms / 1000.0).toInt()
        val data = ShortArray(n)
        private val mix = DoubleArray(n)
        private val random = Random(setId.hashCode() * 131 + kind.ordinal * 17 + 5)

        /** Синус постоянной высоты. */
        fun addSine(
            freq: Double,
            amp: Double,
            attack: Double,
            decay: Double,
            at: Double = 0.0,
            lenMs: Int? = null
        ) {
            addSweep(freq, freq, amp, attack, decay, at, Wave.SINE, lenMs = lenMs)
        }

        /**
         * Свип от f0 к f1. Высота меняется экспоненциально (музыкальнее) —
         * либо линейно, если exponential = false.
         */
        fun addSweep(
            f0: Double,
            f1: Double,
            amp: Double,
            attack: Double,
            decay: Double,
            at: Double = 0.0,
            wave: Wave = Wave.SINE,
            exponential: Boolean = true,
            lenMs: Int? = null,
            duty: Double = 0.5
        ) {
            val offset = offsetFor(at)
            val len = lengthFor(offset, lenMs)
            if (len <= 2) return
            val ratio = f1 / f0
            var phase = 0.0
            for (i in 0 until len) {
                val t = i.toDouble() / len
                val f = if (exponential) f0 * ratio.pow(t) else f0 + (f1 - f0) * t
                phase += 2.0 * PI * f / SAMPLE_RATE
                mix[offset + i] += waveValue(wave, phase, duty) * amp * envelope(t, attack, decay)
            }
        }

        /** Шум: опционально фильтры НЧ (с движущимся срезом) и ВЧ. */
        fun addNoise(
            amp: Double,
            attack: Double,
            decay: Double,
            at: Double = 0.0,
            lpStart: Double? = null,
            lpEnd: Double? = null,
            hp: Double? = null,
            lenMs: Int? = null
        ) {
            val offset = offsetFor(at)
            val len = lengthFor(offset, lenMs)
            if (len <= 2) return
            var lpState = 0.0
            var hpState = 0.0
            val lpFrom = lpStart ?: lpEnd
            val lpTo = lpEnd ?: lpStart
            for (i in 0 until len) {
                val t = i.toDouble() / len
                var sample = random.nextDouble() * 2.0 - 1.0
                if (hp != null) {
                    val aHp = lowpassCoefficient(hp)
                    hpState += aHp * (sample - hpState)
                    sample -= hpState
                }
                if (lpFrom != null && lpTo != null) {
                    val cutoff = lpFrom + (lpTo - lpFrom) * t
                    val aLp = lowpassCoefficient(cutoff)
                    lpState += aLp * (sample - lpState)
                    sample = lpState
                }
                mix[offset + i] += sample * amp * envelope(t, attack, decay)
            }
        }

        /** Несколько синусов заданных частот с общими амплитудами. */
        fun addTones(
            freqs: DoubleArray,
            levels: DoubleArray,
            amp: Double,
            attack: Double,
            decay: Double,
            at: Double = 0.0,
            lenMs: Int? = null
        ) {
            val offset = offsetFor(at)
            val len = lengthFor(offset, lenMs)
            if (len <= 2) return
            val phases = DoubleArray(freqs.size)
            for (i in 0 until len) {
                val t = i.toDouble() / len
                var value = 0.0
                for (k in freqs.indices) {
                    phases[k] += 2.0 * PI * freqs[k] / SAMPLE_RATE
                    value += sin(phases[k]) * levels[k]
                }
                mix[offset + i] += value * amp * envelope(t, attack, decay)
            }
        }

        /** Щипок струны по Карплусу — Стронгу. */
        fun addKarplus(
            freq: Double,
            amp: Double,
            at: Double = 0.0,
            damping: Double = 0.996,
            lenMs: Int? = null
        ) {
            val offset = offsetFor(at)
            val len = lengthFor(offset, lenMs)
            if (len <= 4) return
            val period = (SAMPLE_RATE / freq).toInt().coerceAtLeast(2)
            val delay = DoubleArray(period) { random.nextDouble() * 2.0 - 1.0 }
            var index = 0
            for (i in 0 until len) {
                val t = i.toDouble() / len
                val current = delay[index]
                val next = delay[(index + 1) % period]
                delay[index] = (current + next) * 0.5 * damping
                mix[offset + i] += current * amp * envelope(t, 0.0, 1.6)
                index = (index + 1) % period
            }
        }

        fun normalize() {
            var peak = 0.0
            for (v in mix) {
                if (abs(v) > peak) peak = abs(v)
            }
            val target = 32767.0 * 0.92 * gain
            val scale = if (peak > 1e-9) target / peak else 0.0
            for (i in mix.indices) {
                val v = mix[i] * scale
                data[i] = v.coerceIn(-32768.0, 32767.0).toInt().toShort()
            }
        }

        private fun offsetFor(at: Double): Int = (at * n).toInt().coerceIn(0, (n - 1).coerceAtLeast(0))

        private fun lengthFor(offset: Int, lenMs: Int?): Int {
            val remaining = n - offset
            if (lenMs == null) return remaining
            val wanted = (SAMPLE_RATE * lenMs / 1000.0).toInt()
            return wanted.coerceAtMost(remaining)
        }

        private fun envelope(t: Double, attack: Double, decay: Double): Double {
            val a = if (attack <= 0.0) 1.0 else (t / attack).coerceAtMost(1.0)
            return a * (1.0 - t).pow(decay)
        }

        private fun lowpassCoefficient(cutoffHz: Double): Double =
            1.0 - exp(-2.0 * PI * cutoffHz / SAMPLE_RATE)

        private fun waveValue(wave: Wave, phase: Double, duty: Double): Double {
            val cycle = phase % (2.0 * PI)
            return when (wave) {
                Wave.SINE -> sin(phase)
                Wave.SQUARE -> if (cycle < duty * 2.0 * PI) 1.0 else -1.0
                Wave.SAW -> cycle / PI - 1.0
                Wave.TRIANGLE -> 2.0 / PI * kotlin.math.asin(sin(cycle))
            }
        }
    }
}
