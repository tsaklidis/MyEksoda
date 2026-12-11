// The rules of an expense entered by hand, for a purchase without a receipt to scan (cash at a
// kiosk, a market stall, a paper receipt without a QR code). It is not a receipt: no provider or
// document, only what the user says they paid, optionally at one of their shops and line by line
// (docs/codemap/data-layer.md, "Manual expenses").
package io.eksoda.engine.expenses

import io.eksoda.engine.text.collapseWhitespace
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Why a manual expense cannot be saved. */
public enum class ManualExpenseProblem {
    /** Nothing typed, or not an amount. */
    AMOUNT_MISSING,

    /** Zero or less: a refund is not a manual expense. */
    AMOUNT_NOT_POSITIVE,

    /** More than two decimals: money has cents. */
    AMOUNT_TOO_PRECISE,

    /** Above [ManualExpenses.MAX_AMOUNT]: a typing slip, not a purchase. */
    AMOUNT_TOO_LARGE,

    /** Not one of [ManualExpenses.PAYMENT_METHODS]. */
    PAYMENT_METHOD,

    /** After today: an expense is something already paid. */
    DATE_IN_FUTURE,

    /** More than [ManualExpenses.MAX_LINES] lines. */
    TOO_MANY_LINES,

    /** A line's quantity is 0 or less, finer than [ManualExpenses.QUANTITY_DECIMALS], or huge. */
    LINE_QUANTITY,

    /** A line's unit is not one of [ManualExpenses.LINE_UNITS]. */
    LINE_UNIT,

    /** A line's amount is 0 or less, or not in cents. */
    LINE_AMOUNT,
}

/**
 * One line of a manual expense: a product bought, [quantity] of it in [unit] (`piece`, `kg`,
 * `l`, the receipt line units), for [amount] in all.
 */
public data class ManualLine(val quantity: BigDecimal, val unit: String, val amount: BigDecimal)

public object ManualExpenses {
    /**
     * The payment methods the form offers, as `receipt.payment_method` codes. Never `mixed` (a
     * manual expense is one amount paid one way) or `unknown` (the user knows how they paid).
     * `card` and `bank` count to the e-payment goal, like a receipt's.
     */
    public val PAYMENT_METHODS: List<String> = listOf("cash", "card", "bank", "other")

    /** The largest amount accepted, inclusive. */
    public val MAX_AMOUNT: BigDecimal = BigDecimal("1000000")

    public const val MAX_DESCRIPTION_LENGTH: Int = 200
    public const val MAX_NOTE_LENGTH: Int = 2000

    /** The units a line can be in, as `receipt_item.unit` codes. */
    public val LINE_UNITS: List<String> = listOf("piece", "kg", "l")

    /** A paper receipt is long, not this long. */
    public const val MAX_LINES: Int = 100

    /** A line's quantity is stored with four decimals (`quantity_e4`). */
    public const val QUANTITY_DECIMALS: Int = 4

    /** The largest quantity accepted, inclusive. */
    public val MAX_QUANTITY: BigDecimal = BigDecimal("10000")

    private const val CENTS = 2

    /**
     * What an expense with [lines] comes to: their sum. An expense with lines is the sum of its
     * lines, never a typed amount next to them, so the lines and the total cannot disagree.
     */
    public fun total(lines: List<ManualLine>): BigDecimal =
        lines.fold(BigDecimal.ZERO) { sum, line -> sum + line.amount }

    /** The first problem of [lines] (their total is checked by [problem]), or null. */
    public fun linesProblem(lines: List<ManualLine>): ManualExpenseProblem? = when {
        lines.size > MAX_LINES -> ManualExpenseProblem.TOO_MANY_LINES
        else -> lines.firstNotNullOfOrNull(::lineProblem)
    }

    private fun lineProblem(line: ManualLine): ManualExpenseProblem? = when {
        line.quantity.signum() <= 0 ||
            line.quantity.stripTrailingZeros().scale() > QUANTITY_DECIMALS ||
            line.quantity > MAX_QUANTITY -> ManualExpenseProblem.LINE_QUANTITY

        line.unit !in LINE_UNITS -> ManualExpenseProblem.LINE_UNIT

        line.amount.signum() <= 0 || line.amount.stripTrailingZeros().scale() > CENTS ->
            ManualExpenseProblem.LINE_AMOUNT

        else -> null
    }

    /**
     * The first problem that stops the expense being saved, or null when it can be. [amount] is
     * null when what was typed is not an amount; [today] is in the household's timezone.
     */
    public fun problem(
        amount: BigDecimal?,
        paymentMethod: String,
        date: LocalDate,
        today: LocalDate,
    ): ManualExpenseProblem? = when {
        amount == null -> ManualExpenseProblem.AMOUNT_MISSING
        amount.signum() <= 0 -> ManualExpenseProblem.AMOUNT_NOT_POSITIVE
        amount.stripTrailingZeros().scale() > CENTS -> ManualExpenseProblem.AMOUNT_TOO_PRECISE
        amount > MAX_AMOUNT -> ManualExpenseProblem.AMOUNT_TOO_LARGE
        paymentMethod !in PAYMENT_METHODS -> ManualExpenseProblem.PAYMENT_METHOD
        date.isAfter(today) -> ManualExpenseProblem.DATE_IN_FUTURE
        else -> null
    }

    /** The description (a shop, what was bought) on one line, as long as it may be. */
    public fun description(text: String): String =
        collapseWhitespace(text).take(MAX_DESCRIPTION_LENGTH)

    /** The note without leading and trailing blanks; its lines are kept. */
    public fun note(text: String): String = text.trim().take(MAX_NOTE_LENGTH)

    /**
     * When the expense happened: [date] at the time of day of [time] in [zone], so expenses of
     * one day keep the order they were entered in, among the day's receipts. On a day whose
     * clocks skipped that time (the change to summer time), the time just after the gap.
     */
    public fun spentAt(date: LocalDate, time: Instant, zone: ZoneId): Instant =
        date.atTime(time.atZone(zone).toLocalTime()).atZone(zone).toInstant()
}
