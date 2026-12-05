package com.example.emptykeyboard

/**
 * Перевод единиц: «5 км в мили», «70 кг в фунты», «20 c в f».
 *
 * Таблица единиц зашита в приложение: перевод считается на устройстве, сети
 * здесь нет и не нужно. Величины разные — длина, масса, температура, объём,
 * площадь, скорость и время, — и перевод бывает только внутри одной
 * величины: килограммы в метры не переводятся.
 *
 * Единица узнаётся по слову целиком («километр», «км») или по его началу с
 * русским окончанием («километров», «километра»). Одной букве соответствуют
 * несколько единиц: «c» — это и градус Цельсия, и секунда, поэтому выбор
 * делается по величине, в которую переводим: «20 c в f» — это температура,
 * а «20 c в мин» — время.
 *
 * Файл не зависит от Android: его считают юнит-тесты на JVM.
 */
internal object UnitConverter {

    /** Величина: перевод только внутри одной величины. */
    private enum class Kind { LENGTH, MASS, TEMPERATURE, VOLUME, AREA, SPEED, TIME }

    /** Единица измерения: как перевести в базовую величину и обратно. */
    private class Unit(
        val kind: Kind,
        /** Как единица называется в результате. */
        val name: String,
        /** Что распознаём: слово целиком или его часть. */
        val aliases: List<String>,
        /** Перевод в базовую величину. */
        val toBase: (Double) -> Double,
        /** Перевод из базовой величины. */
        val fromBase: (Double) -> Double
    )

    /**
     * Найденный перевод: что на что и сколько получилось.
     */
    internal data class Match(
        /** Начало фрагмента в тексте. */
        val start: Int,
        /** Длина фрагмента в символах. */
        val length: Int,
        /** Исходная единица. */
        val source: String,
        /** Куда переводили. */
        val target: String,
        /** Исходное значение. */
        val value: Double,
        /** Что получилось. */
        val converted: Double
    )

    /**
     * Перевод единиц: число, единица, слово «в» (или «to», «in») и единица.
     *
     * Слово «в» должно стоять отдельным словом: иначе «5 км вперёд» приняли
     * бы за перевод в «перёд».
     */
    private val PATTERN = Regex(
        """(-?\d+(?:[.,]\d+)?)\s*([^\s.,]{1,24})\s+(?:во|в|to|into|in|->|→)\s+([^\s.,]{1,24})""",
        RegexOption.IGNORE_CASE
    )

    /** Русские окончания, после которых слово означает ту же единицу. */
    private val ENDINGS = listOf(
        "а", "ов", "у", "е", "ы", "ей", "и", "ами", "ах", "ям", "ях", "ью", "ей"
    )

    /** Единицы: от базовой величины к большей. */
    private val units: List<Unit> = listOf(
        // --- длина (базовая — метр) ------------------------------------------
        scaled(Kind.LENGTH, "м", 1.0, listOf(
            "м", "метр", "метра", "метров", "метрах", "m", "meter", "meters",
            "metre", "metres"
        )),
        scaled(Kind.LENGTH, "км", 1000.0, listOf(
            "км", "километр", "километра", "километров", "километрах", "km",
            "kilometer", "kilometers", "kilometre", "kilometres"
        )),
        scaled(Kind.LENGTH, "см", 0.01, listOf(
            "см", "сантиметр", "сантиметра", "сантиметров", "cm",
            "centimeter", "centimeters", "centimetre", "centimetres"
        )),
        scaled(Kind.LENGTH, "мм", 0.001, listOf(
            "мм", "миллиметр", "миллиметра", "миллиметров", "mm",
            "millimeter", "millimeters", "millimetre", "millimetres"
        )),
        scaled(Kind.LENGTH, "миля", 1609.344, listOf(
            "миля", "мили", "миль", "милю", "mile", "miles"
        )),
        scaled(Kind.LENGTH, "фут", 0.3048, listOf(
            "фут", "фута", "футов", "foot", "feet", "ft"
        )),
        scaled(Kind.LENGTH, "дюйм", 0.0254, listOf(
            "дюйм", "дюйма", "дюймов", "inch", "inches", "in", "\""
        )),
        scaled(Kind.LENGTH, "ярд", 0.9144, listOf(
            "ярд", "ярда", "ярдов", "yard", "yards", "yd"
        )),

        // --- масса (базовая — килограмм) -------------------------------------
        scaled(Kind.MASS, "кг", 1.0, listOf(
            "кг", "килограмм", "килограмма", "килограммов", "kg",
            "kilogram", "kilograms"
        )),
        scaled(Kind.MASS, "г", 0.001, listOf(
            "г", "грамм", "грамма", "граммов", "g", "gram", "grams"
        )),
        scaled(Kind.MASS, "мг", 0.000001, listOf(
            "мг", "миллиграмм", "миллиграмма", "mg", "milligram", "milligrams"
        )),
        scaled(Kind.MASS, "т", 1000.0, listOf(
            "т", "тонна", "тонны", "тонн", "тонну", "тн", "t", "ton", "tons",
            "tonne", "tonnes"
        )),
        scaled(Kind.MASS, "фунт", 0.45359237, listOf(
            "фунт", "фунта", "фунтов", "фунты", "фунту", "lb", "lbs",
            "pound", "pounds"
        )),
        scaled(Kind.MASS, "унция", 0.028349523125, listOf(
            "унция", "унции", "унций", "унцию", "oz", "ounce", "ounces"
        )),

        // --- температура ------------------------------------------------------
        Unit(
            Kind.TEMPERATURE, "°C",
            listOf("c", "с", "цельсий", "цельсия", "градус цельсия", "celsius"),
            { value -> value + 273.15 },
            { value -> value - 273.15 }
        ),
        Unit(
            Kind.TEMPERATURE, "°F",
            listOf("f", "ф", "фаренгейт", "фаренгейта", "градус фаренгейта", "fahrenheit"),
            { value -> (value - 32.0) * 5.0 / 9.0 + 273.15 },
            { value -> (value - 273.15) * 9.0 / 5.0 + 32.0 }
        ),
        Unit(
            Kind.TEMPERATURE, "K",
            listOf("k", "кельвин", "кельвина", "кельвинов", "kelvin"),
            { value -> value },
            { value -> value }
        ),

        // --- объём (базовый — литр) -------------------------------------------
        scaled(Kind.VOLUME, "л", 1.0, listOf(
            "л", "литр", "литра", "литров", "l", "liter", "liters", "litre", "litres"
        )),
        scaled(Kind.VOLUME, "мл", 0.001, listOf(
            "мл", "миллилитр", "миллилитра", "ml", "milliliter", "milliliters"
        )),
        scaled(Kind.VOLUME, "галлон", 3.785411784, listOf(
            "галлон", "галлона", "галлонов", "gal", "gallon", "gallons"
        )),
        scaled(Kind.VOLUME, "пинта", 0.473176, listOf(
            "пинта", "пинты", "пинт", "pt", "pint", "pints"
        )),

        // --- площадь (базовая — квадратный метр) ------------------------------
        scaled(Kind.AREA, "м²", 1.0, listOf(
            "м2", "м²", "квадратный метр", "square meter", "square meters"
        )),
        scaled(Kind.AREA, "км²", 1000000.0, listOf(
            "км2", "км²", "квадратный километр", "square kilometer", "square kilometers"
        )),
        scaled(Kind.AREA, "гектар", 10000.0, listOf(
            "га", "гектар", "гектара", "гектаров", "ha", "hectare", "hectares"
        )),
        scaled(Kind.AREA, "акр", 4046.8564224, listOf(
            "акр", "акра", "акров", "acre", "acres"
        )),

        // --- скорость (базовая — метр в секунду) ------------------------------
        scaled(Kind.SPEED, "м/с", 1.0, listOf(
            "м/с", "м/сек", "m/s", "meter per second", "meters per second"
        )),
        scaled(Kind.SPEED, "км/ч", 1000.0 / 3600.0, listOf(
            "км/ч", "км/час", "km/h", "kph"
        )),
        scaled(Kind.SPEED, "миль/ч", 1609.344 / 3600.0, listOf(
            "миль/ч", "mph"
        )),
        scaled(Kind.SPEED, "узел", 1852.0 / 3600.0, listOf(
            "узел", "узла", "kn", "knot", "knots"
        )),

        // --- время (базовая — секунда) ----------------------------------------
        scaled(Kind.TIME, "с", 1.0, listOf(
            "с", "сек", "секунда", "секунды", "секунд", "s", "sec", "secs",
            "second", "seconds"
        )),
        scaled(Kind.TIME, "мин", 60.0, listOf(
            "мин", "минута", "минуты", "минут", "минуту", "min", "minute", "minutes"
        )),
        scaled(Kind.TIME, "ч", 3600.0, listOf(
            "ч", "час", "часа", "часов", "h", "hr", "hour", "hours"
        )),
        scaled(Kind.TIME, "день", 86400.0, listOf(
            "день", "дня", "дней", "сутки", "суток", "day", "days"
        ))
    )

    /** Единица с множителем: перевод в базовую величину — умножение. */
    private fun scaled(
        kind: Kind,
        name: String,
        factor: Double,
        aliases: List<String>
    ): Unit = Unit(kind, name, aliases, { value -> value * factor }, { value -> value / factor })

    /**
     * Ищет перевод единиц в конце текста.
     *
     * Перевод должен кончаться там же, где кончается текст: иначе это не то,
     * что пользователь набирает сейчас. Слева может быть любой текст:
     * «цена 5 км в мили» — перевод «5 км в мили».
     */
    fun find(text: String): Match? {
        if (text.isBlank()) return null
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return null
        val match = PATTERN.findAll(trimmed)
            .lastOrNull { it.range.last == trimmed.length - 1 } ?: return null
        val start = match.range.first
        // Начало фрагмента — граница слова: «цена5 км» переводом не считается.
        if (start > 0 && trimmed[start - 1].isLetterOrDigit()) return null
        val value = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val sources = lookup(match.groupValues[2])
        if (sources.isEmpty()) return null
        val targets = lookup(match.groupValues[3])
        if (targets.isEmpty()) return null
        // Перевод возможен только внутри одной величины. Одной букве могут
        // соответствовать несколько единиц («c» — это и градус, и секунда),
        // поэтому ищем пару одной величины: «20 c в f» — температура,
        // а «20 мин в с» — время.
        var source: Unit? = null
        var target: Unit? = null
        for (candidateSource in sources) {
            for (candidateTarget in targets) {
                if (candidateSource.kind != candidateTarget.kind) continue
                source = candidateSource
                target = candidateTarget
                break
            }
            if (source != null) break
        }
        val from = source ?: return null
        val to = target ?: return null
        val converted = to.fromBase(from.toBase(value))
        if (converted.isNaN() || converted.isInfinite()) return null
        return Match(
            start = start,
            length = trimmed.length - start,
            source = from.name,
            target = to.name,
            value = value,
            converted = converted
        )
    }

    /**
     * Единицы по набранному слову.
     *
     * Сначала точное совпадение, потом — слово с русским окончанием:
     * «километров» — это «километр».
     */
    private fun lookup(word: String): List<Unit> {
        val key = normalize(word)
        if (key.isEmpty()) return emptyList()
        val exact = units.filter { unit -> unit.aliases.any { alias -> alias == key } }
        if (exact.isNotEmpty()) return exact
        return units.filter { unit ->
            unit.aliases.any { alias ->
                alias.length >= 4 && key.length > alias.length &&
                    key.startsWith(alias) && ENDINGS.contains(key.substring(alias.length))
            }
        }
    }

    /** Приводит слово к виду, по которому ищутся единицы. */
    private fun normalize(word: String): String = word
        .lowercase()
        .replace('°', ' ')
        .trim()
        .trimEnd('.', ',', ':', ';')
        .trim()
}
