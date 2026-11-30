package io.eksoda.core.data.repository

import androidx.paging.testing.asSnapshot
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.data.imports.ProductMatcher
import io.eksoda.core.data.products.ReviewService
import io.eksoda.core.model.Category
import io.eksoda.core.model.HistoryEntry
import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.ManualExpenseDraft
import io.eksoda.core.model.ManualLineDraft
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.model.ReceiptFilter
import kotlinx.coroutines.flow.first
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/**
 * The app's repositories over one in-memory database ([ImportHarness]), for the manual expense
 * tests: the expenses, receipts made for the test ([made]), the statistics and the goals. Today
 * is 2026-11-22, 12:00 in Athens.
 */
internal class ManualExpenseHarness private constructor(
    val app: ImportHarness,
    val made: MadeReceipts,
    val transport: Category,
) : AutoCloseable {
    private val database = app.database
    private val zone = HouseholdZone(database.householdDao())
    private val review = ReviewService(
        database.productDao(),
        database.manualExpenseDao(),
        database.tombstoneDao(),
        ProductMatcher(database.productDao(), app.clock),
        app.clock,
    )

    val expenses = ManualExpenseRepositoryImpl(
        database.manualExpenseDao(),
        database.categoryDao(),
        database.merchantDao(),
        database.productDao(),
        review,
        database.householdDao(),
        database.tombstoneDao(),
        app.coordinator,
        zone,
        app.clock,
    )
    val products = ProductRepositoryImpl(
        database.productDao(),
        review,
        app.coordinator,
        zone,
        app.dispatcher,
    )
    val analytics = AnalyticsRepositoryImpl(
        database,
        database.analyticsDao(),
        database.categoryDao(),
        database.householdDao(),
        zone,
        app.clock,
        app.dispatcher,
    )
    val goals = GoalsRepositoryImpl(
        database.budgetDao(),
        database.categoryDao(),
        database.householdDao(),
        database.tombstoneDao(),
        database.analyticsDao(),
        analytics,
        app.coordinator,
        app.clock,
        app.dispatcher,
    )

    /** Raw SQL, to make a row as a newer version or a damaged copy would leave it. */
    fun execSQL(sql: String, vararg args: Any) =
        database.openHelper.writableDatabase.execSQL(sql, args)

    suspend fun save(draft: ManualExpenseDraft, id: String? = null): String =
        expenses.save(id, draft).getOrThrow()

    suspend fun expense(id: String): ManualExpense = checkNotNull(expenses.getExpense(id).first())

    suspend fun list(filter: ReceiptFilter = ReceiptFilter()): List<HistoryEntry> =
        app.repository.getReceipts(filter).asSnapshot()

    /** The ids of [list], in order. */
    suspend fun ids(filter: ReceiptFilter = ReceiptFilter()): List<String> =
        list(filter).map { it.id }

    override fun close() = app.close()

    companion object {
        suspend fun create(folder: File): ManualExpenseHarness {
            val app = ImportHarness(folder)
            val row = app.database.categoryDao().all().first { it.slug == "fuel-and-transport" }
            return ManualExpenseHarness(
                app,
                MadeReceipts.of(app),
                Category(row.id, row.name, row.slug, row.isSystem),
            )
        }
    }
}

/** A draft; only what a test names differs. */
@Suppress("LongParameterList")
internal fun draft(
    amount: String = "12.50",
    date: String = "2026-11-21",
    method: PaymentMethod = PaymentMethod.CARD,
    categoryId: String? = null,
    description: String = "",
    note: String = "",
    merchantId: String? = null,
    lines: List<ManualLineDraft> = emptyList(),
) = ManualExpenseDraft(
    BigDecimal(amount),
    LocalDate.parse(date),
    method,
    categoryId,
    description,
    note,
    merchantId,
    lines,
)

/** A line: [name]'s product (a new one unless [productId]), [quantity] [unit] for [amount]. */
internal fun line(
    name: String,
    amount: String,
    quantity: String = "1",
    unit: String = "piece",
    productId: String? = null,
) = ManualLineDraft(productId, name, BigDecimal(quantity), unit, BigDecimal(amount))
