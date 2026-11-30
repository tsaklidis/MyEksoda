package io.eksoda.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * An expense entered by hand, for a purchase without a receipt to scan (schema 10). Not a
 * receipt: no provider, document or receipt identity, so nothing here takes part in duplicates.
 * It may name one of the household's shops ([merchantId]) and have lines
 * ([ManualExpenseItemEntity]); with lines, [amountMinor] is their sum. Synced and backed up like
 * the receipts.
 */
@Entity(
    tableName = "manual_expense",
    indices = [
        // (x, id) match the receipt list's orderings, like the receipt's own indexes.
        Index(value = ["spent_at", "id"]),
        Index(value = ["amount_minor", "id"]),
        Index("spent_local_date"),
        Index("category_id"),
        Index("merchant_id"),
    ],
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = MerchantEntity::class,
            parentColumns = ["id"],
            childColumns = ["merchant_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
)
data class ManualExpenseEntity(
    @PrimaryKey val id: String,
    /** The day chosen at the time of day it was entered (core:engine `ManualExpenses.spentAt`). */
    @ColumnInfo(name = "spent_at") val spentAt: Long,
    /** YYYY-MM-DD in the household timezone: the day it counts for. */
    @ColumnInfo(name = "spent_local_date") val spentLocalDate: String,
    val currency: String,
    /** Above 0; with lines, their sum. */
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    /** cash | card | bank | other */
    @ColumnInfo(name = "payment_method") val paymentMethod: String,
    /** The expense's category; a line's product category wins over it. */
    @ColumnInfo(name = "category_id") val categoryId: String?,
    /** One of the household's shops, or none (a shop it never scanned is the description). */
    @ColumnInfo(name = "merchant_id") val merchantId: String? = null,
    /** Optional free text: the shop, or what was bought. */
    val description: String,
    /** `normalizeText(description)`, for search. */
    @ColumnInfo(name = "normalized_description") val normalizedDescription: String,
    val note: String,
    @ColumnInfo(name = "excluded_from_analytics") val excludedFromAnalytics: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * A line of a manual expense (schema 10): a product, its quantity and what it cost. The
 * normalized columns are a receipt line's (`ReceiptItemEntity`), worked out the same way from
 * the product's package, so the line is a price in the product's history. The ids stay when an
 * expense is changed (lines are updated in place), so household sync sees edits, not new lines.
 */
@Entity(
    tableName = "manual_expense_item",
    indices = [
        Index(value = ["expense_id", "line_number"], unique = true),
        Index("product_id"),
    ],
    foreignKeys = [
        ForeignKey(
            entity = ManualExpenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["expense_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ProductEntity::class,
            parentColumns = ["id"],
            childColumns = ["product_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
)
data class ManualExpenseItemEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "expense_id") val expenseId: String,
    /** 1, 2, … in the order entered. */
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "quantity_e4") val quantityE4: Long,
    /** piece | kg | l */
    val unit: String,
    /** The line's total, above 0. */
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "normalized_quantity_e6") val normalizedQuantityE6: Long?,
    @ColumnInfo(name = "normalized_unit") val normalizedUnit: String?,
    @ColumnInfo(name = "normalized_unit_price_e4") val normalizedUnitPriceE4: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
