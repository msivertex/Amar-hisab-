package com.example.core

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

object CalculatorEngine {

    private val binaryOperators = setOf("+", "-", "*", "/")
    private val displayOperators = setOf('+', '-', '×', '÷', '*', '/')

    fun evaluate(expression: String): Double? {
        val clean = expression
            .replace("×", "*")
            .replace("÷", "/")
            .replace(" ", "")
        if (clean.isEmpty()) return null

        return try {
            val tokens = tokenize(clean) ?: return null
            val result = parseExpression(tokens)
            if (result.isNaN() || result.isInfinite()) null else result
        } catch (_: Exception) {
            null
        }
    }

    fun isDivisionByZero(expression: String): Boolean {
        val clean = expression
            .replace("×", "*")
            .replace("÷", "/")
            .replace(" ", "")
        if (clean.isEmpty() || !clean.contains("/")) return false
        val tokens = tokenize(clean) ?: return false
        return try {
            val res = parseExpression(tokens)
            res.isNaN() || res.isInfinite()
        } catch (_: Exception) {
            false
        }
    }

    fun roundToCurrency(value: Double, maxDecimals: Int = 2): Double {
        if (!value.isFinite()) return 0.0
        val scale = maxDecimals.coerceIn(0, 6)
        val factor = 10.0.pow(scale)
        return (value * factor).roundToLong() / factor
    }

    fun formatResult(value: Double, maxDecimals: Int = 2): String {
        if (!value.isFinite()) return "0"
        val scale = maxDecimals.coerceIn(0, 6)
        val normalized = if (abs(value) < 1e-12) 0.0 else value
        val bd = BigDecimal.valueOf(normalized)
            .setScale(scale, RoundingMode.HALF_UP)
            .stripTrailingZeros()
        val plain = bd.toPlainString()
        return if (plain == "-0") "0" else plain
    }

    fun hasOperator(expression: String): Boolean {
        if (expression.isBlank()) return false
        for (i in expression.indices) {
            val c = expression[i]
            if (c == '%' || c == '+' || c == '×' || c == '÷' || c == '*' || c == '/') return true
            if (c == '-' && i > 0) return true
        }
        return false
    }

    /**
     * Formats an expression cleanly for display above the main amount (e.g., "250 + 75 × 2").
     */
    fun formatExpressionDisplay(expression: String): String {
        if (expression.isBlank()) return ""
        val normalized = expression
            .replace("*", "×")
            .replace("/", "÷")
            .replace(" ", "")
        val sb = StringBuilder(normalized.length + 8)
        for (i in normalized.indices) {
            val ch = normalized[i]
            val isBinaryMinus = ch == '-' && i > 0 && normalized[i - 1] !in displayOperators
            when {
                ch == '+' || ch == '×' || ch == '÷' || isBinaryMinus -> {
                    if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
                    sb.append(ch)
                    if (i < normalized.lastIndex) sb.append(' ')
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString().trimEnd()
    }

    /**
     * Handles smart financial keypad input with duplicate-decimal guards,
     * currency decimal-place limits, operator replacement, and % formatting.
     */
    fun applyKeypadInput(
        currentExpression: String,
        key: String,
        maxDecimals: Int = 2,
        maxLength: Int = 32
    ): String {
        val decimalsAllowed = maxDecimals.coerceIn(0, 6)
        return when (key) {
            "C" -> ""
            "⌫" -> if (currentExpression.isNotEmpty()) currentExpression.dropLast(1) else ""
            "=" -> {
                val res = evaluate(currentExpression) ?: return currentExpression
                formatResult(res, decimalsAllowed)
            }
            "+", "-", "×", "÷" -> {
                if (currentExpression.isEmpty()) {
                    ""
                } else {
                    val trimmed = currentExpression.trimEnd('.')
                    if (trimmed.isEmpty()) return ""
                    val last = trimmed.last()
                    if (last in displayOperators) {
                        trimmed.dropLast(1) + key
                    } else if (trimmed.length < maxLength) {
                        trimmed + key
                    } else {
                        trimmed
                    }
                }
            }
            "%" -> {
                if (currentExpression.isEmpty()) return ""
                val last = currentExpression.last()
                if (last.isDigit() && currentExpression.length < maxLength) {
                    "$currentExpression%"
                } else {
                    currentExpression
                }
            }
            "." -> {
                if (decimalsAllowed == 0) return currentExpression
                if (currentExpression.endsWith("%")) return currentExpression
                val lastSegment = currentNumberSegment(currentExpression)
                if (lastSegment.contains(".")) {
                    currentExpression
                } else if (currentExpression.length < maxLength) {
                    currentExpression + if (lastSegment.isEmpty()) "0." else "."
                } else {
                    currentExpression
                }
            }
            "00" -> {
                var next = applyKeypadInput(currentExpression, "0", decimalsAllowed, maxLength)
                if (next != currentExpression || currentNumberSegment(next).contains(".")) {
                    next = applyKeypadInput(next, "0", decimalsAllowed, maxLength)
                }
                next
            }
            else -> {
                if (key.length != 1 || !key[0].isDigit()) return currentExpression
                val digit = key[0]
                if (currentExpression.length >= maxLength) return currentExpression
                // If user types a digit immediately after '%', insert multiplication cleanly
                val base = if (currentExpression.endsWith("%")) {
                    if (currentExpression.length + 2 > maxLength) return currentExpression
                    "$currentExpression×"
                } else {
                    currentExpression
                }
                val segment = currentNumberSegment(base)
                val dotIndex = segment.indexOf('.')
                if (dotIndex >= 0) {
                    val currentFractionDigits = segment.length - dotIndex - 1
                    if (currentFractionDigits >= decimalsAllowed) return base
                }
                if (segment == "0") {
                    if (digit == '0') base else base.dropLast(1) + digit
                } else {
                    base + digit
                }
            }
        }
    }

    private fun currentNumberSegment(expression: String): String {
        val lastOpIndex = expression.indexOfLast { it in displayOperators }
        return if (lastOpIndex == -1) expression else expression.substring(lastOpIndex + 1)
    }

    private fun tokenize(input: String): List<String>? {
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < input.length) {
            val c = input[i]
            when {
                c.isDigit() || c == '.' -> {
                    val sb = StringBuilder()
                    var dotSeen = false
                    while (i < input.length && (input[i].isDigit() || input[i] == '.')) {
                        if (input[i] == '.') {
                            if (dotSeen) return null
                            dotSeen = true
                        }
                        sb.append(input[i])
                        i++
                    }
                    if (sb.toString() == ".") return null
                    if (i < input.length && input[i] == '%') {
                        sb.append('%')
                        i++
                    }
                    tokens.add(sb.toString())
                    continue
                }
                c == '+' || c == '-' || c == '*' || c == '/' -> {
                    // Handle leading unary minus
                    if (c == '-' && (tokens.isEmpty() || tokens.last() in binaryOperators)) {
                        val sb = StringBuilder("-")
                        var dotSeen = false
                        i++
                        while (i < input.length && (input[i].isDigit() || input[i] == '.')) {
                            if (input[i] == '.') {
                                if (dotSeen) return null
                                dotSeen = true
                            }
                            sb.append(input[i])
                            i++
                        }
                        if (sb.length == 1 || sb.toString() == "-.") return null
                        if (i < input.length && input[i] == '%') {
                            sb.append('%')
                            i++
                        }
                        tokens.add(sb.toString())
                        continue
                    }
                    tokens.add(c.toString())
                }
                else -> return null
            }
            i++
        }
        return tokens
    }

    private fun parseExpression(tokens: List<String>): Double {
        if (tokens.isEmpty()) return 0.0
        // Trim trailing operator cleanly during live entry or premature '='
        val effective = if (tokens.last() in binaryOperators) {
            tokens.dropLast(1)
        } else {
            tokens
        }
        if (effective.isEmpty()) return 0.0

        // Pass 1: * and / (higher precedence). Preserve % on standalone additive terms for Pass 2.
        val pass1 = mutableListOf<String>()
        var idx = 0
        while (idx < effective.size) {
            val tok = effective[idx]
            if ((tok == "*" || tok == "/") && pass1.isNotEmpty() && idx + 1 < effective.size) {
                val left = parseNumericToken(pass1.removeAt(pass1.lastIndex))
                val right = parseNumericToken(effective[idx + 1])
                val computed = if (tok == "*") left * right else {
                    if (right == 0.0) Double.NaN else left / right
                }
                pass1.add(computed.toString())
                idx += 2
            } else {
                pass1.add(tok)
                idx++
            }
        }

        // Pass 2: + and - (with financial percentage semantics: e.g. 1000 - 10% = 900, 1000 + 15% = 1150)
        var acc = parseNumericToken(pass1.first())
        var j = 1
        while (j + 1 < pass1.size) {
            val op = pass1[j]
            val rhsToken = pass1[j + 1]
            val rhs = if (rhsToken.endsWith("%")) {
                val pct = rhsToken.dropLast(1).toDouble()
                acc * (pct / 100.0)
            } else {
                rhsToken.toDouble()
            }
            acc = if (op == "+") acc + rhs else acc - rhs
            j += 2
        }
        return acc
    }

    private fun parseNumericToken(token: String): Double {
        return if (token.endsWith("%")) {
            token.dropLast(1).toDouble() / 100.0
        } else {
            token.toDouble()
        }
    }
}
