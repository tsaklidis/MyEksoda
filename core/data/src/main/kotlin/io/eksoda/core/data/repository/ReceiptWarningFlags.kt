package io.eksoda.core.data.repository

import android.database.Cursor
import android.database.sqlite.SQLiteException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.sqlite.db.SupportSQLiteDatabase
import io.eksoda.core.data.db.WriteCoordinator
import io.eksoda.core.database.EksodaDatabase
import io.eksoda.engine.persist.StoredReceipt
import io.eksoda.engine.persist.issuedDateOf
import io.eksoda.engine.sync.SyncSchema
import kotlinx.coroutines.flow.first
import java.time.ZoneId
import javax.inject.Inject

/**
 * What a receipt row holds that is worked out from its other columns, kept in step with them:
 *
 * - `receipt.has_warnings`: whether the receipt screen shows a warning, so the list's mark and
 *   its "has warnings" filter give the same answer as the screen. That answer needs the stored
 *   JSON read the way the screen reads it (core:engine [StoredReceipt]), which SQL cannot do. A
 *   local column: never synced.
 * - `receipt.issued_local_date`, when it is not a date: the importer derives it from `issued_at`
 *   in the household zone, so a damaged one is derived again the same way ([repairedDay]), as a
 *   new version of the row just newer than the stored one ([REPAIRED_VERSION], like VatRepair):
 *   it then wins every merge, also on a phone that has not updated yet, and every phone that
 *   repairs the same row derives the same day and version, so the household settles at once.
 *
 * Both are worked out when a row is written: on import (Persister), for each receipt a sync merge
 * writes with new data (SnapshotStore), after a restore (BackupArchive), and for every receipt at
 * the first start under each version of the rules ([ReceiptWarningRefresh]); the 7 → 8 migration
 * only seeds the flag from the stored warnings.
 */
internal object ReceiptWarningFlags {
    const val COLUMN = "has_warnings"
    const val DAY = "issued_local_date"
    const val ISSUED_AT = "issued_at"
    const val VERSION = SyncSchema.VERSION

    /** A repaired row's version: the stored one plus this, so it is newer than the damaged one. */
    const val REPAIRED_VERSION = 1L

    /** Receipts read per transaction at start ([ReceiptWarningRefresh]). */
    const val BATCH = 200

    /** The columns the flag follows from: a write that leaves them as stored keeps the flag. */
    val SOURCES = listOf("source_data", "validation_warnings", DAY)

    /** Whether a receipt with these stored values has a warning. */
    fun of(sourceData: String, validationWarnings: String, issuedLocalDate: String): Boolean =
        StoredReceipt(sourceData, validationWarnings, issuedLocalDate).hasWarnings

    /**
     * [of] the stored [value] of each of [SOURCES], read by column name; a missing one reads as
     * empty, which is damage.
     */
    fun of(value: (column: String) -> String?): Boolean {
        val (sourceData, validationWarnings, issuedLocalDate) = SOURCES.map { value(it).orEmpty() }
        return of(sourceData, validationWarnings, issuedLocalDate)
    }

    /** [day], or when it is not a date, the day of [issuedAt] in [zone] (as the importer does). */
    fun repairedDay(day: String?, issuedAt: Long, zone: ZoneId): String =
        issuedDateOf(day.orEmpty(), issuedAt, zone).toString()

    /** The household's zone, read the way [HouseholdZone] reads it, from inside a transaction. */
    fun zone(db: SupportSQLiteDatabase): ZoneId = HouseholdZone.of(
        db.query("SELECT timezone FROM household LIMIT 1").use {
            if (it.moveToFirst()) it.getString(0) else null
        },
    )

    /**
     * Works the flag and day out again for every stored receipt, in the caller's transaction (a
     * restore). See [refreshBatch].
     */
    fun refreshAll(db: SupportSQLiteDatabase) {
        var after: String? = ""
        while (after != null) after = refreshBatch(db, after, Int.MAX_VALUE)
    }

    /**
     * Works the flag and day out again for up to [limit] receipts whose id comes after [after],
     * in id order, and writes them where they changed, so unchanged rows do not wake the lists.
     * Returns the last id read, or null when there were none left. One pass over the batch; if a
     * row cannot even be read, the rest are read one at a time ([readOne]): a row whose values
     * cannot be read (too large for a cursor window, or not text) is marked, however many there
     * are, so they never stop the others, a start or a restore. A fault of the database itself
     * (one that stops reading even a row's id) is thrown, and nothing of the batch is written.
     */
    fun refreshBatch(db: SupportSQLiteDatabase, after: String, limit: Int): String? {
        val zone = zone(db)
        // Written once the cursor is closed: never while it reads the same table.
        val worked = linkedMapOf<String, Worked>()
        try {
            db.query("$SELECT $AFTER", arrayOf<Any>(after, limit)).use { cursor ->
                while (cursor.moveToNext()) {
                    worked[cursor.getString(cursor.getColumnIndexOrThrow("id"))] =
                        cursor.worked(zone)
                }
            }
        } catch (_: SQLiteException) {
            readEach(db, zone, after, limit, worked)
        } catch (_: IllegalStateException) {
            // Some Android versions report a row too large for the window this way.
            readEach(db, zone, after, limit, worked)
        }
        worked.forEach { (id, row) -> update(db, id, row) }
        return worked.keys.lastOrNull()
    }

    /** Reads the rows of the batch not in [worked] yet one at a time ([refreshBatch]). */
    private fun readEach(
        db: SupportSQLiteDatabase,
        zone: ZoneId,
        after: String,
        limit: Int,
        worked: MutableMap<String, Worked>,
    ) {
        val ids = db.query("SELECT id FROM receipt $AFTER", arrayOf<Any>(after, limit)).use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }
        ids.filterNot { it in worked }.forEach { id ->
            readOne(db, zone, id)?.let { worked[id] = it }
        }
    }

    /**
     * One row, or null when it is gone. When its values cannot be read, its id alone is read
     * again: if that works the fault is the row's own, and the row is [UNREADABLE]; if not, the
     * database itself cannot be read, and the first failure is thrown.
     */
    private fun readOne(db: SupportSQLiteDatabase, zone: ZoneId, id: String): Worked? {
        val failure = try {
            return db.query("$SELECT WHERE id = ?", arrayOf(id)).use { cursor ->
                if (cursor.moveToFirst()) cursor.worked(zone) else null
            }
        } catch (e: SQLiteException) {
            e
        } catch (e: IllegalStateException) {
            e
        }
        val present = try {
            db.query("SELECT id FROM receipt WHERE id = ?", arrayOf(id)).use { it.moveToFirst() }
        } catch (_: SQLiteException) {
            throw failure
        } catch (_: IllegalStateException) {
            throw failure
        }
        return UNREADABLE.takeIf { present }
    }

    /**
     * What a row's flag should be, the day it gets when its stored one is not a date ([repaired],
     * else null), and whether both are already so.
     */
    private class Worked(val flag: Boolean, val repaired: String?, val upToDate: Boolean)

    /** A row that cannot be read: marked, its day left as it is. */
    private val UNREADABLE = Worked(flag = true, repaired = null, upToDate = false)

    private fun Cursor.worked(zone: ZoneId): Worked {
        fun text(column: String): String? = getString(getColumnIndexOrThrow(column))
        val stored = text(DAY)
        val day = repairedDay(stored, getLong(getColumnIndexOrThrow(ISSUED_AT)), zone)
        val flag = of { if (it == DAY) day else text(it) }
        val repaired = day.takeIf { it != stored }
        val upToDate = repaired == null && flag == (text(COLUMN) != "0")
        return Worked(flag, repaired, upToDate)
    }

    private fun update(db: SupportSQLiteDatabase, id: String, worked: Worked) {
        if (worked.upToDate) return
        val flag = if (worked.flag) 1 else 0
        if (worked.repaired == null) {
            db.execSQL("UPDATE receipt SET $COLUMN = ? WHERE id = ?", arrayOf<Any>(flag, id))
        } else {
            db.execSQL(
                "UPDATE receipt SET $COLUMN = ?, $DAY = ?, $VERSION = $VERSION + ? WHERE id = ?",
                arrayOf<Any>(flag, worked.repaired, REPAIRED_VERSION, id),
            )
        }
    }

    private val SELECT =
        "SELECT id, $ISSUED_AT, ${SOURCES.joinToString()}, $COLUMN FROM receipt"

    /** The batch after an id, in id order (ids are never empty, so `''` starts at the first). */
    private const val AFTER = "WHERE id > ? ORDER BY id LIMIT ?"
}

/**
 * Works every stored `has_warnings` (and damaged day) out again once per version of the rules
 * ([StoredReceipt.RULES]): the first start after the update that added the column (whose
 * migration only seeded it), and after any update that changes what counts as damage. Runs at
 * start, off the main thread, [ReceiptWarningFlags.BATCH] receipts per transaction, so imports,
 * sync and edits wait at most one batch; if it fails, it runs again at the next start.
 */
class ReceiptWarningRefresh @Inject constructor(
    private val database: EksodaDatabase,
    private val coordinator: WriteCoordinator,
    private val preferences: DataStore<Preferences>,
) {
    suspend fun run() {
        if ((preferences.data.first()[DONE_KEY] ?: 0) >= StoredReceipt.RULES) return
        var after: String? = ""
        while (after != null) {
            val from: String = after
            after = coordinator.write {
                ReceiptWarningFlags.refreshBatch(
                    database.openHelper.writableDatabase,
                    from,
                    ReceiptWarningFlags.BATCH,
                )
            }
        }
        preferences.edit { it[DONE_KEY] = StoredReceipt.RULES }
    }

    private companion object {
        val DONE_KEY = intPreferencesKey("receipt_warning_rules_version")
    }
}
