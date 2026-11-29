package io.eksoda.core.testing

import io.eksoda.core.data.repository.ManualExpenseRepository
import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.ManualExpenseDraft
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.time.LocalDate

/**
 * [ManualExpenseRepository] in memory. Tests set [expenses] and [today], and read what was saved
 * ([saved]) and every write ([calls]).
 */
class FakeManualExpenseRepository :
    Recorder(),
    ManualExpenseRepository {
    val expenses = MutableStateFlow<Map<String, ManualExpense>>(emptyMap())
    var today: LocalDate = LocalDate.of(2026, 11, 29)

    /** When set, the reads ([getExpense], [today], [currency]) fail with it. */
    var readFailure: Throwable? = null

    /** The drafts saved, with the id they were saved under ("manual-1" for the first new one). */
    val saved = mutableListOf<Pair<String, ManualExpenseDraft>>()

    override fun getExpense(id: String): Flow<ManualExpense?> = expenses.map {
        readFailure?.let { failure -> throw failure }
        it[id]
    }

    override suspend fun today(): LocalDate = readFailure?.let { throw it } ?: today

    override suspend fun currency(): String = readFailure?.let { throw it } ?: "EUR"

    override suspend fun save(id: String?, draft: ManualExpenseDraft): Result<String> =
        answer("save($id)") {
            val savedId = id ?: "manual-${saved.size + 1}"
            saved += savedId to draft
            savedId
        }

    override suspend fun delete(id: String): Result<Unit> =
        answer("delete($id)") { expenses.value -= id }

    override suspend fun setExcludedFromAnalytics(id: String, excluded: Boolean): Result<Unit> =
        answer("setExcludedFromAnalytics($id, $excluded)") {}
}
