package io.eksoda.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 8: `receipt.has_warnings`. The column is added as false, then [backfill] works it out for
 * every stored receipt from its stored JSON, which only core:data reads (`ReceiptWarningFlags`).
 * Both run in the migration's transaction.
 */
fun migration7To8(backfill: (SupportSQLiteDatabase) -> Unit): Migration = Migration7To8(backfill)

private class Migration7To8(private val backfill: (SupportSQLiteDatabase) -> Unit) :
    Migration(startVersion = SEVEN, endVersion = EIGHT) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `receipt` ADD COLUMN `has_warnings` INTEGER NOT NULL DEFAULT 0")
        backfill(db)
    }
}

private const val SEVEN = 7
private const val EIGHT = 8
