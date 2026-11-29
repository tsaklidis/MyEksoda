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
 * An expense entered by hand, for a purchase without a receipt to scan. It has no merchant,
 * lines or document: only what the user said they paid. It counts in spending, in its category
 * (or as uncategorized) and, paid by card or bank, to the e-payment goal; never in merchant or
 * product statistics.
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

/** What the manual expense form saves. [amount] in the household's currency. */
public data class ManualExpenseDraft(
    val amount: BigDecimal,
    val date: LocalDate,
    val paymentMethod: PaymentMethod,
    val categoryId: String?,
    val description: String = "",
    val note: String = "",
)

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

    /** The expense being edited is gone. */
    NOT_FOUND,
}

public class ManualExpenseException(public val error: ManualExpenseError) : Exception(error.name)
