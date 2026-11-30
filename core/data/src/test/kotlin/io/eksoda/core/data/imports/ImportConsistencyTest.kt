package io.eksoda.core.data.imports

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.data.imports.ImportHarness.Companion.NOTHING_IMPORTED
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InternalError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * The import never leaves the database half-written or out of step, whatever fails and when.
 *
 * The contract: a receipt, its lines, its merchant, store and products, and its job's
 * completion are written in one transaction, so either all of it is stored or none of it. A run
 * that fails records the failure on its job (failed with its code, or pending with the next
 * attempt scheduled); a run that cannot even record that, or is cut short, leaves the job pending
 * and is run again, and the claim's attempt count ends a job that never gets a result
 * (ImportWorkerTest). Races: ImportRaceTest; deletions: ImportAfterDeletionTest.
 */
@RunWith(AndroidJUnit4::class)
class ImportConsistencyTest {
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
     * The trigger [name]: every [event] ("INSERT ON receipt_item") that [condition] (SQL on NEW)
     * picks fails, as a full disk would.
     */
    private fun failWrites(name: String, event: String, condition: String = "1") =
        app.database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER $name BEFORE $event WHEN $condition " +
                "BEGIN SELECT RAISE(ABORT, 'test: write refused'); END",
        )

    private fun allowWrites(name: String) =
        app.database.openHelper.writableDatabase.execSQL("DROP TRIGGER $name")

    @Test
    fun `a failure while writing the lines leaves no receipt, no lines and no merchant`() =
        runTest {
            failWrites("refuse_lines", "INSERT ON receipt_item")
            val jobId = app.queue(MYMARKET)
            assertThat(app.runWorker(jobId)).isEqualTo(ListenableWorker.Result.success())

            // The receipt row was written before its lines: it went with them.
            assertThat(app.importedRows()).isEqualTo(NOTHING_IMPORTED)
            val job = checkNotNull(app.jobs.get(jobId))
            assertThat(listOf(job.status, job.lastErrorCode, job.receiptId))
                .isEqualTo(listOf("failed", InternalError().code.code, null))
            assertThat(job.appVersionAtFailure).isNotNull()
            assertThat(job.finishedAt).isNotNull()
        }

    @Test
    fun `a failed write can be retried, and the retry stores the receipt once`() = runTest {
        failWrites("refuse_lines", "INSERT ON receipt_item")
        val jobId = app.queue(MYMARKET)
        app.runWorker(jobId)
        allowWrites("refuse_lines")

        assertThat(app.repository.retryImport(jobId).isSuccess).isEqualTo(true)
        val requeued = checkNotNull(app.jobs.get(jobId))
        assertThat(listOf(requeued.status, requeued.lastErrorCode, requeued.attemptCount))
            .isEqualTo(listOf("pending", null, 0))
        app.runWorker(jobId)

        val job = checkNotNull(app.jobs.get(jobId))
        assertThat(listOf(job.status, job.outcome)).isEqualTo(listOf("completed", "created"))
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
        assertThat(app.count("SELECT COUNT(*) FROM receipt_item")).isEqualTo(7)
    }

    @Test
    fun `a receipt whose job cannot be completed is not kept`() = runTest {
        // The receipt and its lines are written; marking the job done fails.
        failWrites("refuse_completion", "UPDATE ON import_job", "NEW.status = 'completed'")
        val jobId = app.queue(MYMARKET)
        app.runWorker(jobId)

        assertThat(app.importedRows()).isEqualTo(NOTHING_IMPORTED)
        val job = checkNotNull(app.jobs.get(jobId))
        assertThat(listOf(job.status, job.lastErrorCode, job.receiptId))
            .isEqualTo(listOf("failed", InternalError().code.code, null))
    }

    @Test
    fun `a run that cannot record its failure is run again, and the job stays pending`() = runTest {
        app.fetcher.failure = FormatChanged()
        failWrites("refuse_failure", "UPDATE ON import_job", "NEW.status = 'failed'")
        val jobId = app.queue(MYMARKET)

        assertThat(app.runWorker(jobId)).isInstanceOf<ListenableWorker.Result.Retry>()
        val waiting = checkNotNull(app.jobs.get(jobId))
        assertThat(listOf(waiting.status, waiting.lastErrorCode, waiting.attemptCount))
            .isEqualTo(listOf("pending", null, 1))
        assertThat(app.importedRows()).isEqualTo(NOTHING_IMPORTED)

        // WorkManager's run again, with the page and the database back.
        allowWrites("refuse_failure")
        app.fetcher.failure = null
        assertThat(app.runWorker(jobId)).isEqualTo(ListenableWorker.Result.success())
        assertThat(app.jobs.get(jobId)?.status).isEqualTo("completed")
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
    }

    @Test
    fun `a run cut short while fetching leaves the job pending, and the next run imports once`() =
        runTest {
            val fetching = CompletableDeferred<Unit>()
            app.fetcher.hold = {
                fetching.complete(Unit)
                awaitCancellation()
            }
            val jobId = app.queue(MYMARKET)
            // WorkManager stops the worker (constraints lost, the process going away).
            val run = launch { app.runWorker(jobId) }
            fetching.await()
            run.cancelAndJoin()

            val cut = checkNotNull(app.jobs.get(jobId))
            assertThat(listOf(cut.status, cut.lastErrorCode, cut.attemptCount))
                .isEqualTo(listOf("pending", null, 1))
            assertThat(app.importedRows()).isEqualTo(NOTHING_IMPORTED)

            app.fetcher.hold = null
            app.runWorker(jobId)
            val job = checkNotNull(app.jobs.get(jobId))
            assertThat(listOf(job.status, job.outcome, job.attemptCount))
                .isEqualTo(listOf("completed", "created", 2))
            // A run of a job already done (WorkManager did not hear the first one end).
            app.runWorker(jobId)
            assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
            assertThat(app.count("SELECT COUNT(*) FROM receipt_item")).isEqualTo(7)
        }
}
