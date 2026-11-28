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
import io.eksoda.engine.persist.storedLocalDate
import kotlinx.coroutines.flow.first
import java.time.DateTimeException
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
 *   in the household zone, so a damaged one is derived again the same way ([repairedDay]). Every
 *   phone of the household gets the same day, so the repair needs no new version of the row.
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
        day?.takeIf { storedLocalDate(it) != null }
            ?: issuedDateOf("", issuedAt, zone).toString()

    /** The household's zone, as [HouseholdZone] reads it, from inside a transaction. */
    fun zone(db: SupportSQLiteDatabase): ZoneId {
        val name = db.query("SELECT timezone FROM household LIMIT 1").use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return try {
            name?.let(ZoneId::of) ?: HouseholdZone.DEFAULT
        } catch (_: DateTimeException) {
            HouseholdZone.DEFAULT
        }
    }

    /**
     * Works the flag and day out again for every stored receipt and writes them where they
     * changed, so unchanged rows do not wake the lists. Run it in the transaction that wrote the
     * rows. One pass over the table; if a row cannot even be read (too large for a cursor
     * window, or not text), the rest are read one at a time and that row is marked, so it never
     * stops the others, a start or a restore.
     */
    fun refreshAll(db: SupportSQLiteDatabase) {
        val zone = zone(db)
        // Written once the cursor is closed: never while it reads the same table.
        val worked = linkedMapOf<String, Worked>()
        try {
            db.query(SELECT).use { cursor ->
                while (cursor.moveToNext()) {
                    worked[cursor.getString(cursor.getColumnIndexOrThrow("id"))] =
                        cursor.worked(zone)
                }
            }
        } catch (_: SQLiteException) {
            readEach(db, zone, worked)
        } catch (_: IllegalStateException) {
            // Some Android versions report a row too large for the window this way.
            readEach(db, zone, worked)
        }
        worked.forEach { (id, row) -> update(db, id, row) }
    }

    /** Reads the rows not in [worked] yet one at a time, marking one that cannot be read. */
    private fun readEach(
        db: SupportSQLiteDatabase,
        zone: ZoneId,
        worked: MutableMap<String, Worked>,
    ) {
        val ids = db.query("SELECT id FROM receipt").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        ids.filterNot { it in worked }.forEach { id ->
            val row = try {
                db.query("$SELECT WHERE id = ?", arrayOf(id)).use { cursor ->
                    if (cursor.moveToFirst()) cursor.worked(zone) else null
                }
            } catch (_: SQLiteException) {
                UNREADABLE
            } catch (_: IllegalStateException) {
                UNREADABLE
            }
            row?.let { worked[id] = it }
        }
    }

    /** What a row's flag and day should be, and whether they are already so. */
    private class Worked(val flag: Boolean, val day: String?, val upToDate: Boolean)

    /** A row that cannot be read: marked, its day left as it is. */
    private val UNREADABLE = Worked(flag = true, day = null, upToDate = false)

    private fun Cursor.worked(zone: ZoneId): Worked {
        fun text(column: String): String? = getString(getColumnIndexOrThrow(column))
        val stored = text(DAY)
        val day = repairedDay(stored, getLong(getColumnIndexOrThrow(ISSUED_AT)), zone)
        val flag = of { if (it == DAY) day else text(it) }
        return Worked(flag, day, upToDate = day == stored && flag == (text(COLUMN) != "0"))
    }

    private fun update(db: SupportSQLiteDatabase, id: String, worked: Worked) {
        if (worked.upToDate) return
        val flag = if (worked.flag) 1 else 0
        if (worked.day == null) {
            db.execSQL("UPDATE receipt SET $COLUMN = ? WHERE id = ?", arrayOf<Any>(flag, id))
        } else {
            db.execSQL(
                "UPDATE receipt SET $COLUMN = ?, $DAY = ? WHERE id = ?",
                arrayOf<Any>(flag, worked.day, id),
            )
        }
    }

    private val SELECT =
        "SELECT id, $ISSUED_AT, ${SOURCES.joinToString()}, $COLUMN FROM receipt"
}

/**
 * Works every stored `has_warnings` (and damaged day) out again
 * ([ReceiptWarningFlags.refreshAll]) once per version of the rules ([StoredReceipt.RULES]): the
 * first start after the update that added the column (whose migration only seeded it), and after
 * any update that changes what counts as damage. Runs at start, off the main thread, in a
 * transaction of its own; if it fails it runs again at the next start.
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
