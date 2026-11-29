package io.eksoda.core.data.repository

import io.eksoda.core.data.db.WriteCoordinator
import io.eksoda.core.data.util.Fixed
import io.eksoda.core.database.dao.CategoryDao
import io.eksoda.core.database.dao.HouseholdDao
import io.eksoda.core.database.dao.ManualExpenseDao
import io.eksoda.core.database.dao.ManualExpenseRow
import io.eksoda.core.database.dao.TombstoneDao
import io.eksoda.core.database.entity.ManualExpenseEntity
import io.eksoda.core.database.entity.TombstoneEntity
import io.eksoda.core.model.Category
import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.ManualExpenseDraft
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.ManualExpenseException
import io.eksoda.core.model.Money
import io.eksoda.core.model.PaymentMethod
import io.eksoda.engine.expenses.ManualExpenses
import io.eksoda.engine.persist.issuedDateOf
import io.eksoda.engine.sync.SyncSchema
import io.eksoda.engine.text.normalizeText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ManualExpenseRepositoryImpl @Inject constructor(
    private val expenses: ManualExpenseDao,
    private val categories: CategoryDao,
    private val households: HouseholdDao,
    private val tombstones: TombstoneDao,
    private val coordinator: WriteCoordinator,
    private val householdZone: HouseholdZone,
    private val clock: Clock,
) : ManualExpenseRepository {

    override fun getExpense(id: String): Flow<ManualExpense?> =
        expenses.observe(id).map { row -> row?.toModel(householdZone.current()) }

    override suspend fun today(): LocalDate = LocalDate.now(clock.withZone(householdZone.current()))

    override suspend fun currency(): String = households.get()?.defaultCurrency ?: DEFAULT_CURRENCY

    override suspend fun save(id: String?, draft: ManualExpenseDraft): Result<String> =
        runCatching {
            val zone = householdZone.current()
            val now = clock.instant()
            ManualExpenses.problem(
                amount = draft.amount,
                paymentMethod = draft.paymentMethod.code,
                date = draft.date,
                today = now.atZone(zone).toLocalDate(),
            )?.let { throw ManualExpenseException(ManualExpenseError.valueOf(it.name)) }
            coordinator.write {
                val categoryId = draft.categoryId
                if (categoryId != null && categories.get(categoryId) == null) {
                    throw ManualExpenseException(ManualExpenseError.CATEGORY_NOT_FOUND)
                }
                val existing = id?.let {
                    expenses.get(it) ?: throw ManualExpenseException(ManualExpenseError.NOT_FOUND)
                }
                val entity = entity(existing, draft, zone, now)
                if (existing == null) expenses.insert(entity) else expenses.update(entity)
                entity.id
            }
        }

    /**
     * The row [draft] saves. An edit keeps the time of an unchanged day (its order among the
     * day's receipts) and the time of day on a new one; a new expense has the time it is entered.
     * A new expense is in the household's currency; an edit keeps the expense's own (the form
     * shows it), so a household that changed currency never relabels an old amount.
     */
    private suspend fun entity(
        existing: ManualExpenseEntity?,
        draft: ManualExpenseDraft,
        zone: ZoneId,
        now: Instant,
    ): ManualExpenseEntity {
        val day = draft.date.toString()
        val spentAt = if (existing != null && existing.spentLocalDate == day) {
            existing.spentAt
        } else {
            val time = existing?.let { Instant.ofEpochMilli(it.spentAt) } ?: now
            ManualExpenses.spentAt(draft.date, time, zone).toEpochMilli()
        }
        val description = ManualExpenses.description(draft.description)
        return ManualExpenseEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            spentAt = spentAt,
            spentLocalDate = day,
            currency = existing?.currency ?: currency(),
            amountMinor = Fixed.toLong(draft.amount, Fixed.MINOR),
            paymentMethod = draft.paymentMethod.code,
            categoryId = draft.categoryId,
            description = description,
            normalizedDescription = normalizeText(description),
            note = ManualExpenses.note(draft.note),
            excludedFromAnalytics = existing?.excludedFromAnalytics ?: false,
            createdAt = existing?.createdAt ?: now.toEpochMilli(),
            updatedAt = now.toEpochMilli(),
        )
    }

    /** The tombstone deletes it on the household's other phones too. */
    override suspend fun delete(id: String): Result<Unit> = runCatching {
        coordinator.write {
            if (expenses.delete(id) != 1) {
                throw ManualExpenseException(ManualExpenseError.NOT_FOUND)
            }
            tombstones.insert(TombstoneEntity(SyncSchema.MANUAL_EXPENSE, id, clock.millis()))
        }
    }

    override suspend fun setExcludedFromAnalytics(id: String, excluded: Boolean): Result<Unit> =
        runCatching {
            coordinator.write {
                if (expenses.setExcluded(id, excluded, clock.millis()) != 1) {
                    throw ManualExpenseException(ManualExpenseError.NOT_FOUND)
                }
            }
        }

    private fun ManualExpenseRow.toModel(zone: ZoneId): ManualExpense = manualExpenseOf(
        id = expense.id,
        spentAt = expense.spentAt,
        spentLocalDate = expense.spentLocalDate,
        currency = expense.currency,
        amountMinor = expense.amountMinor,
        paymentMethod = expense.paymentMethod,
        category = category(expense.categoryId, categorySlug, categoryName, categoryIsSystem),
        description = expense.description,
        note = expense.note,
        excludedFromAnalytics = expense.excludedFromAnalytics,
        zone = zone,
    )

    private companion object {
        const val DEFAULT_CURRENCY = "EUR"
    }
}

// Mapping shared with the receipt list (ReceiptRepositoryImpl), so a manual expense reads the
// same in the list and on its screen. What a value reads as when it is not one this version
// writes: a day that is not a date, the day of `spent_at` (as for receipts, `issuedDateOf`); a
// payment method, UNKNOWN; a category that is gone, none.

internal fun category(id: String?, slug: String?, name: String?, isSystem: Boolean?): Category? =
    if (id == null || slug == null) null else Category(id, name.orEmpty(), slug, isSystem == true)

@Suppress("LongParameterList")
internal fun manualExpenseOf(
    id: String,
    spentAt: Long,
    spentLocalDate: String,
    currency: String,
    amountMinor: Long,
    paymentMethod: String,
    category: Category?,
    description: String,
    note: String,
    excludedFromAnalytics: Boolean,
    zone: ZoneId,
): ManualExpense = ManualExpense(
    id = id,
    amount = Money(Fixed.toDecimal(amountMinor, Fixed.MINOR), currency),
    date = issuedDateOf(spentLocalDate, spentAt, zone),
    spentAt = OffsetDateTime.ofInstant(Instant.ofEpochMilli(spentAt), zone),
    paymentMethod = PaymentMethod.fromCode(paymentMethod),
    category = category,
    description = description,
    note = note,
    excludedFromAnalytics = excludedFromAnalytics,
)
