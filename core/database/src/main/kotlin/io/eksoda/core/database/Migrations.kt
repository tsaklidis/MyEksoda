package io.eksoda.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 8: `receipt.has_warnings`, seeded from the stored warnings alone. SQL only, so opening the
 * database never depends on reading any receipt's JSON; core:data `ReceiptWarningRefresh` then
 * works every receipt out in full at the first start, damage included.
 */
val MIGRATION_7_8: Migration = object : Migration(SEVEN, EIGHT) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `receipt` ADD COLUMN `has_warnings` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE `receipt` SET `has_warnings` = (`validation_warnings` != '[]')")
    }
}

private const val SEVEN = 7
private const val EIGHT = 8
