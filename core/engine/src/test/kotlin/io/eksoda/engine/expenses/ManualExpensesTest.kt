package io.eksoda.engine.expenses

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ManualExpensesTest {
    private val today = LocalDate.of(2026, 11, 29)

    private fun problem(
        amount: String?,
        method: String = "cash",
        date: LocalDate = today,
    ): ManualExpenseProblem? =
        ManualExpenses.problem(amount?.let(::BigDecimal), method, date, today)

    @Test
    fun `a positive amount in cents, paid a known way, by today, can be saved`() {
        assertThat(problem("12.50")).isNull()
        assertThat(problem("0.01", method = "card")).isNull()
        assertThat(problem("1000000", method = "bank", date = today.minusYears(3))).isNull()
        // Trailing zeros are not more precision.
        assertThat(problem("4.5000", method = "other")).isNull()
    }

    @Test
    fun `malformed, zero, negative, fractional-cent and huge amounts cannot be saved`() {
        assertThat(problem(null)).isEqualTo(ManualExpenseProblem.AMOUNT_MISSING)
        assertThat(problem("0")).isEqualTo(ManualExpenseProblem.AMOUNT_NOT_POSITIVE)
        assertThat(problem("0.00")).isEqualTo(ManualExpenseProblem.AMOUNT_NOT_POSITIVE)
        assertThat(problem("-3.20")).isEqualTo(ManualExpenseProblem.AMOUNT_NOT_POSITIVE)
        assertThat(problem("1.005")).isEqualTo(ManualExpenseProblem.AMOUNT_TOO_PRECISE)
        assertThat(problem("1000000.01")).isEqualTo(ManualExpenseProblem.AMOUNT_TOO_LARGE)
    }

    @Test
    fun `only the offered payment methods, and no day after today`() {
        assertThat(problem("5", method = "mixed")).isEqualTo(ManualExpenseProblem.PAYMENT_METHOD)
        assertThat(problem("5", method = "unknown")).isEqualTo(ManualExpenseProblem.PAYMENT_METHOD)
        assertThat(problem("5", date = today.plusDays(1)))
            .isEqualTo(ManualExpenseProblem.DATE_IN_FUTURE)
        assertThat(ManualExpenses.PAYMENT_METHODS).containsExactly("cash", "card", "bank", "other")
        assertThat(ManualExpenses.PAYMENT_METHODS).doesNotContain("mixed")
    }

    @Test
    fun `lines add up to the total, and each must be a real purchase`() {
        val milk = ManualLine(BigDecimal("2"), "piece", BigDecimal("2.40"))
        val cheese = ManualLine(BigDecimal("0.355"), "kg", BigDecimal("4.62"))
        assertThat(ManualExpenses.total(listOf(milk, cheese))).isEqualTo(BigDecimal("7.02"))
        assertThat(ManualExpenses.total(emptyList())).isEqualTo(BigDecimal.ZERO)
        assertThat(ManualExpenses.linesProblem(listOf(milk, cheese))).isNull()
        assertThat(ManualExpenses.linesProblem(emptyList())).isNull()

        val problems = mapOf(
            milk.copy(quantity = BigDecimal.ZERO) to ManualExpenseProblem.LINE_QUANTITY,
            milk.copy(quantity = BigDecimal("0.00001")) to ManualExpenseProblem.LINE_QUANTITY,
            milk.copy(quantity = BigDecimal("10001")) to ManualExpenseProblem.LINE_QUANTITY,
            milk.copy(unit = "other") to ManualExpenseProblem.LINE_UNIT,
            milk.copy(amount = BigDecimal("-1")) to ManualExpenseProblem.LINE_AMOUNT,
            milk.copy(amount = BigDecimal("1.001")) to ManualExpenseProblem.LINE_AMOUNT,
        )
        problems.forEach { (line, problem) ->
            assertThat(ManualExpenses.linesProblem(listOf(milk, line)), name = line.toString())
                .isEqualTo(problem)
        }
        assertThat(ManualExpenses.linesProblem(List(ManualExpenses.MAX_LINES + 1) { milk }))
            .isEqualTo(ManualExpenseProblem.TOO_MANY_LINES)
        assertThat(ManualExpenses.LINE_UNITS).containsExactly("piece", "kg", "l")
    }

    @Test
    fun `the description is one line and the note keeps its lines, both cut to length`() {
        assertThat(ManualExpenses.description("  Λαϊκή \n Κυψέλης\t ")).isEqualTo("Λαϊκή Κυψέλης")
        assertThat(ManualExpenses.description("x".repeat(500)).length)
            .isEqualTo(ManualExpenses.MAX_DESCRIPTION_LENGTH)
        assertThat(ManualExpenses.note("\n first\nsecond  \n")).isEqualTo("first\nsecond")
        assertThat(ManualExpenses.note("y".repeat(5000)).length)
            .isEqualTo(ManualExpenses.MAX_NOTE_LENGTH)
    }

    @Test
    fun `the day chosen at the time of day it was entered`() {
        val athens = ZoneId.of("Europe/Athens")
        // 29 Nov 2026, 18:45 in Athens (UTC+2).
        val entered = Instant.parse("2026-11-29T16:45:00Z")
        assertThat(ManualExpenses.spentAt(LocalDate.of(2026, 11, 20), entered, athens))
            .isEqualTo(Instant.parse("2026-11-20T16:45:00Z"))
        // Summer time: the same clock time is an hour earlier in UTC.
        assertThat(ManualExpenses.spentAt(LocalDate.of(2026, 7, 1), entered, athens))
            .isEqualTo(Instant.parse("2026-07-01T15:45:00Z"))
    }

    @Test
    fun `a time the clocks skipped moves past the gap`() {
        val athens = ZoneId.of("Europe/Athens")
        // 03:30 does not exist on 29 Mar 2026 in Athens (03:00 became 04:00).
        val entered = LocalDate.of(2026, 11, 29).atTime(3, 30).atZone(athens).toInstant()
        val spent = ManualExpenses.spentAt(LocalDate.of(2026, 3, 29), entered, athens)
        assertThat(spent.atZone(athens).toLocalDateTime().toString())
            .isEqualTo("2026-03-29T04:30")
    }
}
