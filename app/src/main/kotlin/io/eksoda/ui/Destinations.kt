package io.eksoda.ui

import kotlinx.serialization.Serializable

// Type-safe navigation destinations. Onboarding is not one: it
// is shown instead of the graph until the household exists. Never put a receipt link in a
// destination: arguments are saved with the back stack, and the link is a credential.

/** The tabs: Home, Receipts, Insights and Products. */
@Serializable
data object MainDestination

@Serializable
data class ReceiptDetailDestination(val receiptId: String)

@Serializable
data object ScanDestination

/** An expense without a receipt: a new one ([expenseId] null) or the one to change. */
@Serializable
data class ManualExpenseDestination(val expenseId: String? = null)

@Serializable
data object ImportsDestination

@Serializable
data class ProductDetailDestination(val productId: String)

@Serializable
data object ReviewDestination

@Serializable
data object CategoriesDestination

@Serializable
data object MerchantsDestination

@Serializable
data class MerchantDetailDestination(val merchantId: String)

@Serializable
data object SettingsDestination

@Serializable
data object BudgetsDestination

/** Household sync, opened from Settings. */
@Serializable
data object SyncDestination

/**
 * One category of Insights over a period ([categoryId] null: the uncategorized products); [from]
 * and [to] are ISO dates, both included, and [step] the name of its `PeriodStep` (how far back
 * its comparison lies).
 */
@Serializable
data class CategoryDetailDestination(
    val categoryId: String?,
    val from: String,
    val to: String,
    val step: String,
)
