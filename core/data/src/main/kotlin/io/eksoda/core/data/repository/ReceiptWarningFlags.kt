package io.eksoda.core.data.repository

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * `receipt.has_warnings`: whether the receipt screen shows a warning, so the list's mark and its
 * "has warnings" filter give the same answer as the screen. That answer needs the stored JSON
 * read the way the screen reads it ([StoredReceiptData]), which SQL cannot do, so it is worked
 * out here and stored whenever a row is written: on import (Persister), for every receipt a sync
 * merge writes (SnapshotStore), after a restore (BackupArchive) and once for the receipts already
 * stored (the 7 → 8 migration). The column is local to the phone: never synced.
 */
internal object ReceiptWarningFlags {
    const val COLUMN = "has_warnings"

    /** Whether a receipt with these stored values has a warning. */
    fun of(sourceData: String, validationWarnings: String, issuedLocalDate: String): Boolean =
        // The currency only labels amounts, which the answer does not depend on.
        StoredReceiptData(sourceData, validationWarnings, issuedLocalDate, currency = "")
            .warnings.isNotEmpty()

    /**
     * Works the flag out again for every stored receipt and writes it where it changed, so
     * unchanged rows do not wake the lists. Run it in the transaction that wrote the rows.
     */
    fun refreshAll(db: SupportSQLiteDatabase) {
        val changed = mutableMapOf<String, Boolean>()
        db.query(
            "SELECT id, source_data, validation_warnings, issued_local_date, $COLUMN FROM receipt",
        ).use { cursor ->
            fun text(column: String) = cursor.getString(cursor.getColumnIndexOrThrow(column))
            while (cursor.moveToNext()) {
                val flag = of(
                    text("source_data"),
                    text("validation_warnings"),
                    text("issued_local_date"),
                )
                if (flag != (text(COLUMN) != "0")) changed[text("id")] = flag
            }
        }
        changed.forEach { (id, flag) ->
            db.execSQL(
                "UPDATE receipt SET $COLUMN = ? WHERE id = ?",
                arrayOf<Any>(if (flag) 1 else 0, id),
            )
        }
    }
}
