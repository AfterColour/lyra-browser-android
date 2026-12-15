package io.github.aftercolour.lyra

import java.util.Locale
import kotlin.math.abs

/** The result of what was typed, such as "15*1.2+7", or null if it is not a calculation. */
fun calculate(text: String): String? {
    if (text.length > 200 || (text.none(Char::isDigit) && "pi" !in text)) return null
    val calc = Calc(text)
    val value = runCatching { calc.sum() }.getOrNull() ?: return null
    // A lone number is not a calculation.
    if (!calc.atEnd() || calc.operations == 0 || !value.isFinite()) return null
    return format(value)
}

private class Calc(private val s: String) {
    private var i = 0
    var operations = 0

    fun atEnd(): Boolean { space(); return i == s.length }
    private fun space() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun eat(any: String): Boolean {
        space()
        return (i < s.length && s[i] in any).also { if (it) i++ }
    }

    fun sum(): Double {
        var v = product()
        while (true) when {
            eat("+") -> { v += product(); operations++ }
            eat("-−") -> { v -= product(); operations++ }
            else -> return v
        }
    }

    private fun product(): Double {
        var v = power()
        while (true) when {
            eat("*×xXх") -> { v *= power(); operations++ }
            eat("/÷:") -> { v /= power(); operations++ }
            i < s.length && s[i] == '(' -> { v *= power(); operations++ } // 2(3+4)
            else -> return v
        }
    }

    private fun power(): Double {
        val v = sign()
        if (!eat("^")) return v
        operations++
        return Math.pow(v, power())
    }

    private fun sign(): Double = if (eat("-−")) -sign() else if (eat("+")) sign() else percent()

    private fun percent(): Double {
        var v = value()
        while (eat("%")) { v /= 100; operations++ }
        return v
    }

    private fun value(): Double {
        if (eat("(")) return sum().also { require(eat(")")) }
        if (eat("√")) { operations++; return Math.sqrt(percent()) }
        space()
        // Groups of thousands may have spaces between them.
        NUMBER.matchAt(s, i)?.let { found ->
            i = found.range.last + 1
            return found.value.filterNot(Char::isWhitespace).replace(',', '.').toDouble()
        }
        val name = s.drop(i).takeWhile(Char::isLetter).lowercase()
        require(name.isNotEmpty())
        i += name.length
        if (name == "pi" || name == "пи") return Math.PI
        if (name == "e") return Math.E
        val function: (Double) -> Double = when (name) {
            "sqrt" -> Math::sqrt
            "sin" -> Math::sin
            "cos" -> Math::cos
            "tan", "tg" -> Math::tan
            "ln" -> Math::log
            "log", "lg" -> Math::log10
            "abs" -> { x -> abs(x) }
            "round" -> { x -> Math.rint(x) }
            else -> throw IllegalArgumentException(name)
        }
        operations++
        return function(percent())
    }

    private companion object {
        val NUMBER = Regex("""\d{1,3}([\s  ]+\d{3})+(?![\d])([.,]\d*)?|\d+([.,]\d*)?|[.,]\d+""")
    }
}

private fun format(value: Double): String {
    if (abs(value) < 1e-12) return "0"
    // 12 significant digits, so that 0.1+0.2 gives 0.3.
    val plain = java.math.BigDecimal(value).round(java.math.MathContext(12)).stripTrailingZeros()
    if (abs(value) >= 1e15 || abs(value) < 1e-6) return String.format(Locale.ROOT, "%.10g", value)
    val text = plain.toPlainString()
    val whole = text.substringBefore('.').removePrefix("-")
    val grouped = if (whole.length > 4) whole.reversed().chunked(3).joinToString(" ").reversed() else whole
    return (if (value < 0) "-" else "") + grouped + text.substringAfter('.', "").let { if (it.isEmpty()) "" else ".$it" }
}
