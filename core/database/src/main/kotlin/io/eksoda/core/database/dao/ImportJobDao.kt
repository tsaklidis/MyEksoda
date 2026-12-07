package io.eksoda.core.database.dao

import androidx.paging.PagingSource
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import io.eksoda.core.database.entity.ImportJobEntity
import kotlinx.coroutines.flow.Flow

/**
 * An import job as the imports list shows it, with its receipt's merchant and total once
 * imported. Only the columns the list needs: never the `submitted_url` credential.
 */
data class ImportJobRow(
    val id: String,
    @ColumnInfo(name = "provider_code") val providerCode: String,
    @ColumnInfo(name = "source_host") val sourceHost: String,
    val status: String,
    val outcome: String?,
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Long?,
    @ColumnInfo(name = "last_error_code") val lastErrorCode: String?,
    @ColumnInfo(name = "receipt_id") val receiptId: String?,
    @ColumnInfo(name = "finished_at") val finishedAt: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "merchant_name") val merchantName: String?,
    @ColumnInfo(name = "total_minor") val totalMinor: Long?,
    val currency: String?,
)

/** The pending jobs: not failed yet, and waiting for their next attempt after an error. */
data class PendingCounts(val importing: Int, val waiting: Int)

/**
 * Import jobs (`imports.py`, `pipeline.py`). State changes are conditional updates on the
 * current status, so a second worker or a stale screen cannot overwrite a newer state; callers
 * check the returned row count.
 */
@Dao
interface ImportJobDao {
    @Insert
    suspend fun insert(job: ImportJobEntity)

    @Query("SELECT * FROM import_job WHERE id = :id")
    suspend fun get(id: String): ImportJobEntity?

    /**
     * The link of a job not imported yet (pending or failed), for "Open in browser" only: a
     * credential, never logged, copied or shared. Null for an imported one (its receipt has its
     * own "Open original") and for an unknown id.
     */
    @Query("SELECT submitted_url FROM import_job WHERE id = :id AND status != 'completed'")
    suspend fun pendingLink(id: String): String?

    @Query(
        "SELECT * FROM import_job WHERE provider_code = :providerCode AND url_identity = :urlIdentity",
    )
    suspend fun findByIdentity(providerCode: String, urlIdentity: String): ImportJobEntity?

    /**
     * Jobs newest first, with the merchant and total of an imported receipt; only those with
     * [status] when it is set, and only those whose status is one of [known] (the ones this
     * version can show: a newer version's, brought back by a restore, are left out here, before
     * paging, so a page is never emptied after it was loaded). Paged, so the list never loads
     * every import ever made.
     */
    @Query(
        """SELECT import_job.id, import_job.provider_code, import_job.source_host,
           import_job.status, import_job.outcome, import_job.next_attempt_at,
           import_job.last_error_code, import_job.receipt_id, import_job.finished_at,
           import_job.created_at, merchant.display_name AS merchant_name,
           receipt.gross_total_minor AS total_minor, receipt.currency AS currency
           FROM import_job LEFT JOIN receipt ON receipt.id = import_job.receipt_id
           LEFT JOIN merchant ON merchant.id = receipt.merchant_id
           WHERE (:status IS NULL OR import_job.status = :status)
           AND import_job.status IN (:known)
           ORDER BY import_job.created_at DESC, import_job.id""",
    )
    fun pagingRows(status: String?, known: List<String>): PagingSource<Int, ImportJobRow>

    /**
     * The pending jobs (Home's counters), in one query so the two numbers always agree: those
     * that have not failed yet, and those waiting for their next attempt after an error.
     */
    @Query(
        """SELECT COALESCE(SUM(last_error_code IS NULL), 0) AS importing,
           COALESCE(SUM(last_error_code IS NOT NULL), 0) AS waiting
           FROM import_job WHERE status = 'pending'""",
    )
    fun observePendingCounts(): Flow<PendingCounts>

    @Query("SELECT * FROM import_job WHERE status = 'pending'")
    suspend fun pending(): List<ImportJobEntity>

    /**
     * `_requeue` for a resubmission: failed jobs and jobs whose receipt was deleted start again
     * with the full schedule, with the newly submitted link, asked for now.
     */
    @Query(
        """UPDATE import_job SET status = 'pending', outcome = NULL, attempt_count = 0,
           next_attempt_at = :now, last_error_code = NULL, last_error_message = NULL,
           finished_at = NULL, submitted_url = :submittedUrl, url_fingerprint = :urlFingerprint,
           requested_at = :now, updated_at = :now
           WHERE id = :id AND (status = 'failed' OR (status = 'completed' AND outcome = 'receipt_deleted'))""",
    )
    suspend fun requeueResubmitted(
        id: String,
        submittedUrl: String,
        urlFingerprint: String,
        now: Long,
    ): Int

    /**
     * `retry_import`: a failed job starts again with the full schedule. [byUser]: the user asked
     * (Retry), so the import is asked for now; the retry after an update keeps the old request.
     */
    @Query(
        """UPDATE import_job SET status = 'pending', outcome = NULL, attempt_count = 0,
           next_attempt_at = :now, last_error_code = NULL, last_error_message = NULL,
           finished_at = NULL,
           requested_at = CASE WHEN :byUser THEN :now ELSE requested_at END, updated_at = :now
           WHERE id = :id AND status = 'failed'""",
    )
    suspend fun requeueFailed(id: String, now: Long, byUser: Boolean): Int

    /**
     * The user asked again for a job waiting after an error ("Try now", or its link scanned or
     * shared again): the import is asked for [now], whether or not it is already due, so a
     * receipt deleted before this request no longer keeps it from importing (the worker's
     * deletion check reads this). Recorded apart from [tryNow], which runs once per wait.
     */
    @Query(
        """UPDATE import_job SET requested_at = :now, updated_at = :now
           WHERE id = :id AND status = 'pending' AND last_error_code IS NOT NULL""",
    )
    suspend fun requestAgain(id: String, now: Long): Int

    /**
     * The user asks a job waiting for its next attempt after an error (pending, with an error) to
     * try now: it is due at once, and the attempt it is about to make does not use up its
     * schedule (the claim counts it again, so a failure waits as long as the last one). A job
     * still on its first attempt, or no longer pending, is left alone, and so is one already due
     * (asked to try now before, or its attempt is running): its attempt was given back once, and
     * asking again must not give back another. The request time is [requestAgain]'s.
     */
    @Query(
        """UPDATE import_job SET next_attempt_at = :now,
           attempt_count = MAX(attempt_count - 1, 0), updated_at = :now
           WHERE id = :id AND status = 'pending' AND last_error_code IS NOT NULL
           AND next_attempt_at > :now""",
    )
    suspend fun tryNow(id: String, now: Long): Int

    /**
     * A job waiting after an error whose link was scanned or shared again keeps the newly
     * submitted link (the same receipt, perhaps in another form), as a failed one does
     * ([requeueResubmitted]): its next attempt fetches that one.
     */
    @Query(
        """UPDATE import_job SET submitted_url = :submittedUrl, url_fingerprint = :urlFingerprint,
           updated_at = :now
           WHERE id = :id AND status = 'pending' AND last_error_code IS NOT NULL""",
    )
    suspend fun relink(id: String, submittedUrl: String, urlFingerprint: String, now: Long): Int

    /**
     * Dismisses a failed job, and with it the link it stored. Only a failed one: a pending job is
     * still importing, and a completed one is the record of its receipt (deleting a receipt is
     * [markReceiptDeleted]). Import jobs are not synced, so nothing else is written.
     */
    @Query("DELETE FROM import_job WHERE id = :id AND status = 'failed'")
    suspend fun deleteFailed(id: String): Int

    /** `claim`: count the attempt of a pending job. */
    @Query(
        """UPDATE import_job SET attempt_count = attempt_count + 1, updated_at = :now
           WHERE id = :id AND status = 'pending'""",
    )
    suspend fun countAttempt(id: String, now: Long): Int

    /** A pending job is done: [receiptId] is null when the receipt was deleted since asked for. */
    @Query(
        """UPDATE import_job SET status = 'completed', outcome = :outcome, receipt_id = :receiptId,
           issuer_vat = :issuerVat, next_attempt_at = NULL, last_error_code = NULL,
           last_error_message = NULL, finished_at = :now, updated_at = :now
           WHERE id = :id AND status = 'pending'""",
    )
    suspend fun complete(
        id: String,
        outcome: String,
        receiptId: String?,
        issuerVat: String,
        now: Long,
    ): Int

    /** A retryable failure with schedule left: the job stays pending until [nextAttemptAt]. */
    @Query(
        """UPDATE import_job SET next_attempt_at = :nextAttemptAt, last_error_code = :code,
           last_error_message = :message, updated_at = :now
           WHERE id = :id AND status = 'pending'""",
    )
    suspend fun scheduleRetry(
        id: String,
        nextAttemptAt: Long,
        code: String,
        message: String,
        now: Long,
    ): Int

    @Query(
        """UPDATE import_job SET status = 'failed', next_attempt_at = NULL, last_error_code = :code,
           last_error_message = :message, finished_at = :now, app_version_at_failure = :appVersion,
           updated_at = :now
           WHERE id = :id AND status = 'pending'""",
    )
    suspend fun fail(id: String, code: String, message: String, appVersion: Long, now: Long): Int

    /** Failed jobs a new app version may fix: the listed codes, failed with an older version. */
    @Query(
        """SELECT * FROM import_job WHERE status = 'failed' AND last_error_code IN (:codes)
           AND (app_version_at_failure IS NULL OR app_version_at_failure < :appVersion)""",
    )
    suspend fun failedBeforeVersion(codes: List<String>, appVersion: Long): List<ImportJobEntity>

    /** `delete_receipt`: the receipt's jobs are kept and marked, so resubmitting imports it again. */
    @Query(
        "UPDATE import_job SET outcome = 'receipt_deleted', updated_at = :now WHERE receipt_id = :receiptId",
    )
    suspend fun markReceiptDeleted(receiptId: String, now: Long)
}
