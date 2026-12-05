package com.example.emptykeyboard

/**
 * Вид звука нажатия. У каждого набора свои звуки для букв, пробела,
 * Backspace и Enter.
 */
internal enum class KeySoundKind { LETTER, SPACE, BACKSPACE, ENTER }

/** Ключи настроек звуков нажатия. */
internal object KeySoundPrefs {
    /** Выбранный набор звуков. */
    const val SET = "sound_set"

    /** Громкость звуков нажатий, 0–100. */
    const val VOLUME = "sound_volume"

    /** Звук только для букв: пробел, Backspace и Enter не звучат. */
    const val LETTERS_ONLY = "sound_letters_only"

    const val DEFAULT_SET = "soft"
    const val DEFAULT_VOLUME = 70
}

/** Один набор звуков: идентификатор и название для экрана «Звуки». */
internal data class KeySoundSet(val id: String, val title: String)

/**
 * Каталог наборов звуков нажатия. Все наборы синтезируются кодом
 * (см. [KeySoundSynth]) и работают без сети и без готовых файлов в APK.
 */
internal object KeySoundSets {

    /** Идентификатор набора «свой звук из файла». */
    const val CUSTOM_ID = "custom"

    val ALL = listOf(
        KeySoundSet("soft", "Мягкий клик"),
        KeySoundSet("blue", "Синяя механика"),
        KeySoundSet("red", "Красная механика"),
        KeySoundSet("brown", "Коричневая механика"),
        KeySoundSet("typewriter", "Пишущая машинка"),
        KeySoundSet("drop", "Капля"),
        KeySoundSet("bubble", "Пузырь"),
        KeySoundSet("wood", "Дерево"),
        KeySoundSet("glass", "Стекло"),
        KeySoundSet("bell", "Колокольчик"),
        KeySoundSet("mouse", "Мышь"),
        KeySoundSet("bit8", "8-бит"),
        KeySoundSet("laser", "Лазер"),
        KeySoundSet("drum", "Барабан"),
        KeySoundSet("bongo", "Бонго"),
        KeySoundSet("piano", "Пианино"),
        KeySoundSet("guitar", "Гитара"),
        KeySoundSet("cat", "Кошка"),
        KeySoundSet("ping", "Пинг"),
        KeySoundSet("tap", "Тихий тап"),
        KeySoundSet("vacuum", "Вакуум"),
        KeySoundSet("cosmos", "Космос"),
        KeySoundSet("snap", "Щелчок пальцев"),
        KeySoundSet("pop", "Поп"),
        KeySoundSet("woodpecker", "Дятел"),
        KeySoundSet("beep", "Ретро-бип"),
        KeySoundSet("cricket", "Сверчок")
    )

    val ALL_KINDS = listOf(
        KeySoundKind.LETTER,
        KeySoundKind.SPACE,
        KeySoundKind.BACKSPACE,
        KeySoundKind.ENTER
    )

    /** Название набора по идентификатору, для подсказок на главном экране. */
    fun titleOf(id: String): String {
        if (id == CUSTOM_ID) return "Свой звук"
        return ALL.firstOrNull { it.id == id }?.title ?: ALL.first().title
    }

    /** Существующий идентификатор набора: незнакомое значение заменяется на стандартный. */
    fun normalize(id: String?): String {
        if (id == CUSTOM_ID) return CUSTOM_ID
        return ALL.firstOrNull { it.id == id }?.id ?: KeySoundPrefs.DEFAULT_SET
    }
}

/** Вид звука для клавиши: буква, пробел, Backspace или Enter. */
internal fun keySoundKindFor(spec: KeySpec): KeySoundKind = when {
    spec.type == KeyRole.SPACE -> KeySoundKind.SPACE
    spec.type == KeyRole.ENTER -> KeySoundKind.ENTER
    spec.action == KeyActions.BACKSPACE ||
        (spec.action.isEmpty() && spec.label == "⌫") -> KeySoundKind.BACKSPACE
    else -> KeySoundKind.LETTER
}
