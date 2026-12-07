package io.eksoda.core.testing

import androidx.paging.PagingData
import io.eksoda.core.data.repository.ImportRepository
import io.eksoda.core.data.repository.ReceiptRepository
import io.eksoda.core.model.HistoryEntry
import io.eksoda.core.model.ImportCounts
import io.eksoda.core.model.ImportJob
import io.eksoda.core.model.ImportStatus
import io.eksoda.core.model.ImportSubmission
import io.eksoda.core.model.ReceiptDetail
import io.eksoda.core.model.ReceiptFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * [ReceiptRepository] in memory. Tests set what it answers ([submission], [receipts],
 * [details], [jobs]) and read what it was asked ([submitted], [filters], [calls], where
 * `importReceipt` is recorded with the writes).
 */
class FakeReceiptRepository :
    Recorder(),
    ReceiptRepository,
    ImportRepository {
    /** What [importReceipt] answers for a link; a queued import by default. */
    var submission: (String) -> ImportSubmission = { ImportSubmission.Queued("job-$it") }

    /** The list's rows: receipts and manual expenses. */
    val receipts = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val details = MutableStateFlow<Map<String, ReceiptDetail>>(emptyMap())
    val jobs = MutableStateFlow<List<ImportJob>>(emptyList())
    val pending = MutableStateFlow(ImportCounts())

    /** When set, [getReceipt] and [pendingImportLink] fail with it (a database read). */
    var readFailure: Throwable? = null
    var links: Map<String, String> = emptyMap()

    /** What [pendingImportLink] answers, by job id. */
    var importLinks: Map<String, String> = emptyMap()

    /** Links in the order they were submitted. */
    val submitted = mutableListOf<String>()

    /** The filters the list asked for, in order. */
    val filters = mutableListOf<ReceiptFilter>()

    override fun getReceipts(filter: ReceiptFilter): Flow<PagingData<HistoryEntry>> {
        filters += filter
        return receipts.map { staticPage(it) }
    }

    override fun getReceipt(id: String): Flow<ReceiptDetail?> = details.map {
        readFailure?.let { failure -> throw failure }
        it[id]
    }

    override fun getRecentReceipts(limit: Int): Flow<List<HistoryEntry>> =
        receipts.map { it.take(limit) }

    override suspend fun importReceipt(url: String): Result<ImportSubmission> {
        submitted += url
        return answer("importReceipt($url)") { submission(url) }
    }

    override fun getImportJobs(status: ImportStatus?): Flow<PagingData<ImportJob>> =
        jobs.map { all -> staticPage(all.filter { status == null || it.status == status }) }

    override val pendingImportCounts: Flow<ImportCounts> = pending

    override suspend fun retryImport(id: String): Result<Unit> = answer("retryImport($id)") {}

    override suspend fun dismissImport(id: String): Result<Unit> =
        answer("dismissImport($id)") { jobs.value = jobs.value.filterNot { it.id == id } }

    override suspend fun pendingImportLink(id: String): String? {
        readFailure?.let { throw it }
        return importLinks[id]
    }

    override suspend fun deleteReceipt(id: String): Result<Unit> =
        answer("deleteReceipt($id)") { details.value -= id }

    override suspend fun setNote(id: String, note: String): Result<Unit> =
        answer("setNote($id, $note)") {}

    override suspend fun setExcludedFromAnalytics(id: String, excluded: Boolean): Result<Unit> =
        answer("setExcludedFromAnalytics($id, $excluded)") {}

    override suspend fun setStore(id: String, storeId: String?): Result<Unit> =
        answer("setStore($id, $storeId)") {}

    override suspend fun originalLink(id: String): String? = links[id]
}
