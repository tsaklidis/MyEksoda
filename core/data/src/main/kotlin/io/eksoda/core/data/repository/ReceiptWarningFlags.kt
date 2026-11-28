package io.eksoda.core.data.repository

import android.database.sqlite.SQLiteException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.sqlite.db.SupportSQLiteDatabase
import io.eksoda.core.data.db.WriteCoordinator
import io.eksoda.core.database.EksodaDatabase
import io.eksoda.engine.persist.StoredReceipt
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * `receipt.has_warnings`: whether the receipt screen shows a warning, so the list's mark and its
 * "has warnings" filter give the same answer as the screen. That answer needs the stored JSON
 * read the way the screen reads it (core:engine [StoredReceipt]), which SQL cannot do, so it is
 * worked out here and stored when a row is written: on import (Persister: the parser's issues),
 * for each receipt a sync merge writes with new data (SnapshotStore) and after a restore
 * (BackupArchive). The 7 → 8 migration seeds it from the stored warnings alone, and
 * [ReceiptWarningRefresh] works every receipt out again at the first start under each version of
 * the rules ([StoredReceipt.RULES]). The column is local to the phone: never synced.
 */
internal object ReceiptWarningFlags {
    const val COLUMN = "has_warnings"

    /** The columns the flag follows from: a write that leaves them as stored keeps the flag. */
    val SOURCES = listOf("source_data", "validation_warnings", "issued_local_date")

    /** Whether a receipt with these stored values has a warning. */
    fun of(sourceData: String, validationWarnings: String, issuedLocalDate: String): Boolean =
        StoredReceipt(sourceData, validationWarnings, issuedLocalDate).hasWarnings

    /**
     * Works the flag out again for every stored receipt and writes it where it changed, so
     * unchanged rows do not wake the lists. Run it in the transaction that wrote the rows. One
     * row at a time, so one row that cannot even be read never stops the others.
     */
    fun refreshAll(db: SupportSQLiteDatabase) {
        val ids = db.query("SELECT id FROM receipt").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        ids.forEach { refresh(db, it) }
    }

    private fun refresh(db: SupportSQLiteDatabase, id: String) {
        val (flag, stored) = try {
            db.query(
                "SELECT ${SOURCES.joinToString()}, $COLUMN FROM receipt WHERE id = ?",
                arrayOf(id),
            ).use { cursor ->
                if (!cursor.moveToFirst()) return
                fun text(column: String) = cursor.getString(cursor.getColumnIndexOrThrow(column))
                of(text(SOURCES[0]), text(SOURCES[1]), text(SOURCES[2])) to (text(COLUMN) != "0")
            }
        } catch (_: SQLiteException) {
            // A value that cannot be read at all (too large for a cursor window, or not text):
            // the receipt screen cannot show it either.
            true to null
        }
        if (flag != stored) {
            db.execSQL(
                "UPDATE receipt SET $COLUMN = ? WHERE id = ?",
                arrayOf<Any>(if (flag) 1 else 0, id),
            )
        }
    }
}

/**
 * Works every stored `has_warnings` out again ([ReceiptWarningFlags.refreshAll]) once per
 * version of the rules ([StoredReceipt.RULES]): the first start after the update that added the
 * column (whose migration only seeded it), and after any update that changes what counts as
 * damage. Runs at start, off the main thread, in a transaction of its own; if it fails it runs
 * again at the next start.
 */
class ReceiptWarningRefresh @Inject constructor(
    private val database: EksodaDatabase,
    private val coordinator: WriteCoordinator,
    private val preferences: DataStore<Preferences>,
) {
    suspend fun run() {
        if ((preferences.data.first()[DONE_KEY] ?: 0) >= StoredReceipt.RULES) return
        coordinator.write { ReceiptWarningFlags.refreshAll(database.openHelper.writableDatabase) }
        preferences.edit { it[DONE_KEY] = StoredReceipt.RULES }
    }

    private companion object {
        val DONE_KEY = intPreferencesKey("receipt_warning_rules_version")
    }
}
