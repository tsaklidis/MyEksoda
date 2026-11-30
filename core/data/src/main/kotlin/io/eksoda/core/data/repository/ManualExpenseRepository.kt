package io.eksoda.core.data.repository

import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.ManualExpenseDraft
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * Expenses entered by hand, for purchases without a receipt. They are listed with the receipts
 * ([ReceiptRepository.getReceipts]) and counted by [AnalyticsRepository]. Refused saves fail with
 * a [io.eksoda.core.model.ManualExpenseException].
 */
interface ManualExpenseRepository {
    fun getExpense(id: String): Flow<ManualExpense?>

    /** Today in the household's timezone: the form's first day, and the last it allows. */
    suspend fun today(): LocalDate

    /** The household's currency, which new expenses are in (a changed one keeps its own). */
    suspend fun currency(): String

    /**
     * Saves a new expense ([id] null) in the household's currency, or changes one (in its own
     * currency); gives its id.
     * The draft is checked by core:engine `ManualExpenses` and its text cleaned.
     */
    suspend fun save(id: String?, draft: ManualExpenseDraft): Result<String>

    suspend fun delete(id: String): Result<Unit>

    suspend fun setExcludedFromAnalytics(id: String, excluded: Boolean): Result<Unit>
}
