package io.eksoda.core.data.repository

import androidx.paging.PagingData
import io.eksoda.core.model.HistoryEntry
import io.eksoda.core.model.ImportCounts
import io.eksoda.core.model.ImportJob
import io.eksoda.core.model.ImportStatus
import io.eksoda.core.model.ImportSubmission
import io.eksoda.core.model.ReceiptDetail
import io.eksoda.core.model.ReceiptFilter
import kotlinx.coroutines.flow.Flow

/** Receipt links and their import jobs, all local: the scan, share and imports screens. */
interface ImportRepository {
    /**
     * Saves an import job for a receipt link and queues it. A link Eksoda cannot read
     * gives [ImportSubmission.Rejected] and stores nothing.
     */
    suspend fun importReceipt(url: String): Result<ImportSubmission>

    /**
     * Import jobs newest first, only those with [status] when it is set. Updates by itself when
     * a job changes (no polling).
     */
    fun getImportJobs(status: ImportStatus?): Flow<PagingData<ImportJob>>

    /** How many imports are still pending: not failed yet, and waiting to try again. */
    val pendingImportCounts: Flow<ImportCounts>

    /**
     * Retries a failed import its error lets the user retry ([ImportJob.remedy] is Retry), or
     * has one waiting for its next attempt after an error ([ImportJob.nextAttemptAt] and
     * [ImportJob.errorCode] set) try now. Fails for any other.
     */
    suspend fun retryImport(id: String): Result<Unit>

    /**
     * Removes a failed import and the link it stored. Fails for one that is importing or done;
     * no receipt is ever deleted here.
     */
    suspend fun dismissImport(id: String): Result<Unit>

    /**
     * The link of an import not done yet (pending or failed), so the user can see which receipt
     * it is: null for one imported (its receipt has "Open original"). It works like a password:
     * open it in a Custom Tab after the user confirms; never log, show, copy or share it.
     */
    suspend fun pendingImportLink(id: String): String?
}

/** Stored receipts, all local. Importing them is [ImportRepository]. */
interface ReceiptRepository {
    /**
     * The spending history: receipts, and the expenses entered by hand whenever [filter] could
     * match one (not with a merchant, store, product, review, warnings or refund filter).
     */
    fun getReceipts(filter: ReceiptFilter): Flow<PagingData<HistoryEntry>>

    fun getReceipt(id: String): Flow<ReceiptDetail?>

    /** The [limit] newest receipts and manual expenses (Home). */
    fun getRecentReceipts(limit: Int): Flow<List<HistoryEntry>>

    suspend fun deleteReceipt(id: String): Result<Unit>

    suspend fun setNote(id: String, note: String): Result<Unit>

    suspend fun setExcludedFromAnalytics(id: String, excluded: Boolean): Result<Unit>

    /** One of the receipt's merchant's stores, or none. */
    suspend fun setStore(id: String, storeId: String?): Result<Unit>

    /**
     * The receipt link, for "Open original" only. It works like a password: open it in a Custom
     * Tab after the user confirms; never log, copy or share it.
     */
    suspend fun originalLink(id: String): String?
}
