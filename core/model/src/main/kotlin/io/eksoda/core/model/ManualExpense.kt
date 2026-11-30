package io.eksoda.core.model

import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * A row of the spending history (the receipt list, Home's latest): an imported [Receipt] or an
 * expense entered by hand ([ManualExpense]).
 */
public sealed interface HistoryEntry {
    public val id: String

    /** The day it counts for, in the household timezone. */
    public val day: LocalDate
}

/**
 * An expense entered by hand, for a purchase without a receipt to scan (or a paper receipt
 * without a QR code). It has no document: only what the user said they paid, optionally at one
 * of their shops ([merchant]) and line by line ([lines]). It counts in spending, by category (a
 * line in its product's, the rest in [category], else the shop's default), at its shop, in its
 * products' prices and, paid by card or bank, to the e-payment goal.
 */
public data class ManualExpense(
    override val id: String,
    val amount: Money,
    /** The day it was paid. */
    val date: LocalDate,
    /** [date] at the time of day it was entered, for its order among the day's receipts. */
    val spentAt: OffsetDateTime,
    /** Cash, card, bank or other (never mixed or unknown). */
    val paymentMethod: PaymentMethod,
    /** Its category, counted in Insights like a product line's; null: uncategorized. */
    val category: Category?,
    /** Optional: the shop, or what was bought. */
    val description: String,
    val note: String,
    val excludedFromAnalytics: Boolean = false,
    /** One of the household's shops, or none. */
    val merchant: Merchant? = null,
    val itemCount: Int = 0,
    /** The lines, when read for its screen ([itemCount] in the lists, which leave them out). */
    val lines: List<ManualExpenseLine> = emptyList(),
) : HistoryEntry {
    override val day: LocalDate get() = date

    public companion object {
        /** The method the form starts with: most purchases without a receipt are paid in cash. */
        public val DEFAULT_PAYMENT_METHOD: PaymentMethod = PaymentMethod.CASH

        /** The ways of paying the form offers (core:engine `ManualExpenses.PAYMENT_METHODS`). */
        public val PAYMENT_METHODS: List<PaymentMethod> = listOf(
            PaymentMethod.CASH,
            PaymentMethod.CARD,
            PaymentMethod.BANK,
            PaymentMethod.OTHER,
        )
    }
}

/** A line of a manual expense: [quantity] of a product in [unit] (piece, kg, l) for [amount]. */
public data class ManualExpenseLine(
    val id: String,
    val productId: String,
    val productName: String,
    val quantity: BigDecimal,
    val unit: String,
    val amount: Money,
)

/**
 * What the manual expense form saves. [amount] in the household's currency; with [lines], the
 * amount is their sum and [amount] is not read.
 */
public data class ManualExpenseDraft(
    val amount: BigDecimal,
    val date: LocalDate,
    val paymentMethod: PaymentMethod,
    val categoryId: String?,
    val description: String = "",
    val note: String = "",
    /** One of the household's shops, or none. */
    val merchantId: String? = null,
    val lines: List<ManualLineDraft> = emptyList(),
)

/**
 * A line to save: an existing product ([productId]), or, without one, a new product called
 * [name] (in the expense's category). [unit]: piece, kg or l.
 */
public data class ManualLineDraft(
    val productId: String?,
    val name: String,
    val quantity: BigDecimal,
    val unit: String,
    val amount: BigDecimal,
) {
    public companion object {
        /** The units a line can be in (core:engine `ManualExpenses.LINE_UNITS`). */
        public val UNITS: List<String> = listOf("piece", "kg", "l")
    }
}

/** Why a manual expense was not saved (core:engine `ManualExpenseProblem`, and the rest). */
public enum class ManualExpenseError {
    /** Nothing typed. */
    AMOUNT_MISSING,

    /**
     * Typed, but not an amount the form can read (letters, or more than two decimals): the form's
     * own check, before the rules.
     */
    AMOUNT_UNREADABLE,
    AMOUNT_NOT_POSITIVE,
    AMOUNT_TOO_PRECISE,
    AMOUNT_TOO_LARGE,
    PAYMENT_METHOD,
    DATE_IN_FUTURE,

    /** The category chosen is gone (deleted meanwhile, or by another phone). */
    CATEGORY_NOT_FOUND,

    /** The shop chosen is gone. */
    MERCHANT_NOT_FOUND,

    /** A line's product is gone, or a new product has no name. */
    PRODUCT_NOT_FOUND,
    TOO_MANY_LINES,
    LINE_QUANTITY,
    LINE_UNIT,
    LINE_AMOUNT,

    /** The expense being edited is gone. */
    NOT_FOUND,
}

public class ManualExpenseException(public val error: ManualExpenseError) : Exception(error.name)
