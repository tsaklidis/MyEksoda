package io.eksoda.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import io.eksoda.core.database.entity.ManualExpenseEntity
import kotlinx.coroutines.flow.Flow

/** A manual expense with its category's name (null when it has none). */
data class ManualExpenseRow(
    @Embedded val expense: ManualExpenseEntity,
    @ColumnInfo(name = "category_slug") val categorySlug: String?,
    @ColumnInfo(name = "category_name") val categoryName: String?,
    @ColumnInfo(name = "category_is_system") val categoryIsSystem: Boolean?,
)

/** Expenses entered by hand (schema 10). Their analytics are in [AnalyticsDao]. */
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
            category.name AS category_name, category.is_system AS category_is_system
           FROM manual_expense LEFT JOIN category ON category.id = manual_expense.category_id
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
