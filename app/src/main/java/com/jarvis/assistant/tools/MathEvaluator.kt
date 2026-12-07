package com.jarvis.assistant.tools

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure Kotlin recursive-descent math expression evaluator.
 */
object MathEvaluator {

    fun evaluate(expression: String): Double {
        val parser = Parser(expression)
        val value = parser.parseExpression()
        parser.expectEnd()
        return value
    }

    private class Parser(private val src: String) {
        private var pos = 0

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun eat(ch: Char): Boolean {
            skipWhitespace()
            if (pos < src.length && src[pos] == ch) {
                pos++
                return true
            }
            return false
        }

        fun expectEnd() {
            skipWhitespace()
            if (pos < src.length) {
                throw IllegalArgumentException("Unexpected character '${src[pos]}' at position $pos")
            }
        }

        fun parseExpression(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+') -> x + parseTerm()
                    eat('-') -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parsePower()
            while (true) {
                x = when {
                    eat('*') -> x * parsePower()
                    eat('/') -> {
                        val d = parsePower()
                        if (d == 0.0) throw ArithmeticException("Division by zero")
                        x / d
                    }
                    eat('%') -> x % parsePower()
                    else -> return x
                }
            }
        }

        private fun parsePower(): Double {
            var x = parseFactor()
            if (eat('^')) {
                x = x.pow(parsePower())
            }
            return x
        }

        private fun parseFactor(): Double {
            if (eat('+')) return parseFactor()
            if (eat('-')) return -parseFactor()

            skipWhitespace()
            val startPos = pos
            if (eat('(')) {
                val x = parseExpression()
                if (!eat(')')) throw IllegalArgumentException("Missing closing ')'")
                return x
            }

            if (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) {
                while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
                return src.substring(startPos, pos).toDouble()
            }

            if (pos < src.length && src[pos].isLetter()) {
                while (pos < src.length && src[pos].isLetter()) pos++
                val name = src.substring(startPos, pos).lowercase()
                if (name == "pi") return Math.PI
                if (name == "e") return Math.E
                if (!eat('(')) throw IllegalArgumentException("Expected '(' after function '$name'")
                val arg = parseExpression()
                if (!eat(')')) throw IllegalArgumentException("Missing ')' after argument to '$name'")
                return when (name) {
                    "sqrt" -> sqrt(arg)
                    "abs" -> abs(arg)
                    "sin" -> sin(Math.toRadians(arg))
                    "cos" -> cos(Math.toRadians(arg))
                    "tan" -> tan(Math.toRadians(arg))
                    "ln" -> ln(arg)
                    "log" -> log10(arg)
                    else -> throw IllegalArgumentException("Unknown function '$name'")
                }
            }

            throw IllegalArgumentException("Unexpected token near position $pos")
        }
    }
}
