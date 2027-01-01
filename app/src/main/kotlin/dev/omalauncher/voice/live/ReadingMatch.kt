package dev.omalauncher.voice.live

internal object ReadingMatch {
    private enum class NumKind { Digits, Cardinal, Ordinal }

    private sealed interface Token {
        data class Word(val value: String) : Token
        data class Number(val value: Long, val kind: NumKind) : Token
        data class RawDigits(val value: String) : Token
        data class Decimal(val whole: String, val fraction: String) : Token
        data class CalendarDate(val day: Int, val month: Int, val year: Int?) : Token
        data class Sign(val positive: Boolean) : Token
        data class Currency(val code: String) : Token
        data class Unit(val code: String) : Token
        data class Symbol(val value: String) : Token
        data object Break : Token
    }

    private enum class Slot(val rank: Int = -1) {
        Zero,
        Unit(0),
        Teen(1),
        Ten(2),
        Hundred(3),
        Scale,
    }

    private data class WordNum(val value: Long, val slot: Slot, val ordinal: Boolean, val compoundScale: Boolean = false)

    fun matches(expected: String, actual: String): Boolean {
        val a = parse(expected)
        val b = parse(actual)
        if (a.isEmpty() || a.size != b.size) return false
        for (i in a.indices) {
            if (!same(a[i], b[i])) return false
        }
        return true
    }

    private fun same(a: Token, b: Token): Boolean = when {
        a is Token.Number && b is Token.Number ->
            a.value == b.value && (a.kind == b.kind || a.kind == NumKind.Digits || b.kind == NumKind.Digits)
        else -> a == b
    }

    private fun parse(raw: String): List<Token> {
        val lexed = lex(raw)
        val numbered = mergeRussianNumbers(lexed)
        val signed = bindSpokenSigns(numbered)
        return groupDates(signed)
    }

    private fun lex(raw: String): List<Token> {
        val text = raw.lowercase().replace('ё', 'е')
        val out = mutableListOf<Token>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c.isWhitespace() -> i++
                c in "-−–‑" -> {
                    val prev = if (i > 0) text[i - 1] else ' '
                    val next = if (i + 1 < text.length) text[i + 1] else ' '
                    val afterSpace = nextNonSpace(text, i + 1)
                    when {
                        afterSpace.isDigit() && isSignPrefix(prev) -> out += Token.Sign(false)
                        prev.isDigit() && afterSpace.isDigit() -> out += Token.Symbol("-")
                        c == '−' -> out += Token.Symbol("-")
                        prev.isLetter() && next.isLetter() -> Unit
                        else -> out += Token.Break
                    }
                    i++
                }
                c == '+' -> {
                    val prev = if (i > 0) text[i - 1] else ' '
                    val afterSpace = nextNonSpace(text, i + 1)
                    if (afterSpace.isDigit() && isSignPrefix(prev)) out += Token.Sign(true)
                    else out += Token.Symbol("+")
                    i++
                }
                c == '₽' -> { out += Token.Currency("RUB"); i++ }
                c == '$' -> { out += Token.Currency("USD"); i++ }
                c == '€' -> { out += Token.Currency("EUR"); i++ }
                c.category == CharCategory.CURRENCY_SYMBOL -> { out += Token.Currency(c.toString()); i++ }
                c == '%' -> { out += Token.Unit("%"); i++ }
                c == '°' -> { out += Token.Symbol("°"); i++ }
                c == '℃' -> { out += Token.Symbol("°"); out += Token.Word("c"); i++ }
                c == '℉' -> { out += Token.Symbol("°"); out += Token.Word("f"); i++ }
                c == '№' -> { out += Token.Symbol("№"); i++ }
                c == '!' && i + 1 < text.length && text[i + 1] == '=' -> { out += Token.Symbol("!="); i += 2 }
                c == '/' -> {
                    if (prevNonSpace(text, i - 1).isDigit() && nextNonSpace(text, i + 1).isDigit()) out += Token.Symbol("/")
                    else out += Token.Break
                    i++
                }
                c == ':' -> {
                    val prev = if (i > 0) text[i - 1] else ' '
                    val next = if (i + 1 < text.length) text[i + 1] else ' '
                    if (prev.isDigit() && next.isDigit()) out += Token.Symbol(":")
                    else out += Token.Break
                    i++
                }
                c.isDigit() -> {
                    val end = scanDigits(text, i)
                    val prevDot = out.lastOrNull() == Token.Symbol(".")
                    val dateEnd = if (prevDot) -1 else tryDottedDate(text, i, end, out)
                    if (dateEnd > 0) {
                        i = dateEnd
                    } else if (!prevDot && end < text.length && text[end] in ".," && end + 1 < text.length && text[end + 1].isDigit()) {
                        val fracEnd = scanDigits(text, end + 1)
                        if (fracEnd < text.length && text[fracEnd] in ".," && fracEnd + 1 < text.length && text[fracEnd + 1].isDigit()) {
                            emitDigits(text.substring(i, end), out)
                            out += Token.Symbol(text[end].toString())
                            i = end + 1
                        } else {
                            out += Token.Decimal(text.substring(i, end), text.substring(end + 1, fracEnd))
                            i = fracEnd
                        }
                    } else if (prevDot && end < text.length && text[end] == '.' && end + 1 < text.length && text[end + 1].isDigit()) {
                        emitDigits(text.substring(i, end), out)
                        out += Token.Symbol(".")
                        i = end + 1
                    } else {
                        val digits = text.substring(i, end)
                        val ordEnd = tryOrdinalSuffix(text, digits, end, out)
                        if (ordEnd > 0) {
                            i = ordEnd
                        } else {
                            emitDigits(digits, out)
                            i = end
                        }
                    }
                }
                c.isLetter() -> {
                    val start = i
                    while (i < text.length && text[i].isLetter()) i++
                    val word = text.substring(start, i)
                    out += when (word) {
                        in rubWords -> Token.Currency("RUB")
                        in usdWords -> Token.Currency("USD")
                        in eurWords -> Token.Currency("EUR")
                        in percentWords -> Token.Unit("%")
                        else -> Token.Word(word)
                    }
                }
                c in ".,;!?…()[]{}\"'«»„“”‘’—―•" -> {
                    out += Token.Break
                    i++
                }
                isSignificantSymbol(c) -> {
                    out += Token.Symbol(c.toString())
                    i++
                }
                else -> i++
            }
        }
        return out
    }

    private fun Char.isHorizontalSpace(): Boolean =
        isWhitespace() && this != '\n' && this != '\r' && this != '\u2028' && this != '\u2029'

    private fun nextNonSpace(text: String, from: Int): Char {
        var j = from
        while (j < text.length && text[j].isHorizontalSpace()) j++
        return if (j < text.length) text[j] else ' '
    }

    private fun prevNonSpace(text: String, before: Int): Char {
        var j = before
        while (j >= 0 && text[j].isHorizontalSpace()) j--
        return if (j >= 0) text[j] else ' '
    }

    private fun isSignPrefix(prev: Char) = prev.isWhitespace() || prev in "([{\"«„,:;—=<>≤≥≠≈~±×*÷/"

    private fun isSignificantSymbol(c: Char): Boolean = when {
        c.category == CharCategory.OTHER_NUMBER -> true
        c.category == CharCategory.LETTER_NUMBER -> true
        c.category == CharCategory.MATH_SYMBOL -> true
        c in "^‰‱′″‴§#@&*\\·⌀" -> true
        c in '\u2100'..'\u214F' -> true
        c in '\u3300'..'\u33FF' -> true
        else -> false
    }

    private fun scanDigits(text: String, start: Int): Int {
        var i = start
        while (i < text.length && text[i].isDigit()) i++
        return i
    }

    private fun tryDottedDate(text: String, start: Int, firstEnd: Int, out: MutableList<Token>): Int {
        val dayLen = firstEnd - start
        if (dayLen !in 1..2 || firstEnd >= text.length || text[firstEnd] != '.') return -1
        val monthStart = firstEnd + 1
        if (monthStart >= text.length || !text[monthStart].isDigit()) return -1
        val monthEnd = scanDigits(text, monthStart)
        val monthLen = monthEnd - monthStart
        if (monthLen !in 1..2 || monthEnd >= text.length || text[monthEnd] != '.') return -1
        val yearStart = monthEnd + 1
        if (yearStart >= text.length || !text[yearStart].isDigit()) return -1
        val yearEnd = scanDigits(text, yearStart)
        if (yearEnd - yearStart != 4) return -1
        if (yearEnd < text.length && text[yearEnd] == '.' && yearEnd + 1 < text.length && text[yearEnd + 1].isDigit()) return -1
        val day = text.substring(start, firstEnd).toInt()
        val month = text.substring(monthStart, monthEnd).toInt()
        val year = text.substring(yearStart, yearEnd).toInt()
        if (month !in 1..12 || year !in 1000..2999 || day !in 1..maxDay(month, year)) return -1
        out += Token.CalendarDate(day, month, year)
        return yearEnd
    }

    private fun tryOrdinalSuffix(text: String, digits: String, end: Int, out: MutableList<Token>): Int {
        if (digits.length > 9 || digits.length > 1 && digits[0] == '0') return -1
        if (end + 1 >= text.length || text[end] !in "-–‑" || !text[end + 1].isLetter()) return -1
        var sEnd = end + 1
        while (sEnd < text.length && text[sEnd].isLetter()) sEnd++
        val suffix = text.substring(end + 1, sEnd)
        if (suffix !in ordinalSuffixes) return -1
        out += Token.Number(digits.toLong(), NumKind.Ordinal)
        return sEnd
    }

    private fun emitDigits(digits: String, out: MutableList<Token>) {
        if (digits.length > 9 || digits.length > 1 && digits[0] == '0') {
            out += Token.RawDigits(digits)
        } else {
            out += Token.Number(digits.toLong(), NumKind.Digits)
        }
    }

    private fun mergeRussianNumbers(tokens: List<Token>): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            if (token is Token.Word) {
                val parsed = parseRussianNumber(tokens, i)
                if (parsed != null) {
                    out += parsed.first
                    i = parsed.second
                    continue
                }
            }
            out += token
            i++
        }
        return out
    }

    private fun parseRussianNumber(tokens: List<Token>, start: Int): Pair<Token.Number, Int>? {
        val firstWord = (tokens[start] as? Token.Word)?.value ?: return null
        val firstNum = numberWords[firstWord] ?: return null
        if (firstNum.slot == Slot.Zero) {
            val kind = if (firstNum.ordinal) NumKind.Ordinal else NumKind.Cardinal
            return Token.Number(0L, kind) to (start + 1)
        }
        var total = 0L
        var group = 0L
        var maxScale = Long.MAX_VALUE
        var minSlotInGroup = 4
        var ordinal = false
        var pos = start
        var consumed = 0
        while (pos < tokens.size) {
            val word = (tokens[pos] as? Token.Word)?.value ?: break
            val info = numberWords[word] ?: break
            if (info.slot == Slot.Zero) break
            if (info.slot == Slot.Scale) {
                if (info.compoundScale) {
                    if (group != 0L || info.value >= maxScale) break
                    total += info.value
                    maxScale = info.value
                    ordinal = true
                    pos++
                    consumed++
                    break
                }
                if (info.value >= maxScale) break
                val mult = if (group == 0L) 1L else group
                total += mult * info.value
                group = 0L
                maxScale = info.value
                minSlotInGroup = 4
                pos++
                consumed++
                if (info.ordinal) {
                    ordinal = true
                    break
                }
            } else {
                val rank = info.slot.rank
                if (rank < 0 || rank >= minSlotInGroup) break
                if (info.slot == Slot.Unit && minSlotInGroup == 1) break
                group += info.value
                minSlotInGroup = if (info.slot == Slot.Teen) 0 else rank
                pos++
                consumed++
                if (info.ordinal) {
                    ordinal = true
                    break
                }
            }
        }
        if (consumed == 0) return null
        val value = total + group
        if (value > 999_999_999L) return null
        return Token.Number(value, if (ordinal) NumKind.Ordinal else NumKind.Cardinal) to pos
    }

    private fun bindSpokenSigns(tokens: List<Token>): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            val next = tokens.getOrNull(i + 1)
            val nextIsNumber = next is Token.Number || next is Token.Decimal || next is Token.RawDigits
            val prev = tokens.getOrNull(i - 1)
            val prevIsNumber = prev is Token.Number || prev is Token.Decimal || prev is Token.RawDigits
            if (nextIsNumber && token is Token.Word && (token.value == "минус" || token.value == "плюс")) {
                out += Token.Sign(token.value == "плюс")
            } else if (nextIsNumber && !prevIsNumber && token is Token.Symbol && (token.value == "-" || token.value == "+")) {
                out += Token.Sign(token.value == "+")
            } else {
                out += token
            }
            i++
        }
        return out
    }

    private fun groupDates(tokens: List<Token>): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            if (token is Token.Break) {
                i++
                continue
            }
            if (token is Token.CalendarDate) {
                out += token
                i++
                val next = tokens.getOrNull(i)
                if (token.year != null && next is Token.Word && next.value in yearMarkers) i++
                continue
            }
            if (token is Token.Number && token.value in 1L..31L) {
                val monthToken = tokens.getOrNull(i + 1) as? Token.Word
                val month = monthToken?.let { monthsGenitive[it.value] }
                if (month != null && token.value <= maxDay(month, null)) {
                    var nextIndex = i + 2
                    var year: Int? = null
                    val yearToken = tokens.getOrNull(nextIndex)
                    if (yearToken is Token.Number && yearToken.value in 1000L..2999L) {
                        val y = yearToken.value.toInt()
                        if (token.value <= maxDay(month, y)) {
                            year = y
                            nextIndex++
                            val marker = tokens.getOrNull(nextIndex)
                            if (marker is Token.Word && marker.value in yearMarkers) nextIndex++
                        }
                    }
                    out += Token.CalendarDate(token.value.toInt(), month, year)
                    i = nextIndex
                    continue
                }
            }
            out += token
            i++
        }
        return out
    }

    private fun maxDay(month: Int, year: Int?): Int = when (month) {
        2 -> if (year == null || year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    private val rubWords = setOf(
        "руб", "рубль", "рубля", "рублей", "рубле", "рублю", "рублем", "рублях", "рублям", "рублями",
    )
    private val usdWords = setOf(
        "доллар", "доллара", "долларов", "долларе", "доллару", "долларом", "долларах", "долларам", "долларами",
    )
    private val eurWords = setOf("евро")
    private val percentWords = setOf(
        "процент", "процента", "процентов", "проценте", "проценту", "процентом", "процентах", "процентам", "процентами",
    )
    private val yearMarkers = setOf("год", "года", "году", "г")
    private val ordinalSuffixes = setOf(
        "й", "я", "е", "ю", "м", "го", "му", "ой", "ый", "ий", "ая", "ое", "ые", "ых", "ым", "ей", "ем",
        "ую", "ье", "ья", "ьи", "ьего", "ьей", "ьему", "ьим", "ьем", "ью", "ьих", "ьими", "его", "ему", "им", "их", "ими",
    )
    private val monthsGenitive = mapOf(
        "января" to 1, "февраля" to 2, "марта" to 3, "апреля" to 4, "мая" to 5, "июня" to 6,
        "июля" to 7, "августа" to 8, "сентября" to 9, "октября" to 10, "ноября" to 11, "декабря" to 12,
    )

    private val hardAdj = listOf("ый", "ая", "ое", "ые", "ого", "ой", "ому", "ым", "ом", "ую", "ых", "ыми")
    private val stressedAdj = listOf("ой", "ая", "ое", "ые", "ого", "ому", "ым", "ом", "ую", "ых", "ыми")

    private val numberWords: Map<String, WordNum> = buildMap {
        fun addCardinal(value: Long, slot: Slot, vararg forms: String) {
            for (f in forms) put(f, WordNum(value, slot, ordinal = false))
        }
        fun addOrdinal(value: Long, slot: Slot, stem: String, endings: List<String>, compoundScale: Boolean = false) {
            for (e in endings) put(stem + e, WordNum(value, slot, ordinal = true, compoundScale = compoundScale))
        }
        fun addOrdinalForms(value: Long, slot: Slot, vararg forms: String) {
            for (f in forms) put(f, WordNum(value, slot, ordinal = true))
        }

        addCardinal(0, Slot.Zero, "ноль", "нуль", "нуля", "нулю", "нулем", "нуле", "ноля", "нолю", "нолем", "ноле")
        addOrdinal(0, Slot.Zero, "нулев", stressedAdj)

        addCardinal(1, Slot.Unit, "один", "одна", "одно", "одного", "одной", "одному", "одним", "одном", "одну")
        addCardinal(2, Slot.Unit, "два", "две", "двух", "двум", "двумя")
        addCardinal(3, Slot.Unit, "три", "трех", "трем", "тремя")
        addCardinal(4, Slot.Unit, "четыре", "четырех", "четырем", "четырьмя")
        addCardinal(5, Slot.Unit, "пять", "пяти", "пятью")
        addCardinal(6, Slot.Unit, "шесть", "шести", "шестью")
        addCardinal(7, Slot.Unit, "семь", "семи", "семью")
        addCardinal(8, Slot.Unit, "восемь", "восьми", "восемью", "восьмью")
        addCardinal(9, Slot.Unit, "девять", "девяти", "девятью")

        addOrdinal(1, Slot.Unit, "перв", hardAdj)
        addOrdinal(2, Slot.Unit, "втор", stressedAdj)
        addOrdinalForms(
            3, Slot.Unit,
            "третий", "третья", "третье", "третьи", "третьего", "третьей",
            "третьему", "третьим", "третьем", "третью", "третьих", "третьими",
        )
        addOrdinal(4, Slot.Unit, "четверт", hardAdj)
        addOrdinal(5, Slot.Unit, "пят", hardAdj)
        addOrdinal(6, Slot.Unit, "шест", stressedAdj)
        addOrdinal(7, Slot.Unit, "седьм", stressedAdj)
        addOrdinal(8, Slot.Unit, "восьм", stressedAdj)
        addOrdinal(9, Slot.Unit, "девят", hardAdj)

        addCardinal(10, Slot.Teen, "десять", "десяти", "десятью")
        addCardinal(11, Slot.Teen, "одиннадцать", "одиннадцати", "одиннадцатью")
        addCardinal(12, Slot.Teen, "двенадцать", "двенадцати", "двенадцатью")
        addCardinal(13, Slot.Teen, "тринадцать", "тринадцати", "тринадцатью")
        addCardinal(14, Slot.Teen, "четырнадцать", "четырнадцати", "четырнадцатью")
        addCardinal(15, Slot.Teen, "пятнадцать", "пятнадцати", "пятнадцатью")
        addCardinal(16, Slot.Teen, "шестнадцать", "шестнадцати", "шестнадцатью")
        addCardinal(17, Slot.Teen, "семнадцать", "семнадцати", "семнадцатью")
        addCardinal(18, Slot.Teen, "восемнадцать", "восемнадцати", "восемнадцатью")
        addCardinal(19, Slot.Teen, "девятнадцать", "девятнадцати", "девятнадцатью")

        addOrdinal(10, Slot.Teen, "десят", hardAdj)
        addOrdinal(11, Slot.Teen, "одиннадцат", hardAdj)
        addOrdinal(12, Slot.Teen, "двенадцат", hardAdj)
        addOrdinal(13, Slot.Teen, "тринадцат", hardAdj)
        addOrdinal(14, Slot.Teen, "четырнадцат", hardAdj)
        addOrdinal(15, Slot.Teen, "пятнадцат", hardAdj)
        addOrdinal(16, Slot.Teen, "шестнадцат", hardAdj)
        addOrdinal(17, Slot.Teen, "семнадцат", hardAdj)
        addOrdinal(18, Slot.Teen, "восемнадцат", hardAdj)
        addOrdinal(19, Slot.Teen, "девятнадцат", hardAdj)

        addCardinal(20, Slot.Ten, "двадцать", "двадцати", "двадцатью")
        addCardinal(30, Slot.Ten, "тридцать", "тридцати", "тридцатью")
        addCardinal(40, Slot.Ten, "сорок", "сорока")
        addCardinal(50, Slot.Ten, "пятьдесят", "пятидесяти", "пятьюдесятью")
        addCardinal(60, Slot.Ten, "шестьдесят", "шестидесяти", "шестьюдесятью")
        addCardinal(70, Slot.Ten, "семьдесят", "семидесяти", "семьюдесятью")
        addCardinal(80, Slot.Ten, "восемьдесят", "восьмидесяти", "восемьюдесятью", "восьмьюдесятью")
        addCardinal(90, Slot.Ten, "девяносто", "девяноста")

        addOrdinal(20, Slot.Ten, "двадцат", hardAdj)
        addOrdinal(30, Slot.Ten, "тридцат", hardAdj)
        addOrdinal(40, Slot.Ten, "сороков", stressedAdj)
        addOrdinal(50, Slot.Ten, "пятидесят", hardAdj)
        addOrdinal(60, Slot.Ten, "шестидесят", hardAdj)
        addOrdinal(70, Slot.Ten, "семидесят", hardAdj)
        addOrdinal(80, Slot.Ten, "восьмидесят", hardAdj)
        addOrdinal(90, Slot.Ten, "девяност", hardAdj)

        addCardinal(100, Slot.Hundred, "сто", "ста")
        addCardinal(200, Slot.Hundred, "двести", "двухсот", "двумстам", "двумястами", "двухстах")
        addCardinal(300, Slot.Hundred, "триста", "трехсот", "тремстам", "тремястами", "трехстах")
        addCardinal(400, Slot.Hundred, "четыреста", "четырехсот", "четыремстам", "четырьмястами", "четырехстах")
        addCardinal(500, Slot.Hundred, "пятьсот", "пятисот", "пятистам", "пятьюстами", "пятистах")
        addCardinal(600, Slot.Hundred, "шестьсот", "шестисот", "шестистам", "шестьюстами", "шестистах")
        addCardinal(700, Slot.Hundred, "семьсот", "семисот", "семистам", "семьюстами", "семистах")
        addCardinal(800, Slot.Hundred, "восемьсот", "восьмисот", "восьмистам", "восемьюстами", "восьмистах")
        addCardinal(900, Slot.Hundred, "девятьсот", "девятисот", "девятистам", "девятьюстами", "девятистах")

        addOrdinal(100, Slot.Hundred, "сот", hardAdj)
        addOrdinal(200, Slot.Hundred, "двухсот", hardAdj)
        addOrdinal(300, Slot.Hundred, "трехсот", hardAdj)
        addOrdinal(400, Slot.Hundred, "четырехсот", hardAdj)
        addOrdinal(500, Slot.Hundred, "пятисот", hardAdj)
        addOrdinal(600, Slot.Hundred, "шестисот", hardAdj)
        addOrdinal(700, Slot.Hundred, "семисот", hardAdj)
        addOrdinal(800, Slot.Hundred, "восьмисот", hardAdj)
        addOrdinal(900, Slot.Hundred, "девятисот", hardAdj)

        addCardinal(
            1_000, Slot.Scale,
            "тысяча", "тысячи", "тысяче", "тысячу", "тысячей", "тысячею", "тысяч", "тысячам", "тысячами", "тысячах",
        )
        addOrdinal(1_000, Slot.Scale, "тысячн", hardAdj)
        addOrdinal(2_000, Slot.Scale, "двухтысячн", hardAdj, compoundScale = true)
        addOrdinal(3_000, Slot.Scale, "трехтысячн", hardAdj, compoundScale = true)

        addCardinal(
            1_000_000, Slot.Scale,
            "миллион", "миллиона", "миллиону", "миллионом", "миллионе",
            "миллионы", "миллионов", "миллионам", "миллионами", "миллионах",
        )
        addOrdinal(1_000_000, Slot.Scale, "миллионн", hardAdj)
    }
}
