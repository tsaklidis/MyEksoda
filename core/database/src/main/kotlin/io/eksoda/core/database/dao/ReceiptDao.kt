package io.eksoda.core.database.dao

import androidx.paging.PagingSource
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SimpleSQLiteQuery
import io.eksoda.core.database.entity.CategoryEntity
import io.eksoda.core.database.entity.ManualExpenseEntity
import io.eksoda.core.database.entity.ManualExpenseItemEntity
import io.eksoda.core.database.entity.MerchantEntity
import io.eksoda.core.database.entity.ProductEntity
import io.eksoda.core.database.entity.ReceiptEntity
import io.eksoda.core.database.entity.ReceiptItemEntity
import io.eksoda.core.database.entity.StoreEntity
import kotlinx.coroutines.flow.Flow

/** A receipt with what the lists show next to it. */
data class ReceiptRow(
    @Embedded val receipt: ReceiptEntity,
    @ColumnInfo(name = "merchant_name") val merchantName: String,
    @ColumnInfo(name = "merchant_country") val merchantCountry: String,
    @ColumnInfo(name = "merchant_vat") val merchantVat: String,
    @ColumnInfo(name = "merchant_name_set_by_user") val merchantNameSetByUser: Boolean,
    @ColumnInfo(name = "store_name") val storeName: String?,
    @ColumnInfo(name = "store_street") val storeStreet: String?,
    @ColumnInfo(name = "store_city") val storeCity: String?,
    @ColumnInfo(name = "item_count") val itemCount: Int,
    @ColumnInfo(name = "needs_review") val needsReview: Boolean,
)

/** A receipt's unique columns, for its tombstone's natural key (household sync). */
data class ReceiptKeys(
    val mark: String?,
    @ColumnInfo(name = "issuer_country") val issuerCountry: String,
    @ColumnInfo(name = "issuer_vat") val issuerVat: String,
    val uid: String?,
    @ColumnInfo(name = "source_key") val sourceKey: String?,
)

/**
 * A receipt as the list shows it: only the columns a row needs. The list never loads
 * `source_data`, `validation_warnings` or the `source_url` credential, so pages stay
 * small and the link is not held in list memory; only whether there is one.
 */
data class ReceiptListRow(
    val id: String,
    @ColumnInfo(name = "merchant_id") val merchantId: String,
    @ColumnInfo(name = "store_id") val storeId: String?,
    @ColumnInfo(name = "issued_at") val issuedAt: Long,
    @ColumnInfo(name = "issued_local_date") val issuedLocalDate: String,
    val currency: String,
    @ColumnInfo(name = "gross_total_minor") val grossTotalMinor: Long,
    @ColumnInfo(name = "payment_method") val paymentMethod: String,
    @ColumnInfo(name = "document_kind") val documentKind: String,
    val status: String,
    @ColumnInfo(name = "excluded_from_analytics") val excludedFromAnalytics: Boolean,
    @ColumnInfo(name = "merchant_name") val merchantName: String,
    /** The merchant's own row decides its chain logo (core:engine `merchantBrand`). */
    @ColumnInfo(name = "merchant_country") val merchantCountry: String,
    @ColumnInfo(name = "merchant_vat") val merchantVat: String,
    @ColumnInfo(name = "merchant_name_set_by_user") val merchantNameSetByUser: Boolean,
    @ColumnInfo(name = "store_name") val storeName: String?,
    @ColumnInfo(name = "store_street") val storeStreet: String?,
    @ColumnInfo(name = "store_city") val storeCity: String?,
    @ColumnInfo(name = "item_count") val itemCount: Int,
    @ColumnInfo(name = "needs_review") val needsReview: Boolean,
    /** `receipt.has_warnings`: the same answer as the receipt screen's (schema 8). */
    @ColumnInfo(name = "has_warnings") val hasWarnings: Boolean,
    /** No link on this phone: the receipt came from another phone by household sync. */
    @ColumnInfo(name = "from_other_phone") val fromOtherPhone: Boolean,
    /**
     * The row is an expense entered by hand ([ReceiptDao.MANUAL_LIST_SELECT], schema 10): its
     * description is in `merchant_name`, its shop (if any) in `merchant_id`, the merchant's
     * country and VAT and [shopName], its line count in `item_count`, and the columns below are
     * its own. Receipts have none.
     */
    val manual: Boolean = false,
    @ColumnInfo(name = "category_id") val categoryId: String? = null,
    @ColumnInfo(name = "category_slug") val categorySlug: String? = null,
    @ColumnInfo(name = "category_name") val categoryName: String? = null,
    @ColumnInfo(name = "category_is_system") val categoryIsSystem: Boolean? = null,
    val note: String = "",
    @ColumnInfo(name = "shop_name") val shopName: String? = null,
)

/** A line with its product's name and category slug. */
data class ReceiptItemRow(
    @Embedded val item: ReceiptItemEntity,
    @ColumnInfo(name = "product_name") val productName: String?,
    @ColumnInfo(name = "category_slug") val categorySlug: String?,
)

/** A system category's slug (the UI translates it), else the household category's name. */
private const val CATEGORY_KEY =
    "CASE WHEN category.is_system THEN category.slug ELSE category.name END"

/** A row for a picker: id and name. */
data class OptionRow(val id: String, val name: String)

@Dao
interface ReceiptDao {
    @Insert
    suspend fun insert(receipt: ReceiptEntity)

    @Insert
    suspend fun insertItems(items: List<ReceiptItemEntity>)

    /** `find_existing`: the receipt with the same MARK, (country, VAT, UID) or source key. */
    @Query(
        """SELECT * FROM receipt WHERE (:mark IS NOT NULL AND mark = :mark)
           OR (:uid IS NOT NULL AND issuer_country = :country AND issuer_vat = :vat AND uid = :uid)
           OR (:sourceKey IS NOT NULL AND source_key = :sourceKey) LIMIT 1""",
    )
    suspend fun findExisting(
        mark: String?,
        country: String,
        vat: String,
        uid: String?,
        sourceKey: String?,
    ): ReceiptEntity?

    /**
     * The filtered list; core:data builds the query from [LIST_SELECT] and, unless a filter only
     * receipts can match is set, [MANUAL_LIST_SELECT] (ReceiptQuery).
     */
    @RawQuery(
        observedEntities = [
            ReceiptEntity::class,
            ReceiptItemEntity::class,
            MerchantEntity::class,
            StoreEntity::class,
            ProductEntity::class,
            ManualExpenseEntity::class,
            ManualExpenseItemEntity::class,
            CategoryEntity::class,
        ],
    )
    fun pagingRows(query: SimpleSQLiteQuery): PagingSource<Int, ReceiptListRow>

    /** A short list of rows (Home's latest), built like [pagingRows]' query. */
    @RawQuery(
        observedEntities = [
            ReceiptEntity::class,
            ReceiptItemEntity::class,
            MerchantEntity::class,
            StoreEntity::class,
            ManualExpenseEntity::class,
            ManualExpenseItemEntity::class,
            ProductEntity::class,
            CategoryEntity::class,
        ],
    )
    fun observeRows(query: SimpleSQLiteQuery): Flow<List<ReceiptListRow>>

    @RawQuery(
        observedEntities = [
            ReceiptEntity::class,
            ReceiptItemEntity::class,
            MerchantEntity::class,
            StoreEntity::class,
        ],
    )
    fun observeRow(query: SimpleSQLiteQuery): Flow<ReceiptRow?>

    @Query(
        """SELECT receipt_item.*, product.name AS product_name, $CATEGORY_KEY AS category_slug
           FROM receipt_item LEFT JOIN product ON product.id = receipt_item.product_id
           LEFT JOIN category ON category.id = product.category_id
           WHERE receipt_item.receipt_id = :receiptId ORDER BY receipt_item.line_number""",
    )
    fun observeItems(receiptId: String): Flow<List<ReceiptItemRow>>

    @Query("SELECT source_url FROM receipt WHERE id = :id")
    suspend fun sourceUrl(id: String): String?

    @Query("UPDATE receipt SET user_note = :note, updated_at = :now WHERE id = :id")
    suspend fun setNote(id: String, note: String, now: Long): Int

    @Query(
        "UPDATE receipt SET excluded_from_analytics = :excluded, updated_at = :now WHERE id = :id",
    )
    suspend fun setExcluded(id: String, excluded: Boolean, now: Long): Int

    /** A store of the receipt's own merchant only (or none). */
    @Query(
        """UPDATE receipt SET store_id = :storeId, updated_at = :now WHERE id = :id
           AND (:storeId IS NULL OR EXISTS (SELECT 1 FROM store WHERE store.id = :storeId
           AND store.merchant_id = receipt.merchant_id))""",
    )
    suspend fun setStore(id: String, storeId: String?, now: Long): Int

    @Query("DELETE FROM receipt WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("SELECT mark, issuer_country, issuer_vat, uid, source_key FROM receipt WHERE id = :id")
    suspend fun keys(id: String): ReceiptKeys?

    // --- filter options -------------------------------------------------------------------------

    @Query(
        """SELECT merchant.id AS id, merchant.display_name AS name FROM merchant
           LEFT JOIN receipt ON receipt.merchant_id = merchant.id
           GROUP BY merchant.id ORDER BY COUNT(receipt.id) DESC, merchant.display_name""",
    )
    fun merchantOptions(): Flow<List<OptionRow>>

    @Query(
        """SELECT id, CASE WHEN display_name != '' THEN display_name
           WHEN street != '' THEN street ELSE city END AS name
           FROM store WHERE merchant_id = :merchantId ORDER BY name""",
    )
    fun storeOptions(merchantId: String): Flow<List<OptionRow>>

    /** System categories are returned by slug (the UI translates them), others by name. */
    @Query("SELECT id, $CATEGORY_KEY AS name FROM category ORDER BY is_system DESC, slug")
    fun categoryOptions(): Flow<List<OptionRow>>

    @Query(
        "SELECT id, name FROM product WHERE instr(normalized_name, :key) > 0 ORDER BY name LIMIT 30",
    )
    suspend fun searchProducts(key: String): List<OptionRow>

    // --- restoring saved filters (ids only are saved; names come from here) ----------------------

    @Query("SELECT id, display_name AS name FROM merchant WHERE id = :id")
    suspend fun merchantOption(id: String): OptionRow?

    @Query(
        """SELECT id, CASE WHEN display_name != '' THEN display_name
           WHEN street != '' THEN street ELSE city END AS name
           FROM store WHERE id = :id AND merchant_id = :merchantId""",
    )
    suspend fun storeOption(id: String, merchantId: String): OptionRow?

    @Query("SELECT id, $CATEGORY_KEY AS name FROM category WHERE id = :id")
    suspend fun categoryOption(id: String): OptionRow?

    @Query("SELECT id, name FROM product WHERE id = :id")
    suspend fun productOption(id: String): OptionRow?

    companion object {
        /**
         * The receipt's `issued_local_date` is a date: exactly `YYYY-MM-DD` and a real day.
         * `julianday()` gives NULL for anything else and turns an impossible day (`2026-11-31`)
         * into the next real one, so `date()` of it gives the text back only for a real day
         * (`date()` alone keeps `2026-11-31` as it is). The same rule as core:engine
         * `storedLocalDate` (DamagedDayTest). SQL that ranges over days keeps it, so a damaged day
         * is never counted under a day it does not have (the receipt still lists, with the day of
         * its time, and is marked as damaged).
         */
        const val READABLE_DAY: String =
            "date(julianday(receipt.issued_local_date)) IS receipt.issued_local_date"

        /** What both selects add to the receipt's own columns. */
        const val ROW_EXTRAS: String = """merchant.display_name AS merchant_name,
            merchant.country_code AS merchant_country, merchant.vat_number AS merchant_vat,
            merchant.display_name_set_by_user AS merchant_name_set_by_user,
            store.display_name AS store_name, store.street AS store_street, store.city AS store_city,
            (SELECT COUNT(*) FROM receipt_item i WHERE i.receipt_id = receipt.id) AS item_count,
            EXISTS (SELECT 1 FROM receipt_item i WHERE i.receipt_id = receipt.id
                AND i.match_status = 'needs_review') AS needs_review
            FROM receipt JOIN merchant ON merchant.id = receipt.merchant_id
            LEFT JOIN store ON store.id = receipt.store_id"""

        /** The columns of [ReceiptRow] (one receipt, the detail); a WHERE is appended. */
        const val ROW_SELECT: String = "SELECT receipt.*, $ROW_EXTRAS"

        /** The columns of [ReceiptListRow]; filters and ordering are appended. */
        const val LIST_SELECT: String = """SELECT receipt.id AS id,
            receipt.merchant_id AS merchant_id, receipt.store_id AS store_id,
            receipt.issued_at AS issued_at, receipt.issued_local_date AS issued_local_date,
            receipt.currency AS currency, receipt.gross_total_minor AS gross_total_minor,
            receipt.payment_method AS payment_method, receipt.document_kind AS document_kind,
            receipt.status AS status, receipt.excluded_from_analytics AS excluded_from_analytics,
            receipt.has_warnings AS has_warnings,
            (receipt.source_url IS NULL) AS from_other_phone,
            0 AS manual, NULL AS category_id, NULL AS category_slug, NULL AS category_name,
            NULL AS category_is_system, '' AS note, NULL AS shop_name,
            $ROW_EXTRAS"""

        /**
         * Expenses entered by hand as [ReceiptListRow]s, column for column in [LIST_SELECT]'s
         * order, so the two can be one list (`UNION ALL`): the description where the merchant's
         * name is (the shop's in `shop_name`), the day and time where the receipt's are. The shop
         * is joined as `merchant`, like the receipt's. Filters are appended.
         */
        const val MANUAL_LIST_SELECT: String = """SELECT manual_expense.id AS id,
            COALESCE(manual_expense.merchant_id, '') AS merchant_id, NULL AS store_id,
            manual_expense.spent_at AS issued_at,
            manual_expense.spent_local_date AS issued_local_date,
            manual_expense.currency AS currency, manual_expense.amount_minor AS gross_total_minor,
            manual_expense.payment_method AS payment_method, 'sale' AS document_kind,
            'active' AS status,
            manual_expense.excluded_from_analytics AS excluded_from_analytics,
            0 AS has_warnings, 0 AS from_other_phone,
            1 AS manual, manual_expense.category_id AS category_id,
            category.slug AS category_slug, category.name AS category_name,
            category.is_system AS category_is_system, manual_expense.note AS note,
            merchant.display_name AS shop_name,
            manual_expense.description AS merchant_name,
            COALESCE(merchant.country_code, '') AS merchant_country,
            COALESCE(merchant.vat_number, '') AS merchant_vat,
            COALESCE(merchant.display_name_set_by_user, 0) AS merchant_name_set_by_user,
            NULL AS store_name, NULL AS store_street, NULL AS store_city,
            (SELECT COUNT(*) FROM manual_expense_item l WHERE l.expense_id = manual_expense.id)
                AS item_count,
            0 AS needs_review
            FROM manual_expense LEFT JOIN category ON category.id = manual_expense.category_id
            LEFT JOIN merchant ON merchant.id = manual_expense.merchant_id"""
    }
}
