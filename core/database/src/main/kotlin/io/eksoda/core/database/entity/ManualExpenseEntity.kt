package io.eksoda.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * An expense entered by hand, for a purchase without a receipt (schema 10). Not a receipt: no
 * merchant, provider, document or lines, so nothing here takes part in receipt identity,
 * duplicates, merchants or product prices. Synced and backed up like the receipts.
 */
@Entity(
    tableName = "manual_expense",
    indices = [
        // (x, id) match the receipt list's orderings, like the receipt's own indexes.
        Index(value = ["spent_at", "id"]),
        Index(value = ["amount_minor", "id"]),
        Index("spent_local_date"),
        Index("category_id"),
    ],
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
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
    /** Above 0. */
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    /** cash | card | bank | other */
    @ColumnInfo(name = "payment_method") val paymentMethod: String,
    @ColumnInfo(name = "category_id") val categoryId: String?,
    /** Optional free text: the shop, or what was bought. */
    val description: String,
    /** `normalizeText(description)`, for search. */
    @ColumnInfo(name = "normalized_description") val normalizedDescription: String,
    val note: String,
    @ColumnInfo(name = "excluded_from_analytics") val excludedFromAnalytics: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
