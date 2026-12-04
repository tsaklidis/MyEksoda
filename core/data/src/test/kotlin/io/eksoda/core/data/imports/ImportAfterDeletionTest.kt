package io.eksoda.core.data.imports

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.data.imports.ImportHarness.Companion.NOW
import io.eksoda.core.model.ImportCounts
import io.eksoda.core.model.ImportSubmission
import io.eksoda.engine.InternalError
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.sync.SyncSchema
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * A receipt the user deleted after an import was asked for is not brought back by it (another
 * link to the receipt, a copy that came by sync, the retry after an update: ImportStartupTest);
 * asked for again after the deletion (a new scan, Retry), it is imported again.
 */
@RunWith(AndroidJUnit4::class)
class ImportAfterDeletionTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness

    @Before
    fun setUp() {
        app = ImportHarness(folder.root)
        app.fetcher.serve(MYMARKET)
    }

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::app.isInitialized) app.close()
    }

    /**
     * MYMARKET imported from its link, and a second job for the same receipt (another link form),
     * asked for at [requestedAt] and left [status] with [lastErrorCode], next due at
     * [nextAttemptAt]: the receipt, deleted, and the second job.
     */
    private suspend fun deletedWithAnotherJob(
        requestedAt: Long? = NOW - MINUTE,
        status: String = "pending",
        // An error the user may retry.
        lastErrorCode: String? = if (status == "failed") InternalError().code.code else null,
        nextAttemptAt: Long? = null,
    ): String {
        val first = checkNotNull(app.jobs.get(app.import(MYMARKET)))
        val other = first.copy(
            id = "other-link",
            urlIdentity = "other",
            status = status,
            outcome = null,
            attemptCount = 0,
            receiptId = null,
            finishedAt = null,
            lastErrorCode = lastErrorCode,
            nextAttemptAt = nextAttemptAt,
            updatedAt = NOW - MINUTE,
            requestedAt = requestedAt,
        )
        app.jobs.insert(other)
        assertThat(app.repository.deleteReceipt(checkNotNull(first.receiptId)).isSuccess)
            .isEqualTo(true)
        return other.id
    }

    private suspend fun assertEndedAsDeleted(jobId: String) {
        val job = checkNotNull(app.jobs.get(jobId))
        assertThat(listOf(job.status, job.outcome, job.receiptId, job.lastErrorCode))
            .isEqualTo(listOf("completed", ImportService.OUTCOME_RECEIPT_DELETED, null, null))
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(0)
    }

    private suspend fun assertImported(jobId: String) {
        assertThat(app.jobs.get(jobId)?.outcome).isEqualTo(Persister.OUTCOME_CREATED)
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
    }

    @Test
    fun `a receipt deleted after its import was asked for is not brought back by it`() = runTest {
        val other = deletedWithAnotherJob()
        val afterDelete = app.importedRows()

        assertThat(app.runWorker(other)).isEqualTo(ListenableWorker.Result.success())
        assertEndedAsDeleted(other)
        // Nothing was written: the merchant and products are as they were.
        assertThat(app.importedRows()).isEqualTo(afterDelete)
        assertThat(app.repository.pendingImportCounts.first()).isEqualTo(ImportCounts())
    }

    @Test
    fun `a deletion synced from another phone under another of the receipt's keys wins too`() =
        runTest {
            val other = deletedWithAnotherJob()
            // This phone's copy had a mark: its tombstone holds the mark's key.
            assertThat(app.text("SELECT natural_key FROM tombstone"))
                .isEqualTo(SyncSchema.naturalKey(SyncSchema.RECEIPT, mapOf("mark" to MARK)))
            val uidKey = SyncSchema.naturalKey(
                SyncSchema.RECEIPT,
                mapOf(
                    "issuer_country" to app.text("SELECT country_code FROM merchant"),
                    "issuer_vat" to app.text("SELECT vat_number FROM merchant"),
                    "uid" to UID,
                ),
            )
            // The other phone's copy had no mark: its tombstone holds the uid key.
            app.database.openHelper.writableDatabase.execSQL(
                "UPDATE tombstone SET natural_key = ?",
                arrayOf(uidKey),
            )

            app.runWorker(other)
            assertEndedAsDeleted(other)
        }

    @Test
    fun `a receipt deleted before its import was asked for is imported`() = runTest {
        // Asked for in the same millisecond as the deletion: after it.
        val other = deletedWithAnotherJob(requestedAt = NOW)
        app.runWorker(other)
        assertImported(other)
    }

    @Test
    fun `scanned again after the deletion, the receipt is imported again`() = runTest {
        val other = deletedWithAnotherJob()
        val again = app.service.submit(Fixtures.url(MYMARKET))
        val jobId = (again as ImportSubmission.Queued).jobId
        assertThat(app.jobs.get(jobId)?.requestedAt).isEqualTo(NOW)
        app.runWorker(jobId)
        assertImported(jobId)

        // The older request finds the receipt stored again: a duplicate, not a deletion.
        app.runWorker(other)
        val job = checkNotNull(app.jobs.get(other))
        assertThat(listOf(job.outcome, job.receiptId))
            .isEqualTo(listOf(Persister.OUTCOME_DUPLICATE, app.receiptOf(jobId)))
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
    }

    @Test
    fun `a failed import retried after the deletion imports the receipt again`() = runTest {
        val other = deletedWithAnotherJob(status = "failed")
        assertThat(app.repository.retryImport(other).isSuccess).isEqualTo(true)
        assertThat(app.jobs.get(other)?.requestedAt).isEqualTo(NOW)
        app.runWorker(other)
        assertImported(other)
    }

    /** A job waiting after an error whose next attempt is already due (tried now, or running). */
    private suspend fun deletedWithAnotherJobDue() = deletedWithAnotherJob(
        lastErrorCode = ReceiptNotFound().code.code,
        nextAttemptAt = NOW - MINUTE,
    )

    @Test
    fun `a waiting import already due, retried after the deletion, imports it again`() = runTest {
        val other = deletedWithAnotherJobDue()
        val before = checkNotNull(app.jobs.get(other))

        assertThat(app.repository.retryImport(other).isSuccess).isEqualTo(true)
        val asked = checkNotNull(app.jobs.get(other))
        // Asked for now, though already due: no attempt given back, its run kept.
        assertThat(asked.requestedAt).isEqualTo(NOW)
        assertThat(listOf(asked.attemptCount, asked.nextAttemptAt))
            .isEqualTo(listOf(before.attemptCount, before.nextAttemptAt))
        app.runWorker(other)
        assertImported(other)
    }

    @Test
    fun `a waiting import already due, scanned again after the deletion, imports it again`() =
        runTest {
            val other = deletedWithAnotherJobDue()
            // The link scanned is the waiting job's own (the first job, done, is gone).
            val identity = checkNotNull(
                app.text("SELECT url_identity FROM import_job WHERE id <> ?", other),
            )
            val db = app.database.openHelper.writableDatabase
            db.execSQL("DELETE FROM import_job WHERE id <> ?", arrayOf(other))
            db.execSQL("UPDATE import_job SET url_identity = ?", arrayOf(identity))

            val again = app.service.submit(Fixtures.url(MYMARKET))
            assertThat((again as ImportSubmission.Queued).jobId).isEqualTo(other)
            assertThat(app.jobs.get(other)?.requestedAt).isEqualTo(NOW)
            app.runWorker(other)
            assertImported(other)
        }

    @Test
    fun `asked again while its attempt runs, the attempt goes by the new request`() = runTest {
        val other = deletedWithAnotherJobDue()
        // Try now while the attempt fetches, after its claim read the old request time.
        app.fetcher.hold = {
            app.fetcher.hold = null
            assertThat(app.repository.retryImport(other).isSuccess).isEqualTo(true)
        }
        app.runWorker(other)
        assertImported(other)
    }

    @Test
    fun `a job from an old backup without a request time goes by its last change`() = runTest {
        // updated_at is a minute before the deletion.
        val other = deletedWithAnotherJob(requestedAt = null)
        app.runWorker(other)
        assertEndedAsDeleted(other)
    }

    private companion object {
        const val MINUTE = 60_000L

        /** MYMARKET's two receipt keys (its expected output). */
        const val MARK = "400016118377990"
        const val UID = "6D68C80AA9DCCC61CC22E909D9B21E8F19F9A61B"
    }
}
