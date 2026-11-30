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

/**
 * 9: `import_job.requested_at`, when the user last asked for the import. Seeded with the job's
 * last change, the latest the request can have been: a receipt deleted before that may still be
 * brought back by the job, as before 9, but one asked for again is never ignored.
 */
val MIGRATION_8_9: Migration = object : Migration(EIGHT, NINE) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `import_job` ADD COLUMN `requested_at` INTEGER")
        db.execSQL("UPDATE `import_job` SET `requested_at` = `updated_at`")
    }
}

private const val SEVEN = 7
private const val EIGHT = 8
private const val NINE = 9
