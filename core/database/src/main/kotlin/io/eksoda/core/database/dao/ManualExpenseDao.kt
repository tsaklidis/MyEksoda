package io.eksoda.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import io.eksoda.core.database.entity.ManualExpenseEntity
import io.eksoda.core.database.entity.ManualExpenseItemEntity
import kotlinx.coroutines.flow.Flow

/** A manual expense with its category's and shop's names (null when it has none). */
data class ManualExpenseRow(
    @Embedded val expense: ManualExpenseEntity,
    @ColumnInfo(name = "category_slug") val categorySlug: String?,
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "category_is_system") val categoryIsSystem: Boolean?,
    @ColumnInfo(name = "merchant_name") val merchantName: String?,
    /** The shop's own row decides its chain logo (core:engine `merchantBrand`). */
    @ColumnInfo(name = "merchant_country") val merchantCountry: String?,
    @ColumnInfo(name = "merchant_vat") val merchantVat: String?,
    @ColumnInfo(name = "merchant_name_set_by_user") val merchantNameSetByUser: Boolean?,
)

/** A line with its product's name. */
data class ManualExpenseItemRow(
    @Embedded val item: ManualExpenseItemEntity,
    @ColumnInfo(name = "product_name") val productName: String,
)

/** Expenses entered by hand and their lines (schema 10). Their analytics are in [AnalyticsDao]. */
@Dao
interface ManualExpenseDao {
    @Insert
    suspend fun insert(expense: ManualExpenseEntity)

    @Update
    suspend fun update(expense: ManualExpenseEntity): Int

    @Query("SELECT * FROM manual_expense WHERE id = :id")
    suspend fun get(id: String): ManualExpenseEntity?

    @Query(
        """SELECT manual_expense.*, category.slug AS category_slug,
            category.name AS category_name, category.is_system AS category_is_system,
            merchant.display_name AS merchant_name, merchant.country_code AS merchant_country,
            merchant.vat_number AS merchant_vat,
            merchant.display_name_set_by_user AS merchant_name_set_by_user
           FROM manual_expense LEFT JOIN category ON category.id = manual_expense.category_id
           LEFT JOIN merchant ON merchant.id = manual_expense.merchant_id
           WHERE manual_expense.id = :id""",
    )
    fun observe(id: String): Flow<ManualExpenseRow?>

    @Query(
        """UPDATE manual_expense SET excluded_from_analytics = :excluded, updated_at = :now
           WHERE id = :id""",
    )
    suspend fun setExcluded(id: String, excluded: Boolean, now: Long): Int

    @Query("DELETE FROM manual_expense WHERE id = :id")
    suspend fun delete(id: String): Int

    // --- lines ------------------------------------------------------------------------------

    @Query(
        """SELECT manual_expense_item.*, product.name AS product_name
           FROM manual_expense_item JOIN product ON product.id = manual_expense_item.product_id
           WHERE manual_expense_item.expense_id = :expenseId
           ORDER BY manual_expense_item.line_number""",
    )
    fun observeItems(expenseId: String): Flow<List<ManualExpenseItemRow>>

    @Query("SELECT * FROM manual_expense_item WHERE expense_id = :expenseId ORDER BY line_number")
    suspend fun items(expenseId: String): List<ManualExpenseItemEntity>

    /** The lines of [productIds] (a product merged, or its package changed). */
    @Query("SELECT * FROM manual_expense_item WHERE product_id IN (:productIds)")
    suspend fun itemsOf(productIds: List<String>): List<ManualExpenseItemEntity>

    @Insert
    suspend fun insertItems(items: List<ManualExpenseItemEntity>)

    @Update
    suspend fun updateItems(items: List<ManualExpenseItemEntity>)

    @Query("DELETE FROM manual_expense_item WHERE id IN (:ids)")
    suspend fun deleteItems(ids: List<String>): Int

    companion object {
        /**
         * The expense's `spent_local_date` is a real date: [ReceiptDao.READABLE_DAY]'s rule for
         * this table. SQL that ranges over days keeps it (the list's date filters, the
         * statistics), so a day that is not a date is in no range.
         */
        const val READABLE_DAY: String =
            "date(julianday(manual_expense.spent_local_date)) IS manual_expense.spent_local_date"
    }
}
