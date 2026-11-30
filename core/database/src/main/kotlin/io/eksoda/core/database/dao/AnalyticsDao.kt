package io.eksoda.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query

// Spending analytics as SQL. Every query
// counts the *included* receipts: active, not excluded, in the household's currency, issued in
// [start, end] (local dates, YYYY-MM-DD, both inclusive). Credit notes count as negative.

/** Totals of the included receipts, and the count of receipts in other currencies. */
data class TotalsRow(
    @ColumnInfo(name = "spending_minor") val spendingMinor: Long,
    @ColumnInfo(name = "receipt_count") val receiptCount: Int,
    @ColumnInfo(name = "sales_count") val salesCount: Int,
    @ColumnInfo(name = "sales_total_minor") val salesTotalMinor: Long,
    @ColumnInfo(name = "credit_notes_minor") val creditNotesMinor: Long,
    @ColumnInfo(name = "other_currency_receipts") val otherCurrencyReceipts: Int,
)

/** Signed line totals by line type and category (product, else merchant default). */
data class CategoryLineRow(
    @ColumnInfo(name = "line_type") val lineType: String,
    @ColumnInfo(name = "category_id") val categoryId: String?,
    @ColumnInfo(name = "total_minor") val totalMinor: Long,
)

/** A signed total per merchant default category (null: the merchant has none). */
data class DefaultCategoryTotalRow(
    @ColumnInfo(name = "default_category_id") val defaultCategoryId: String?,
    @ColumnInfo(name = "total_minor") val totalMinor: Long,
)

/** A signed total for one key (a month "YYYY-MM" or a day "YYYY-MM-DD"). */
data class KeyTotalRow(
    @ColumnInfo(name = "period_key") val key: String,
    @ColumnInfo(name = "total_minor") val totalMinor: Long,
    val receipts: Int,
)

/** `spending_by_merchant`. */
data class MerchantTotalRow(
    @ColumnInfo(name = "merchant_id") val merchantId: String,
    @ColumnInfo(name = "merchant_name") val merchantName: String,
    @ColumnInfo(name = "total_minor") val totalMinor: Long,
    val receipts: Int,
)

/** `top_products`: over the PRICE_HISTORY lines of the included receipts. */
data class TopProductRow(
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "product_name") val productName: String,
    val receipts: Int,
    @ColumnInfo(name = "spend_minor") val spendMinor: Long,
)

/** One category's product lines by product; lines with no product by their text. */
data class CategoryProductRow(
    @ColumnInfo(name = "product_id") val productId: String?,
    val name: String,
    val receipts: Int,
    @ColumnInfo(name = "total_minor") val totalMinor: Long,
)

/** An included receipt paid in several ways: its payments are in its stored data. */
data class MixedPaymentRow(
    @ColumnInfo(name = "document_kind") val documentKind: String,
    @ColumnInfo(name = "source_data") val sourceData: String,
)

/** The expenses entered by hand in a period: their total and number, by currency. */
data class ManualTotalsRow(
    @ColumnInfo(name = "spending_minor") val spendingMinor: Long,
    val expenses: Int,
    @ColumnInfo(name = "other_currency_expenses") val otherCurrencyExpenses: Int,
)

/** The expenses entered by hand in one category. */
data class ManualCategoryRow(
    @ColumnInfo(name = "total_minor") val totalMinor: Long,
    val expenses: Int,
)

/** Counted in a period: active, not excluded, and on a day of it (a damaged day is on none). */
private const val INCLUDED = """receipt.status = 'active' AND receipt.excluded_from_analytics = 0
    AND receipt.issued_local_date >= :start AND receipt.issued_local_date <= :end
    AND ${ReceiptDao.READABLE_DAY}"""
private const val OWN = "receipt.currency = :currency"
private const val SIGNED_TOTAL =
    "CASE WHEN receipt.document_kind = 'credit_note' THEN -receipt.gross_total_minor " +
        "ELSE receipt.gross_total_minor END"
private const val SIGNED_LINE =
    "CASE WHEN receipt.document_kind = 'credit_note' THEN -receipt_item.gross_amount_minor " +
        "ELSE receipt_item.gross_amount_minor END"

/**
 * A product line of category :categoryId (its product's category, else the merchant default);
 * with a null :categoryId, a line with neither (the uncategorized bucket). `IS` matches both.
 */
private const val LINE_IN_CATEGORY = """receipt_item.line_type = 'product'
    AND COALESCE(product.category_id, merchant.default_category_id) IS :categoryId"""

/**
 * A manual expense counted in a period, like [INCLUDED]: not excluded, and on a day of it (a day
 * that is not a date, from a damaged copy, is on none, as for receipts).
 */
private const val MANUAL_INCLUDED = """manual_expense.excluded_from_analytics = 0
    AND manual_expense.spent_local_date >= :start AND manual_expense.spent_local_date <= :end
    AND ${ManualExpenseDao.READABLE_DAY}"""
private const val MANUAL_OWN = "manual_expense.currency = :currency"

/**
 * The included manual expenses in parts, each with its category: every line under its product's
 * category, else the expense's, else its shop's default; and what the lines do not cover (the
 * whole expense when it has none) under the expense's category, else its shop's default. The
 * parts add up to the expenses' amounts even if a damaged copy's lines do not.
 */
private const val MANUAL_PARTS = """SELECT manual_expense.id AS expense_id,
        COALESCE(manual_expense.category_id, merchant.default_category_id) AS category_id,
        manual_expense.amount_minor - COALESCE((SELECT SUM(i.amount_minor)
            FROM manual_expense_item AS i WHERE i.expense_id = manual_expense.id), 0)
            AS amount_minor
    FROM manual_expense LEFT JOIN merchant ON merchant.id = manual_expense.merchant_id
    WHERE $MANUAL_INCLUDED AND $MANUAL_OWN
    UNION ALL
    SELECT manual_expense.id,
        COALESCE(product.category_id, manual_expense.category_id,
            merchant.default_category_id),
        line.amount_minor
    FROM manual_expense_item AS line
    JOIN manual_expense ON manual_expense.id = line.expense_id
    JOIN product ON product.id = line.product_id
    LEFT JOIN merchant ON merchant.id = manual_expense.merchant_id
    WHERE $MANUAL_INCLUDED AND $MANUAL_OWN"""

/** The lines of the included receipts, with their merchant and product. */
private const val LINES = """receipt_item
    JOIN receipt ON receipt.id = receipt_item.receipt_id
    JOIN merchant ON merchant.id = receipt.merchant_id
    LEFT JOIN product ON product.id = receipt_item.product_id"""

@Dao
interface AnalyticsDao {
    @Query(
        """SELECT
            COALESCE(SUM(CASE WHEN $OWN THEN $SIGNED_TOTAL END), 0) AS spending_minor,
            COUNT(CASE WHEN $OWN THEN 1 END) AS receipt_count,
            COUNT(CASE WHEN $OWN AND receipt.document_kind = 'sale' THEN 1 END) AS sales_count,
            COALESCE(SUM(CASE WHEN $OWN AND receipt.document_kind = 'sale'
                THEN receipt.gross_total_minor END), 0) AS sales_total_minor,
            COALESCE(SUM(CASE WHEN $OWN AND receipt.document_kind = 'credit_note'
                THEN receipt.gross_total_minor END), 0) AS credit_notes_minor,
            COUNT(CASE WHEN receipt.currency != :currency THEN 1 END) AS other_currency_receipts
           FROM receipt WHERE $INCLUDED""",
    )
    suspend fun totals(start: String, end: String, currency: String): TotalsRow

    /** Line totals: a product line's category is its product's, else the merchant default. */
    @Query(
        """SELECT receipt_item.line_type AS line_type,
            CASE WHEN receipt_item.line_type = 'product'
                THEN COALESCE(product.category_id, merchant.default_category_id) END AS category_id,
            SUM($SIGNED_LINE) AS total_minor
           FROM receipt_item
           JOIN receipt ON receipt.id = receipt_item.receipt_id
           JOIN merchant ON merchant.id = receipt.merchant_id
           LEFT JOIN product ON product.id = receipt_item.product_id
           WHERE $INCLUDED AND $OWN
           GROUP BY 1, 2""",
    )
    suspend fun categoryLines(start: String, end: String, currency: String): List<CategoryLineRow>

    /** Receipt totals by their merchant's default category. */
    @Query(
        """SELECT merchant.default_category_id AS default_category_id,
            SUM($SIGNED_TOTAL) AS total_minor
           FROM receipt JOIN merchant ON merchant.id = receipt.merchant_id
           WHERE $INCLUDED AND $OWN
           GROUP BY 1""",
    )
    suspend fun receiptTotalsByDefaultCategory(
        start: String,
        end: String,
        currency: String,
    ): List<DefaultCategoryTotalRow>

    /** Line totals by their receipt's merchant default category (for the remainders). */
    @Query(
        """SELECT merchant.default_category_id AS default_category_id,
            SUM($SIGNED_LINE) AS total_minor
           FROM receipt_item
           JOIN receipt ON receipt.id = receipt_item.receipt_id
           JOIN merchant ON merchant.id = receipt.merchant_id
           WHERE $INCLUDED AND $OWN
           GROUP BY 1""",
    )
    suspend fun lineTotalsByDefaultCategory(
        start: String,
        end: String,
        currency: String,
    ): List<DefaultCategoryTotalRow>

    @Query(
        """SELECT substr(receipt.issued_local_date, 1, 7) AS period_key,
            SUM($SIGNED_TOTAL) AS total_minor, COUNT(*) AS receipts
           FROM receipt WHERE $INCLUDED AND $OWN
           GROUP BY 1 ORDER BY 1""",
    )
    suspend fun monthTotals(start: String, end: String, currency: String): List<KeyTotalRow>

    @Query(
        """SELECT receipt.issued_local_date AS period_key,
            SUM($SIGNED_TOTAL) AS total_minor, COUNT(*) AS receipts
           FROM receipt WHERE $INCLUDED AND $OWN
           GROUP BY 1 ORDER BY 1""",
    )
    suspend fun dayTotals(start: String, end: String, currency: String): List<KeyTotalRow>

    @Query(
        """SELECT merchant.id AS merchant_id, merchant.display_name AS merchant_name,
            SUM($SIGNED_TOTAL) AS total_minor, COUNT(*) AS receipts
           FROM receipt JOIN merchant ON merchant.id = receipt.merchant_id
           WHERE $INCLUDED AND $OWN
           GROUP BY merchant.id ORDER BY total_minor DESC, merchant.display_name""",
    )
    suspend fun merchantTotals(start: String, end: String, currency: String): List<MerchantTotalRow>

    /**
     * The receipts' price-history lines and the included manual expenses' lines with a price;
     * `receipts` counts the receipts and manual expenses the product was on. [byCount]: by that
     * number; else by spend.
     */
    @Query(
        """SELECT product.id AS product_id, product.name AS product_name,
            COUNT(DISTINCT bought.owner_id) AS receipts,
            SUM(bought.amount_minor) AS spend_minor
           FROM (
               SELECT receipt_item.product_id AS product_id,
                   receipt_item.receipt_id AS owner_id,
                   receipt_item.gross_amount_minor AS amount_minor
               FROM receipt_item JOIN receipt ON receipt.id = receipt_item.receipt_id
               WHERE $INCLUDED AND $OWN
                 AND receipt_item.line_type = 'product'
                 AND receipt_item.normalized_unit_price_e4 IS NOT NULL
                 AND receipt_item.quantity_e4 > 0 AND receipt_item.gross_amount_minor > 0
                 AND receipt.document_kind = 'sale'
               UNION ALL
               SELECT line.product_id, line.expense_id, line.amount_minor
               FROM manual_expense_item AS line
               JOIN manual_expense ON manual_expense.id = line.expense_id
               WHERE $MANUAL_INCLUDED AND $MANUAL_OWN
                 AND line.normalized_unit_price_e4 IS NOT NULL
           ) AS bought
           JOIN product ON product.id = bought.product_id
           GROUP BY product.id
           ORDER BY CASE WHEN :byCount THEN COUNT(DISTINCT bought.owner_id)
                ELSE SUM(bought.amount_minor) END DESC, product.name
           LIMIT :limit""",
    )
    suspend fun topProducts(
        start: String,
        end: String,
        currency: String,
        byCount: Boolean,
        limit: Int,
    ): List<TopProductRow>

    // One category (core:engine `categoryShopTotals`): its product lines, plus what the receipts
    // of merchants whose default category it is hold beyond their lines, like `categoryLines`,
    // `receiptTotalsByDefaultCategory` and `lineTotalsByDefaultCategory` count it.

    /** The category's product lines by product, largest first; products that net 0 left out. */
    @Query(
        """SELECT receipt_item.product_id AS product_id,
            COALESCE(product.name, receipt_item.description) AS name,
            COUNT(DISTINCT receipt_item.receipt_id) AS receipts,
            SUM($SIGNED_LINE) AS total_minor
           FROM $LINES
           WHERE $INCLUDED AND $OWN AND $LINE_IN_CATEGORY
           GROUP BY COALESCE(receipt_item.product_id, receipt_item.normalized_description)
           HAVING total_minor != 0
           ORDER BY total_minor DESC, name""",
    )
    suspend fun categoryProducts(
        categoryId: String?,
        start: String,
        end: String,
        currency: String,
    ): List<CategoryProductRow>

    /** The category's product lines by merchant. */
    @Query(
        """SELECT merchant.id AS merchant_id, merchant.display_name AS merchant_name,
            SUM($SIGNED_LINE) AS total_minor, COUNT(DISTINCT receipt.id) AS receipts
           FROM $LINES
           WHERE $INCLUDED AND $OWN AND $LINE_IN_CATEGORY
           GROUP BY merchant.id""",
    )
    suspend fun categoryLinesByMerchant(
        categoryId: String?,
        start: String,
        end: String,
        currency: String,
    ): List<MerchantTotalRow>

    /**
     * For merchants whose default category is :categoryId: their receipts' totals minus all their
     * lines (receipts without items, rounding), signed, by merchant.
     */
    @Query(
        """SELECT merchant.id AS merchant_id, merchant.display_name AS merchant_name,
            SUM(CASE WHEN receipt.document_kind = 'credit_note' THEN -1 ELSE 1 END *
                (receipt.gross_total_minor - (SELECT COALESCE(SUM(item.gross_amount_minor), 0)
                    FROM receipt_item AS item WHERE item.receipt_id = receipt.id))) AS total_minor,
            COUNT(*) AS receipts
           FROM receipt JOIN merchant ON merchant.id = receipt.merchant_id
           WHERE $INCLUDED AND $OWN AND merchant.default_category_id = :categoryId
           GROUP BY merchant.id""",
    )
    suspend fun categoryRemaindersByMerchant(
        categoryId: String,
        start: String,
        end: String,
        currency: String,
    ): List<MerchantTotalRow>

    /** `needs_review_count`: lines (not receipts) waiting to be matched. */
    @Query("SELECT COUNT(*) FROM receipt_item WHERE match_status = 'needs_review'")
    suspend fun needsReviewCount(): Int

    /** Signed totals of the included receipts paid only by card or bank payment. */
    @Query(
        """SELECT COALESCE(SUM($SIGNED_TOTAL), 0) FROM receipt
           WHERE $INCLUDED AND $OWN AND receipt.payment_method IN ('card', 'bank')""",
    )
    suspend fun electronicTotal(start: String, end: String, currency: String): Long

    /** The included receipts paid in several ways (rare), for their card and bank parts. */
    @Query(
        """SELECT receipt.document_kind AS document_kind, receipt.source_data AS source_data
           FROM receipt WHERE $INCLUDED AND $OWN AND receipt.payment_method = 'mixed'""",
    )
    suspend fun mixedPayments(start: String, end: String, currency: String): List<MixedPaymentRow>

    // Expenses entered by hand (schema 10), counted next to the receipts: never as receipt lines,
    // at a merchant or for a product. core:data adds them to the receipts' figures.

    @Query(
        """SELECT COALESCE(SUM(CASE WHEN $MANUAL_OWN THEN amount_minor END), 0) AS spending_minor,
            COUNT(CASE WHEN $MANUAL_OWN THEN 1 END) AS expenses,
            COUNT(CASE WHEN manual_expense.currency != :currency THEN 1 END)
                AS other_currency_expenses
           FROM manual_expense WHERE $MANUAL_INCLUDED""",
    )
    suspend fun manualTotals(start: String, end: String, currency: String): ManualTotalsRow

    /** By category ([MANUAL_PARTS]; null: none), as [DefaultCategoryTotalRow]s. */
    @Query(
        """SELECT category_id AS default_category_id, SUM(amount_minor) AS total_minor
           FROM ($MANUAL_PARTS) GROUP BY 1""",
    )
    suspend fun manualByCategory(
        start: String,
        end: String,
        currency: String,
    ): List<DefaultCategoryTotalRow>

    /**
     * Their parts ([MANUAL_PARTS]) in category :categoryId; with a null one, those without a
     * category (`IS`). `expenses` counts the expenses with a part there.
     */
    @Query(
        """SELECT COALESCE(SUM(amount_minor), 0) AS total_minor,
            COUNT(DISTINCT expense_id) AS expenses
           FROM ($MANUAL_PARTS) WHERE category_id IS :categoryId AND amount_minor != 0""",
    )
    suspend fun manualInCategory(
        categoryId: String?,
        start: String,
        end: String,
        currency: String,
    ): ManualCategoryRow

    @Query(
        """SELECT substr(spent_local_date, 1, 7) AS period_key,
            SUM(amount_minor) AS total_minor, COUNT(*) AS receipts
           FROM manual_expense WHERE $MANUAL_INCLUDED AND $MANUAL_OWN
           GROUP BY 1 ORDER BY 1""",
    )
    suspend fun manualMonthTotals(start: String, end: String, currency: String): List<KeyTotalRow>

    @Query(
        """SELECT spent_local_date AS period_key,
            SUM(amount_minor) AS total_minor, COUNT(*) AS receipts
           FROM manual_expense WHERE $MANUAL_INCLUDED AND $MANUAL_OWN
           GROUP BY 1 ORDER BY 1""",
    )
    suspend fun manualDayTotals(start: String, end: String, currency: String): List<KeyTotalRow>

    /** Those at one of the household's shops, by shop (spending by merchant). */
    @Query(
        """SELECT merchant.id AS merchant_id, merchant.display_name AS merchant_name,
            SUM(manual_expense.amount_minor) AS total_minor, COUNT(*) AS receipts
           FROM manual_expense JOIN merchant ON merchant.id = manual_expense.merchant_id
           WHERE $MANUAL_INCLUDED AND $MANUAL_OWN
           GROUP BY merchant.id""",
    )
    suspend fun manualMerchantTotals(
        start: String,
        end: String,
        currency: String,
    ): List<MerchantTotalRow>

    /** Paid by card or bank payment: they count to the e-payment goal like receipts. */
    @Query(
        """SELECT COALESCE(SUM(amount_minor), 0) FROM manual_expense
           WHERE $MANUAL_INCLUDED AND $MANUAL_OWN AND payment_method IN ('card', 'bank')""",
    )
    suspend fun manualElectronicTotal(start: String, end: String, currency: String): Long
}
