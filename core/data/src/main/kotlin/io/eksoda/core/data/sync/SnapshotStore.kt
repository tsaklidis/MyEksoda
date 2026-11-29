package io.eksoda.core.data.sync

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import io.eksoda.core.data.repository.ReceiptWarningFlags
import io.eksoda.engine.persist.storedLocalDate
import io.eksoda.engine.sync.MergeResult
import io.eksoda.engine.sync.Row
import io.eksoda.engine.sync.Snapshot
import io.eksoda.engine.sync.SyncException
import io.eksoda.engine.sync.SyncSchema
import java.time.ZoneId

/**
 * Household sync's side of the database: reads this phone's synced tables as a [Snapshot], and
 * writes a [MergeResult] back. Run both inside one transaction (WriteCoordinator), like the
 * backup: a failure rolls everything back.
 */
internal object SnapshotStore {
    private val TABLES = SyncSchema.TABLES.map { it.name }

    /**
     * Every synced table and the tombstones, all columns as stored (the local ones included), at
     * the version of what is synced ([SyncSchema.SHAPE]).
     */
    fun read(db: SupportSQLiteDatabase): Snapshot = Snapshot(
        SyncSchema.SHAPE,
        (TABLES + SyncSchema.TOMBSTONE).associateWith { rows(db, "SELECT * FROM `$it`") },
    )

    /**
     * Makes the tables equal to [result]: first the rows it dropped or renamed go (children
     * first), then changed rows are updated and new ones inserted (parents first). Deleting a
     * renamed receipt clears its import jobs' link (`SET NULL`), so the links are set again
     * afterwards, to the receipt kept, or the job is marked `receipt_deleted`. A receipt new to
     * this phone, or whose data changed, gets its `has_warnings` (and a damaged day) worked out
     * ([withWarningFlag]).
     */
    fun apply(db: SupportSQLiteDatabase, result: MergeResult, now: Long) {
        // Rows are checked against their parents at commit, whatever the order of the writes.
        db.execSQL("PRAGMA defer_foreign_keys = ON")
        val links = jobLinks(db)
        val kept = TABLES.associateWith { table ->
            result.tables[table].orEmpty().associateBy { it.getValue(SyncSchema.ID) as String }
        }
        TABLES.asReversed().forEach { table -> removeDropped(db, table, kept.getValue(table).keys) }
        TABLES.forEach { table -> write(db, table, kept.getValue(table)) }
        writeTombstones(db, result.tables[SyncSchema.TOMBSTONE].orEmpty())
        val receipts = kept.getValue(SyncSchema.RECEIPT).keys
        relinkJobs(db, links, result.remaps[SyncSchema.RECEIPT].orEmpty(), receipts, now)
        db.query("PRAGMA foreign_key_check").use {
            if (it.moveToFirst()) throw SyncException(SyncException.MERGE_FAILED)
        }
    }

    /**
     * [merged] with what this phone works out for itself ([ReceiptWarningFlags]): a day that is
     * not a date derived again from `issued_at`, as a version just newer than the merged one (every
     * phone derives the same day and version, and the repair wins over the damaged copy on a
     * phone that has not updated yet), then its local `has_warnings`: the [stored] one when what
     * it follows from is unchanged, else worked out from the synced columns. A receipt new to this
     * phone arrives without one; another phone's newer copy may have changed what it follows
     * from. Only those are read, so a merge does not parse every receipt in the household.
     */
    private fun withWarningFlag(merged: Row, stored: Row?, zone: () -> ZoneId): Row {
        val day = merged[ReceiptWarningFlags.DAY] as? String
        val receipt = if (day != null && storedLocalDate(day) != null) {
            merged
        } else {
            val issuedAt = millis(merged[ReceiptWarningFlags.ISSUED_AT])
            val repaired = ReceiptWarningFlags.repairedDay(day, issuedAt, zone())
            val version = millis(merged[ReceiptWarningFlags.VERSION]) +
                ReceiptWarningFlags.REPAIRED_VERSION
            merged + mapOf(
                ReceiptWarningFlags.DAY to repaired,
                ReceiptWarningFlags.VERSION to version,
            )
        }
        if (stored != null && ReceiptWarningFlags.SOURCES.all { receipt[it] == stored[it] }) {
            return receipt + (ReceiptWarningFlags.COLUMN to stored[ReceiptWarningFlags.COLUMN])
        }
        val flag = ReceiptWarningFlags.of { receipt[it] as? String }
        return receipt + (ReceiptWarningFlags.COLUMN to if (flag) 1L else 0L)
    }

    /**
     * `issued_at` as a cursor's `getLong` reads it, so a merge repairs a damaged day the way
     * [ReceiptWarningFlags.refreshAll] does: [rows] reads a real (or text) as text, which is
     * truncated to whole milliseconds here; anything else is 0.
     */
    private fun millis(value: Any?): Long = when (value) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: value.toDoubleOrNull()?.toLong() ?: 0L
        else -> 0L
    }

    private fun removeDropped(db: SupportSQLiteDatabase, table: String, keep: Set<String>) {
        rows(db, "SELECT id FROM `$table`")
            .map { it.getValue(SyncSchema.ID) as String }
            .filterNot { it in keep }
            .forEach { db.delete(table, "id = ?", arrayOf(it)) }
    }

    /** Only what differs is written, so unchanged rows do not wake every screen's queries. */
    private fun write(db: SupportSQLiteDatabase, table: String, rows: Map<String, Row>) {
        val current = rows(db, "SELECT * FROM `$table`")
            .associateBy { it.getValue(SyncSchema.ID) as String }
        val zone by lazy { ReceiptWarningFlags.zone(db) }
        rows.forEach { (id, merged) ->
            val stored = current[id]
            val row = when (table) {
                SyncSchema.RECEIPT -> withWarningFlag(merged, stored) { zone }
                else -> merged
            }
            when {
                stored == null -> db.insert(table, SQLiteDatabase.CONFLICT_ABORT, row.values())

                row.any { (column, value) -> stored[column] != value } -> db.update(
                    table,
                    SQLiteDatabase.CONFLICT_ABORT,
                    (row - SyncSchema.ID).values(),
                    "id = ?",
                    arrayOf(id),
                )
            }
        }
    }

    /** Tombstones are only ever added or made newer. */
    private fun writeTombstones(db: SupportSQLiteDatabase, rows: List<Row>) {
        val current = rows(db, "SELECT * FROM tombstone").associateBy { it.tombstoneKey() }
        rows.forEach { row ->
            val stored = current[row.tombstoneKey()]
            when {
                stored == null ->
                    db.insert(SyncSchema.TOMBSTONE, SQLiteDatabase.CONFLICT_ABORT, row.values())

                stored != row -> db.update(
                    SyncSchema.TOMBSTONE,
                    SQLiteDatabase.CONFLICT_ABORT,
                    row.values(),
                    "entity = ? AND id = ?",
                    arrayOf(row["entity"], row["id"]),
                )
            }
        }
    }

    /** Import jobs that point at a receipt: job id → receipt id. */
    private fun jobLinks(db: SupportSQLiteDatabase): Map<String, String> =
        rows(db, "SELECT id, receipt_id FROM import_job WHERE receipt_id IS NOT NULL")
            .associate { it.getValue("id") as String to it.getValue("receipt_id") as String }

    private fun relinkJobs(
        db: SupportSQLiteDatabase,
        links: Map<String, String>,
        remaps: Map<String, String>,
        receipts: Set<String>,
        now: Long,
    ) {
        links.forEach { (job, receipt) ->
            val target = remaps[receipt] ?: receipt
            when {
                target !in receipts -> db.execSQL(
                    """UPDATE import_job SET receipt_id = NULL, outcome = 'receipt_deleted',
                       updated_at = ? WHERE id = ?""",
                    arrayOf<Any>(now, job),
                )

                target != receipt -> db.execSQL(
                    "UPDATE import_job SET receipt_id = ?, updated_at = ? WHERE id = ?",
                    arrayOf<Any>(target, now, job),
                )
            }
        }
    }

    private fun Row.tombstoneKey() = get("entity") to get("id")

    private fun rows(db: SupportSQLiteDatabase, sql: String): List<Row> =
        db.query(sql).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.row()) }
        }

    private fun Cursor.row(): Row = (0 until columnCount).associate { index ->
        getColumnName(index) to when (getType(index)) {
            Cursor.FIELD_TYPE_NULL -> null
            Cursor.FIELD_TYPE_INTEGER -> getLong(index)
            else -> getString(index)
        }
    }

    private fun Row.values() = ContentValues().also { values ->
        forEach { (column, value) ->
            when (value) {
                null -> values.putNull(column)
                is Number -> values.put(column, value.toLong())
                else -> values.put(column, value.toString())
            }
        }
    }
}
