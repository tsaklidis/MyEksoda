package io.eksoda.core.data.repository

import androidx.sqlite.db.SimpleSQLiteQuery
import io.eksoda.core.data.util.Fixed
import io.eksoda.core.database.dao.ManualExpenseDao
import io.eksoda.core.database.dao.ReceiptDao
import io.eksoda.core.model.DocumentKind
import io.eksoda.core.model.ReceiptFilter
import io.eksoda.core.model.ReceiptOrdering
import io.eksoda.engine.text.normalizeText
import java.math.BigDecimal

/**
 * SQL for the receipt list. Search matches normalized text with
 * `instr`, not LIKE, so there is no wildcard escaping and no ASCII-only case folding.
 * Every value is a bound argument; only fixed SQL fragments are concatenated.
 *
 * Expenses entered by hand are in the same list ([ReceiptDao.MANUAL_LIST_SELECT], one
 * `UNION ALL`) whenever the filters could match one: never with a store, "needs review", "has
 * warnings" or a document kind other than purchases, which only receipts have. With those, the
 * query is the receipts' alone, as it was before manual expenses.
 */
internal object ReceiptQuery {
    fun list(filter: ReceiptFilter): SimpleSQLiteQuery = select(filter, limit = null)

    /** The [limit] newest rows, receipts and manual expenses (Home). */
    fun recent(limit: Int): SimpleSQLiteQuery =
        select(ReceiptFilter(ordering = ReceiptOrdering.NEWEST), limit)

    fun one(id: String): SimpleSQLiteQuery =
        SimpleSQLiteQuery("${ReceiptDao.ROW_SELECT} WHERE receipt.id = ?", arrayOf(id))

    private fun select(filter: ReceiptFilter, limit: Int?): SimpleSQLiteQuery {
        val where = Conditions()
        where.text(filter.query)
        where.references(filter)
        where.ranges(filter)
        where.flags(filter)
        val receipts = ReceiptDao.LIST_SELECT + where.clause()
        val (sql, args) = if (manualCanMatch(filter)) {
            val manual = ManualConditions()
            manual.text(filter.query)
            manual.references(filter)
            manual.ranges(filter)
            val union = "$receipts UNION ALL ${ReceiptDao.MANUAL_LIST_SELECT}${manual.clause()}"
            "$union ORDER BY ${unionOrderBy(filter.ordering)}" to where.args() + manual.args()
        } else {
            "$receipts ORDER BY ${orderBy(filter.ordering)}" to where.args()
        }
        return if (limit == null) {
            SimpleSQLiteQuery(sql, args.toTypedArray())
        } else {
            SimpleSQLiteQuery("$sql LIMIT ?", (args + limit).toTypedArray())
        }
    }

    /**
     * Whether a manual expense could pass [filter]: every filter is one [ManualConditions]
     * applies (text, shop, category, product, days, totals, purchases, hiding cancelled ones, the
     * ordering), or is unset. An allow-list, so a filter added later leaves manual expenses out until it is
     * taught to them, rather than letting them through unfiltered.
     */
    private fun manualCanMatch(filter: ReceiptFilter): Boolean = filter.copy(
        query = null,
        merchant = null,
        category = null,
        product = null,
        issuedFrom = null,
        issuedTo = null,
        minTotal = null,
        maxTotal = null,
        documentKind = filter.documentKind.takeUnless { it == DocumentKind.SALE },
        hideCancelled = false,
        ordering = ReceiptOrdering.NEWEST,
    ) == ReceiptFilter()

    /**
     * The id breaks ties so pages are stable. It runs in the same direction as the first key, so
     * the (issued_at, id) and (gross_total_minor, id) indexes give the order without a sort.
     */
    private fun orderBy(ordering: ReceiptOrdering): String = when (ordering) {
        ReceiptOrdering.NEWEST -> "receipt.issued_at DESC, receipt.id DESC"
        ReceiptOrdering.OLDEST -> "receipt.issued_at ASC, receipt.id ASC"
        ReceiptOrdering.HIGHEST_TOTAL -> "receipt.gross_total_minor DESC, receipt.id DESC"
        ReceiptOrdering.LOWEST_TOTAL -> "receipt.gross_total_minor ASC, receipt.id ASC"
    }

    /** [orderBy] over the union's result columns (a compound SELECT orders by those only). */
    private fun unionOrderBy(ordering: ReceiptOrdering): String = when (ordering) {
        ReceiptOrdering.NEWEST -> "issued_at DESC, id DESC"
        ReceiptOrdering.OLDEST -> "issued_at ASC, id ASC"
        ReceiptOrdering.HIGHEST_TOTAL -> "gross_total_minor DESC, id DESC"
        ReceiptOrdering.LOWEST_TOTAL -> "gross_total_minor ASC, id ASC"
    }

    /** Conditions joined by AND, and their bound values in order. */
    private open class Where {
        private val conditions = mutableListOf<String>()
        private val values = mutableListOf<Any>()

        fun add(condition: String, vararg bound: Any) {
            conditions += condition
            values.addAll(bound)
        }

        fun clause(): String =
            if (conditions.isEmpty()) "" else " WHERE " + conditions.joinToString(" AND ")

        fun args(): List<Any> = values.toList()

        protected fun minor(value: BigDecimal): Long = Fixed.toLong(value, Fixed.MINOR)
    }

    private class Conditions : Where() {
        /** Text in the merchant's name or in a line description. */
        fun text(query: String?) {
            val key = searchKey(query) ?: return
            add("(instr(merchant.normalized_display_name, ?) > 0 OR $ITEM_TEXT)", key, key)
        }

        fun references(filter: ReceiptFilter) {
            filter.merchant?.let { add("receipt.merchant_id = ?", it.id) }
            filter.store?.let { add("receipt.store_id = ?", it.id) }
            filter.category?.let { add(CATEGORY, it.id, it.id) }
            filter.product?.let { add(ITEM_PRODUCT, it.id) }
        }

        /**
         * Days in the household timezone (`issued_local_date`) and totals, both inclusive. A
         * receipt whose day cannot be read is in no range of days ([ReceiptDao.READABLE_DAY]).
         */
        fun ranges(filter: ReceiptFilter) {
            filter.issuedFrom?.let { add("receipt.issued_local_date >= ?", it.toString()) }
            filter.issuedTo?.let { add("receipt.issued_local_date <= ?", it.toString()) }
            if (filter.issuedFrom != null || filter.issuedTo != null) add(ReceiptDao.READABLE_DAY)
            filter.minTotal?.let { add("receipt.gross_total_minor >= ?", minor(it)) }
            filter.maxTotal?.let { add("receipt.gross_total_minor <= ?", minor(it)) }
        }

        fun flags(filter: ReceiptFilter) {
            if (filter.needsReview) add(ITEM_NEEDS_REVIEW)
            // The same answer as the list's mark and the receipt screen (ReceiptWarningFlags).
            if (filter.hasWarnings) add("receipt.has_warnings")
            filter.documentKind?.let { add("receipt.document_kind = ?", it.code) }
            if (filter.hideCancelled) add("receipt.status = 'active'")
        }
    }

    /** The same filters for the manual expenses (they are never cancelled). */
    private class ManualConditions : Where() {
        /** Text in the description, the shop's name or a line's product name. */
        fun text(query: String?) {
            val key = searchKey(query) ?: return
            add(
                "(instr(manual_expense.normalized_description, ?) > 0 " +
                    "OR instr(merchant.normalized_display_name, ?) > 0 OR $MANUAL_LINE_TEXT)",
                key,
                key,
                key,
            )
        }

        /**
         * Its shop; its product; its category, the most particular first, as the statistics
         * attribute it (`AnalyticsDao` `MANUAL_PARTS`): the expense's own, else its shop's
         * default; and each line's product's, else the expense's, else the shop's default. The
         * shop's default never matches an expense (or line) that has a category of its own.
         */
        fun references(filter: ReceiptFilter) {
            filter.merchant?.let { add("manual_expense.merchant_id = ?", it.id) }
            filter.category?.let { add(MANUAL_CATEGORY, it.id, it.id) }
            filter.product?.let { add(MANUAL_LINE_PRODUCT, it.id) }
        }

        /** A day that is not a date is in no range, as for receipts. */
        fun ranges(filter: ReceiptFilter) {
            filter.issuedFrom?.let { add("manual_expense.spent_local_date >= ?", it.toString()) }
            filter.issuedTo?.let { add("manual_expense.spent_local_date <= ?", it.toString()) }
            if (filter.issuedFrom != null || filter.issuedTo != null) {
                add(ManualExpenseDao.READABLE_DAY)
            }
            filter.minTotal?.let { add("manual_expense.amount_minor >= ?", minor(it)) }
            filter.maxTotal?.let { add("manual_expense.amount_minor <= ?", minor(it)) }
        }
    }

    private const val MANUAL_LINE_TEXT = "EXISTS (SELECT 1 FROM manual_expense_item l " +
        "JOIN product p ON p.id = l.product_id " +
        "WHERE l.expense_id = manual_expense.id AND instr(p.normalized_name, ?) > 0)"
    private const val MANUAL_LINE_PRODUCT = "EXISTS (SELECT 1 FROM manual_expense_item l " +
        "WHERE l.expense_id = manual_expense.id AND l.product_id = ?)"
    private const val MANUAL_CATEGORY =
        "(COALESCE(manual_expense.category_id, merchant.default_category_id) = ? " +
            "OR EXISTS (SELECT 1 FROM manual_expense_item l " +
            "JOIN product p ON p.id = l.product_id " +
            "WHERE l.expense_id = manual_expense.id AND COALESCE(p.category_id, " +
            "manual_expense.category_id, merchant.default_category_id) = ?))"

    private fun searchKey(query: String?): String? =
        query?.let(::normalizeText)?.takeIf { it.isNotEmpty() }

    private const val ITEM_TEXT = "EXISTS (SELECT 1 FROM receipt_item i " +
        "WHERE i.receipt_id = receipt.id AND instr(i.normalized_description, ?) > 0)"
    private const val ITEM_CATEGORY = "EXISTS (SELECT 1 FROM receipt_item i " +
        "JOIN product p ON p.id = i.product_id " +
        "WHERE i.receipt_id = receipt.id AND p.category_id = ?)"

    /** A product of the category, or a merchant whose default category it is. */
    private const val CATEGORY = "($ITEM_CATEGORY OR merchant.default_category_id = ?)"
    private const val ITEM_PRODUCT = "EXISTS (SELECT 1 FROM receipt_item i " +
        "WHERE i.receipt_id = receipt.id AND i.product_id = ?)"
    private const val ITEM_NEEDS_REVIEW = "EXISTS (SELECT 1 FROM receipt_item i " +
        "WHERE i.receipt_id = receipt.id AND i.match_status = 'needs_review')"
}
