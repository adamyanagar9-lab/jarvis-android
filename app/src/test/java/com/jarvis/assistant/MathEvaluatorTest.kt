package com.jarvis.assistant

import com.jarvis.assistant.tools.MathEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MathEvaluatorTest {

    @Test
    fun evaluatesArithmeticAndPrecedence() {
        assertEquals(14.0, MathEvaluator.evaluate("2 + 3 * 4"), 1e-9)
        assertEquals(20.0, MathEvaluator.evaluate("(2 + 3) * 4"), 1e-9)
        assertEquals(8.0, MathEvaluator.evaluate("2 ^ 3"), 1e-9)
    }

    @Test
    fun evaluatesFunctions() {
        assertEquals(12.0, MathEvaluator.evaluate("sqrt(144)"), 1e-9)
        assertEquals(5.0, MathEvaluator.evaluate("abs(-5)"), 1e-9)
        assertEquals(1.0, MathEvaluator.evaluate("sin(90)"), 1e-6)
    }

    @Test
    fun rejectsDivisionByZero() {
        assertThrows(ArithmeticException::class.java) {
            MathEvaluator.evaluate("10 / 0")
        }
    }
}
