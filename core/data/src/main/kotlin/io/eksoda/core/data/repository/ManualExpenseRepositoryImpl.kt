package io.eksoda.core.data.repository

import io.eksoda.core.data.db.WriteCoordinator
import io.eksoda.core.data.products.ReviewService
import io.eksoda.core.data.products.withPrices
import io.eksoda.core.data.util.Fixed
import io.eksoda.core.database.dao.CategoryDao
import io.eksoda.core.database.dao.HouseholdDao
import io.eksoda.core.database.dao.ManualExpenseDao
import io.eksoda.core.database.dao.ManualExpenseItemRow
import io.eksoda.core.database.dao.ManualExpenseRow
import io.eksoda.core.database.dao.MerchantDao
import io.eksoda.core.database.dao.ProductDao
import io.eksoda.core.database.dao.TombstoneDao
import io.eksoda.core.database.entity.ManualExpenseEntity
import io.eksoda.core.database.entity.ManualExpenseItemEntity
import io.eksoda.core.database.entity.ProductEntity
import io.eksoda.core.database.entity.TombstoneEntity
import io.eksoda.core.model.Category
import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.ManualExpenseDraft
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.ManualExpenseException
import io.eksoda.core.model.ManualExpenseLine
import io.eksoda.core.model.ManualLineDraft
import io.eksoda.core.model.Merchant
import io.eksoda.core.model.Money
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.model.ProductDraft
import io.eksoda.engine.expenses.ManualExpenseProblem
import io.eksoda.engine.expenses.ManualExpenses
import io.eksoda.engine.expenses.ManualLine
import io.eksoda.engine.persist.issuedDateOf
import io.eksoda.engine.sync.SyncSchema
import io.eksoda.engine.text.normalizeText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@Suppress("LongParameterList")
class ManualExpenseRepositoryImpl @Inject constructor(
    private val expenses: ManualExpenseDao,
    private val categories: CategoryDao,
    private val merchants: MerchantDao,
    private val products: ProductDao,
    private val review: ReviewService,
    private val households: HouseholdDao,
    private val tombstones: TombstoneDao,
    private val coordinator: WriteCoordinator,
    private val householdZone: HouseholdZone,
    private val clock: Clock,
) : ManualExpenseRepository {

    override fun getExpense(id: String): Flow<ManualExpense?> =
        combine(expenses.observe(id), expenses.observeItems(id)) { row, items ->
            row?.toModel(items, householdZone.current())
        }

    override suspend fun today(): LocalDate = LocalDate.now(clock.withZone(householdZone.current()))

    override suspend fun currency(): String = households.get()?.defaultCurrency ?: DEFAULT_CURRENCY

    override suspend fun save(id: String?, draft: ManualExpenseDraft): Result<String> =
        runCatching {
            val zone = householdZone.current()
            val now = clock.instant()
            val lines = draft.lines.map { ManualLine(it.quantity, it.unit, it.amount) }
            ManualExpenses.linesProblem(lines)?.let(::refuse)
            // With lines, the expense is their sum.
            val amount = if (lines.isEmpty()) draft.amount else ManualExpenses.total(lines)
            ManualExpenses.problem(
                amount = amount,
                paymentMethod = draft.paymentMethod.code,
                date = draft.date,
                today = now.atZone(zone).toLocalDate(),
            )?.let(::refuse)
            coordinator.write {
                checkReferences(draft)
                val existing = id?.let {
                    expenses.get(it) ?: throw ManualExpenseException(ManualExpenseError.NOT_FOUND)
                }
                val entity = entity(existing, draft.copy(amount = amount), zone, now)
                if (existing == null) expenses.insert(entity) else expenses.update(entity)
                saveLines(entity, draft, now.toEpochMilli())
                entity.id
            }
        }

    private suspend fun checkReferences(draft: ManualExpenseDraft) {
        val categoryId = draft.categoryId
        if (categoryId != null && categories.get(categoryId) == null) {
            throw ManualExpenseException(ManualExpenseError.CATEGORY_NOT_FOUND)
        }
        val merchantId = draft.merchantId
        if (merchantId != null && merchants.get(merchantId) == null) {
            throw ManualExpenseException(ManualExpenseError.MERCHANT_NOT_FOUND)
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
            merchantId = draft.merchantId,
            description = description,
            normalizedDescription = normalizeText(description),
            note = ManualExpenses.note(draft.note),
            excludedFromAnalytics = existing?.excludedFromAnalytics ?: false,
            createdAt = existing?.createdAt ?: now.toEpochMilli(),
            updatedAt = now.toEpochMilli(),
        )
    }

    /**
     * The expense's lines become [draft]'s, in order. A line keeps the id of the stored line in
     * its place (an edit, as household sync sees it); stored lines past the new last one are
     * deleted with a tombstone, so the household's other phones delete them too.
     */
    private suspend fun saveLines(
        expense: ManualExpenseEntity,
        draft: ManualExpenseDraft,
        now: Long,
    ) {
        val stored = expenses.items(expense.id)
        val lines = draft.lines.mapIndexed { index, line ->
            val product = productFor(line, draft.categoryId)
            val previous = stored.getOrNull(index)
            ManualExpenseItemEntity(
                id = previous?.id ?: UUID.randomUUID().toString(),
                expenseId = expense.id,
                lineNumber = index + 1,
                productId = product.id,
                quantityE4 = Fixed.toLong(line.quantity, Fixed.E4),
                unit = line.unit,
                amountMinor = Fixed.toLong(line.amount, Fixed.MINOR),
                normalizedQuantityE6 = null,
                normalizedUnit = null,
                normalizedUnitPriceE4 = null,
                createdAt = previous?.createdAt ?: now,
                updatedAt = now,
            ).withPrices(product)
        }
        val removed = stored.drop(lines.size).map { it.id }
        if (removed.isNotEmpty()) {
            expenses.deleteItems(removed)
            removed.forEach {
                tombstones.insert(TombstoneEntity(SyncSchema.MANUAL_EXPENSE_ITEM, it, now))
            }
        }
        val (updates, inserts) = lines.partition { line -> stored.any { it.id == line.id } }
        // Updated lines move to their numbers in place: free the numbers first, as the unique
        // (expense, line number) index is checked row by row.
        if (updates.isNotEmpty()) {
            expenses.updateItems(updates.map { it.copy(lineNumber = -it.lineNumber) })
            expenses.updateItems(updates)
        }
        if (inserts.isNotEmpty()) expenses.insertItems(inserts)
    }

    /**
     * The line's product: the one chosen, else the household's product of that name, else a new
     * one in the expense's category (what a paper receipt's line is, the first time it is seen).
     */
    private suspend fun productFor(line: ManualLineDraft, categoryId: String?): ProductEntity {
        line.productId?.let { id ->
            return products.get(id)
                ?: throw ManualExpenseException(ManualExpenseError.PRODUCT_NOT_FOUND)
        }
        val name = line.name.trim()
        if (name.isEmpty()) throw ManualExpenseException(ManualExpenseError.PRODUCT_NOT_FOUND)
        return products.findByNormalizedName(normalizeText(name))
            ?: review.createProduct(ProductDraft(name = name, categoryId = categoryId))
    }

    /** The tombstone deletes it, and its lines, on the household's other phones too. */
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

    private fun ManualExpenseRow.toModel(items: List<ManualExpenseItemRow>, zone: ZoneId) =
        manualExpenseOf(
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
        ).copy(
            merchant = shop(
                expense.merchantId,
                merchantName,
                merchantCountry,
                merchantVat,
                merchantNameSetByUser,
            ),
            itemCount = items.size,
            lines = items.map { row ->
                ManualExpenseLine(
                    id = row.item.id,
                    productId = row.item.productId,
                    productName = row.productName,
                    quantity = Fixed.toDecimal(row.item.quantityE4, Fixed.E4).stripTrailingZeros(),
                    unit = row.item.unit,
                    amount = Money(
                        Fixed.toDecimal(row.item.amountMinor, Fixed.MINOR),
                        expense.currency,
                    ),
                )
            },
        )

    private companion object {
        const val DEFAULT_CURRENCY = "EUR"
    }
}

private fun refuse(problem: ManualExpenseProblem): Nothing =
    throw ManualExpenseException(ManualExpenseError.valueOf(problem.name))

// Mapping shared with the receipt list (ReceiptRepositoryImpl), so a manual expense reads the
// same in the list and on its screen. What a value reads as when it is not one this version
// writes: a day that is not a date, the day of `spent_at` (as for receipts, `issuedDateOf`); a
// payment method, UNKNOWN; a category or shop that is gone, none.

internal fun category(id: String?, slug: String?, name: String?, isSystem: Boolean?): Category? =
    if (id == null || slug == null) null else Category(id, name.orEmpty(), slug, isSystem == true)

/** The expense's shop, with its chain logo; none without one (or when it is gone). */
@Suppress("LongParameterList")
internal fun shop(
    id: String?,
    name: String?,
    country: String?,
    vat: String?,
    nameSetByUser: Boolean?,
): Merchant? = if (id == null || name == null) {
    null
} else {
    Merchant(
        id = id,
        name = name,
        brand = brandOf(country.orEmpty(), vat.orEmpty(), name, nameSetByUser == true),
    )
}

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
