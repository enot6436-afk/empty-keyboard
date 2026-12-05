package com.example.emptykeyboard

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

/**
 * Разбор арифметических выражений — свой, без `eval` и без кода из строки.
 *
 * Пользователь пишет в поле «25*4», «15% от 300», «(2+3)^2» или «12,5/4»,
 * а клавиатура показывает результат первым в строке подсказок. Считает этот
 * файл: он разбирает текст на токены и считает рекурсивным спуском.
 *
 * `eval` здесь не нужен и опасен: он выполнил бы что угодно, написанное
 * пользователем. Свой разбор знает только арифметику и ничего больше.
 *
 * Правила:
 *  * `+ - * /` — обычные операции, `^` — степень (правоассоциативная);
 *  * скобки меняют порядок вычисления;
 *  * `N%` в конце выражения — процент от единицы: «50%» — это 0.5;
 *  * `N% от M` — процент от M: «15% от 300» — это 45;
 *  * `N % M` — остаток от деления, если после знака стоит число;
 *  * запятая и точка — десятичный разделитель: «12,5/4» — это 3.125.
 *
 * Файл не зависит от Android: его считают юнит-тесты на JVM.
 */
internal object ExpressionMath {

    /** Вид токена. */
    private enum class Kind {
        NUMBER, PLUS, MINUS, TIMES, DIVIDE, PERCENT, CARET,
        LPAREN, RPAREN, PERCENT_OF, WORD, BAD
    }

    /** Токен вместе с его местом в тексте. */
    private class Token(
        val kind: Kind,
        val value: Double,
        val start: Int,
        val end: Int
    )

    /**
     * Найденное выражение: с какого места в тексте оно начинается, сколько
     * символов занимает и чему равно.
     */
    internal data class Match(
        /** Начало выражения в тексте. */
        val start: Int,
        /** Длина выражения в символах. */
        val length: Int,
        /** Значение выражения. */
        val value: Double,
        /** Есть ли в выражении операция: голое число выражением не считается. */
        val hasOperator: Boolean
    )

    /** Длина текста, который разбираем: длиннее выражения не бывает. */
    private const val MAX_LENGTH = 96

    /**
     * Считает выражение целиком.
     *
     * null — если это не выражение или в нём ошибка.
     */
    fun evaluate(text: String): Double? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_LENGTH) return null
        val tokens = tokenize(trimmed)
        if (tokens.isEmpty()) return null
        val parser = Parser(tokens)
        val value = parser.expression() ?: return null
        if (!parser.atEnd()) return null
        return valid(value)
    }

    /**
     * Ищет выражение в конце текста.
     *
     * Выражение должно кончаться там же, где кончается текст: иначе это не
     * то, что пользователь сейчас набирает. Слева от выражения может быть
     * любой текст: «цена 25*4» — выражение «25*4».
     */
    fun find(text: String): Match? {
        if (text.isBlank()) return null
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return null
        // Начало перебираем слева направо: самое длинное выражение и есть то,
        // которое пользователь набирал. Начинаться можно только с числа или
        // открытой скобки, и только вне скобок: иначе «(2+3» посчиталось бы
        // как «2+3».
        var depth = 0
        for (index in tokens.indices) {
            val token = tokens[index]
            if (depth == 0 && (token.kind == Kind.NUMBER || token.kind == Kind.LPAREN)) {
                val parser = Parser(tokens, index)
                val value = parser.expression()
                if (value != null && parser.atEnd()) {
                    val checked = valid(value)
                    if (checked != null) {
                        val end = tokens.last().end
                        return Match(
                            start = token.start,
                            length = end - token.start,
                            value = checked,
                            hasOperator = parser.sawOperator
                        )
                    }
                }
            }
            if (token.kind == Kind.LPAREN) depth++ else if (token.kind == Kind.RPAREN) depth--
        }
        return null
    }

    /**
     * Число строкой: без хвостовых нулей, с точкой как разделителем.
     *
     * Очень большие и очень малые числа записываются в научном виде: иначе
     * кнопка в строке подсказок не поместит их на экране.
     */
    fun format(value: Double, decimals: Int = 6): String {
        if (value.isNaN() || value.isInfinite()) return ""
        val magnitude = abs(value)
        if (magnitude != 0.0 &&
            (magnitude >= 1.0e12 || magnitude < 10.0.pow(-decimals))
        ) {
            return scientific(value, decimals)
        }
        var text = String.format(Locale.US, "%.${decimals}f", value)
        if (text.contains('.')) {
            text = text.trimEnd('0').trimEnd('.')
        }
        return if (text == "-0") "0" else text
    }

    /** Научный вид: «1.234e-09». */
    private fun scientific(value: Double, decimals: Int): String {
        val text = String.format(Locale.US, "%.${maxOf(decimals - 2, 1)}e", value)
        val index = text.indexOf('e')
        if (index <= 0) return text
        val mantissa = text.substring(0, index).trimEnd('0').trimEnd('.')
        return mantissa + text.substring(index)
    }

    /** Число годится, только если оно конечное. */
    private fun valid(value: Double): Double? =
        if (value.isNaN() || value.isInfinite()) null else value

    /** Разбор текста на токены. */
    private fun tokenize(text: String): List<Token> {
        val tokens = ArrayList<Token>()
        var index = 0
        while (index < text.length) {
            val c = text[index]
            when {
                c.isWhitespace() -> index++

                c.isDigit() || c == '.' || c == ',' -> {
                    val start = index
                    var digits = 0
                    var value = 0.0
                    while (index < text.length && text[index].isDigit()) {
                        value = value * 10.0 + (text[index] - '0')
                        digits++
                        index++
                    }
                    // Дробная часть: и запятая, и точка — десятичный разделитель.
                    if (index < text.length &&
                        (text[index] == '.' || text[index] == ',') &&
                        index + 1 < text.length && text[index + 1].isDigit()
                    ) {
                        index++
                        var fraction = 0.1
                        while (index < text.length && text[index].isDigit()) {
                            value += (text[index] - '0') * fraction
                            fraction /= 10.0
                            digits++
                            index++
                        }
                    }
                    if (digits == 0) {
                        // Цифр нет: это не число («.», «,»).
                        tokens.add(Token(Kind.BAD, 0.0, start, start + 1))
                        index++
                    } else {
                        tokens.add(Token(Kind.NUMBER, value, start, index))
                    }
                }

                c.isLetter() -> {
                    val start = index
                    while (index < text.length && text[index].isLetter()) index++
                    val word = text.substring(start, index).lowercase(Locale.ROOT)
                    // «от» (и «of») — слово «от»: «15% от 300».
                    val kind = if (word == "от" || word == "of") Kind.PERCENT_OF else Kind.WORD
                    tokens.add(Token(kind, 0.0, start, index))
                }

                else -> {
                    val kind = when (c) {
                        '+' -> Kind.PLUS
                        '-' -> Kind.MINUS
                        '*' -> Kind.TIMES
                        '/' -> Kind.DIVIDE
                        '%' -> Kind.PERCENT
                        '^' -> Kind.CARET
                        '(' -> Kind.LPAREN
                        ')' -> Kind.RPAREN
                        '×' -> Kind.TIMES
                        '÷' -> Kind.DIVIDE
                        else -> Kind.BAD
                    }
                    tokens.add(Token(kind, 0.0, index, index + 1))
                    index++
                }
            }
        }
        return tokens
    }

    /**
     * Считает выражение рекурсивным спуском.
     *
     * Грамматика:
     *
     * ```
     * expression    := additive
     * additive      := multiplicative (('+' | '-') multiplicative)*
     * multiplicative:= percentTerm (('*' | '/' | '%') percentTerm)*
     * percentTerm   := unary percentSuffix?
     * percentSuffix := '%' ('от' multiplicative)?
     * unary         := ('+' | '-') unary | power
     * power         := primary ('^' unary)?
     * primary       := число | '(' expression ')'
     * ```
     */
    private class Parser(
        private val tokens: List<Token>,
        private var index: Int = 0
    ) {

        /** Была ли в выражении операция: голое число выражением не считается. */
        var sawOperator = false
            private set

        fun atEnd(): Boolean = index >= tokens.size

        private fun peek(): Token? = tokens.getOrNull(index)

        private fun kind(): Kind = peek()?.kind ?: Kind.WORD

        private fun advance() {
            index++
        }

        fun expression(): Double? = additive()

        private fun additive(): Double? {
            var left = multiplicative() ?: return null
            while (true) {
                val sign = kind()
                if (sign != Kind.PLUS && sign != Kind.MINUS) break
                advance()
                sawOperator = true
                val right = multiplicative() ?: return null
                left = if (sign == Kind.PLUS) left + right else left - right
            }
            return left
        }

        private fun multiplicative(): Double? {
            var left = percentTerm() ?: return null
            while (true) {
                val op = kind()
                if (op != Kind.TIMES && op != Kind.DIVIDE && op != Kind.PERCENT) break
                advance()
                sawOperator = true
                val right = percentTerm() ?: return null
                left = when (op) {
                    Kind.TIMES -> left * right
                    Kind.DIVIDE -> if (right == 0.0) return null else left / right
                    else -> if (right == 0.0) return null else left % right
                }
            }
            return left
        }

        /**
         * Число со знаком процента.
         *
         * «15% от 300» — это 45, «50%» — это 0.5, а «50 % 2» — остаток от
         * деления. Знак процента становится остатком только тогда, когда после
         * него идёт число.
         */
        private fun percentTerm(): Double? {
            val value = unary() ?: return null
            if (kind() != Kind.PERCENT) return value
            val after = tokens.getOrNull(index + 1)
            if (after != null && after.kind == Kind.PERCENT_OF) {
                advance()
                advance()
                sawOperator = true
                val base = multiplicative() ?: return null
                return value / 100.0 * base
            }
            if (after == null || !startsOperand(after.kind)) {
                advance()
                sawOperator = true
                return value / 100.0
            }
            return value
        }

        private fun unary(): Double? {
            val sign = kind()
            if (sign == Kind.PLUS) {
                advance()
                return unary()
            }
            if (sign == Kind.MINUS) {
                advance()
                val value = unary() ?: return null
                return -value
            }
            return power()
        }

        private fun power(): Double? {
            val base = primary() ?: return null
            if (kind() != Kind.CARET) return base
            advance()
            sawOperator = true
            val exponent = unary() ?: return null
            return base.pow(exponent)
        }

        private fun primary(): Double? {
            val token = peek() ?: return null
            return when (token.kind) {
                Kind.NUMBER -> {
                    advance()
                    token.value
                }

                Kind.LPAREN -> {
                    advance()
                    val value = expression() ?: return null
                    if (kind() != Kind.RPAREN) return null
                    advance()
                    value
                }

                else -> null
            }
        }

        /** Может ли токен начинать число. */
        private fun startsOperand(kind: Kind): Boolean = when (kind) {
            Kind.NUMBER, Kind.LPAREN, Kind.PLUS, Kind.MINUS -> true
            else -> false
        }
    }
}
