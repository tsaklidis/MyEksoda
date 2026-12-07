package io.eksoda.core.data.repository

import androidx.paging.testing.asSnapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.eksoda.core.data.imports.Fixtures
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.data.imports.ImportHarness.Companion.KOGIMOU
import io.eksoda.core.data.imports.ImportHarness.Companion.METRO_SAMPLE
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.data.imports.ImportWorker
import io.eksoda.core.model.ImportRemedy
import io.eksoda.core.model.ImportStatus
import io.eksoda.core.model.ImportSubmission
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.NotAPurchase
import io.eksoda.engine.ProviderRefused
import io.eksoda.engine.ProviderUnreachable
import io.eksoda.engine.UnexpectedContentType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * What a failed import allows, through the repository the scan and imports screens use: its
 * remedy in the list, Retry, the same link scanned again, and Remove. One rule decides all of it
 * (ImportService.remedyOf). Asserted on the stored rows and on what the repository returns.
 */
@RunWith(AndroidJUnit4::class)
class FailedImportsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness

    private val repository get() = app.repository

    @Before
    fun setUp() {
        app = ImportHarness(folder.root)
        listOf(MYMARKET, METRO_SAMPLE, KOGIMOU).forEach(app.fetcher::serve)
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) app.close()
    }

    private suspend fun submit(fixture: String) =
        repository.importReceipt(Fixtures.url(fixture)).getOrThrow()

    private suspend fun queued(fixture: String) = (submit(fixture) as ImportSubmission.Queued).jobId

    /** A job that failed with an internal error, which the user may retry. */
    private suspend fun failedRetryable(fixture: String): String {
        app.fetcher.failure = IllegalStateException("bug")
        val jobId = queued(fixture)
        app.runWorker(jobId)
        app.fetcher.failure = null
        return jobId
    }

    @Test
    fun `a failed job is retried only when its error lets the user, as the list says`() = runTest {
        // Each error on a receipt of its own: a failed job is one per link.
        val cases = listOf(
            Triple(MYMARKET, ProviderUnreachable() as Exception, ImportRemedy.RETRY),
            Triple(METRO_SAMPLE, FormatChanged(), ImportRemedy.AFTER_UPDATE),
            Triple(KOGIMOU, NotAPurchase(), ImportRemedy.SCAN_RIGHT_LINK),
        )
        val ids = cases.map { (fixture, error, _) ->
            app.fetcher.failure = error
            val jobId = queued(fixture)
            // A network failure is retried on its schedule until the schedule ends.
            repeat(ImportWorker.RETRY_SCHEDULE_SECONDS.size + 1) { app.runWorker(jobId) }
            assertThat(app.jobs.get(jobId)?.status, name = fixture).isEqualTo("failed")
            jobId
        }
        app.fetcher.failure = null

        val listed = repository.getImportJobs(ImportStatus.FAILED).asSnapshot()
            .associate { it.id to it.remedy }
        cases.zip(ids).forEach { (case, jobId) ->
            val (fixture, _, remedy) = case
            assertThat(listed[jobId], name = fixture).isEqualTo(remedy)
            val allowed = remedy == ImportRemedy.RETRY
            val before = app.jobs.get(jobId)
            assertThat(repository.retryImport(jobId).isSuccess, name = fixture).isEqualTo(allowed)
            if (!allowed) assertThat(app.jobs.get(jobId), name = fixture).isEqualTo(before)
        }
        // A job that is not failed has no remedy, whatever its last error.
        val requeued = repository.getImportJobs(ImportStatus.PENDING).asSnapshot().single()
        assertThat(requeued.remedy).isNull()
    }

    @Test
    fun `a failed job that changes as it is retried is left as it is`() = runTest {
        val jobId = failedRetryable(MYMARKET)
        val failed = checkNotNull(app.jobs.get(jobId))
        val runs = app.workManager.getWorkInfosForUniqueWork("import-$jobId").get().map { it.id }
        // Another write gets there first: the requeue's conditional update changes no row.
        app.database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER hold_failed BEFORE UPDATE ON import_job WHEN OLD.status = 'failed' " +
                "BEGIN SELECT RAISE(IGNORE); END",
        )

        assertThat(repository.retryImport(jobId).isFailure).isTrue()
        assertThat(app.jobs.get(jobId)).isEqualTo(failed)
        // Nothing was queued for it.
        assertThat(app.workManager.getWorkInfosForUniqueWork("import-$jobId").get().map { it.id })
            .isEqualTo(runs)
    }

    @Test
    fun `a retryable failed link scanned again starts its job over`() = runTest {
        val jobId = failedRetryable(MYMARKET)
        assertThat(app.jobs.get(jobId)?.status).isEqualTo("failed")

        assertThat((submit(MYMARKET) as ImportSubmission.Queued).jobId).isEqualTo(jobId)
        assertThat(app.count("SELECT COUNT(*) FROM import_job")).isEqualTo(1)
        assertThat(app.jobs.get(jobId)?.status).isEqualTo("pending")
    }

    @Test
    fun `a link the provider answered with no receipt page is fetched again`() = runTest {
        // A maintenance page instead of the receipt: not retried by itself, but not the link's
        // fault either. Retry is offered, and scanning the link again fetches it again.
        app.fetcher.failure = UnexpectedContentType()
        val jobId = queued(MYMARKET)
        app.runWorker(jobId)
        assertThat(app.jobs.get(jobId)?.status).isEqualTo("failed")
        val listed = repository.getImportJobs(ImportStatus.FAILED).asSnapshot().single()
        assertThat(listed.remedy).isEqualTo(ImportRemedy.RETRY)
        app.fetcher.failure = null

        assertThat((submit(MYMARKET) as ImportSubmission.Queued).jobId).isEqualTo(jobId)
        app.runWorker(jobId)
        assertThat(app.jobs.get(jobId)?.status).isEqualTo("completed")
    }

    @Test
    fun `a link the provider refused fails at once and imports on Retry`() = runTest {
        // A firewall or bot check answering 403: not a changed page, so not left to an update.
        app.fetcher.failure = ProviderRefused("HTTP 403")
        val jobId = queued(KOGIMOU)
        app.runWorker(jobId)
        val failed = checkNotNull(app.jobs.get(jobId))
        assertThat(failed.status).isEqualTo("failed")
        assertThat(failed.lastErrorCode).isEqualTo("provider_refused")
        val listed = repository.getImportJobs(ImportStatus.FAILED).asSnapshot().single()
        assertThat(listed.remedy).isEqualTo(ImportRemedy.RETRY)
        app.fetcher.failure = null

        repository.retryImport(jobId).getOrThrow()
        app.runWorker(jobId)
        assertThat(app.jobs.get(jobId)?.status).isEqualTo("completed")
    }

    @Test
    fun `any other failed link scanned again answers its error`() = runTest {
        val errors = listOf(MYMARKET to FormatChanged(), KOGIMOU to NotAPurchase())
        val ids = errors.associate { (fixture, error) ->
            app.fetcher.failure = error
            val jobId = queued(fixture)
            app.runWorker(jobId)
            val failed = checkNotNull(app.jobs.get(jobId))

            // The same rule as Retry: not fetched again, the job left as it was.
            assertThat(submit(fixture), name = fixture)
                .isEqualTo(ImportSubmission.Rejected(error.code.code))
            assertThat(app.jobs.get(jobId), name = fixture).isEqualTo(failed)
            fixture to jobId
        }
        app.fetcher.failure = null
        // Removed, the link is tried anew.
        repository.dismissImport(ids.getValue(KOGIMOU)).getOrThrow()
        assertThat(submit(KOGIMOU)).isInstanceOf<ImportSubmission.Queued>()
    }

    @Test
    fun `only a failed job can be dismissed, and no receipt goes with it`() = runTest {
        val failed = failedRetryable(MYMARKET)
        val pending = queued(METRO_SAMPLE)
        val completed = app.import(KOGIMOU)

        assertThat(repository.dismissImport(failed).isSuccess).isTrue()
        // The job and the link it stored are gone.
        assertThat(app.jobs.get(failed)).isNull()
        assertThat(repository.dismissImport(failed).isFailure).isTrue()
        for ((name, id) in listOf("pending" to pending, "completed" to completed, "gone" to "x")) {
            assertThat(repository.dismissImport(id).isFailure, name = name).isTrue()
        }
        assertThat(app.jobs.get(pending)?.status).isEqualTo("pending")
        assertThat(app.jobs.get(completed)?.status).isEqualTo("completed")
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
        assertThat(app.count("SELECT COUNT(*) FROM tombstone")).isEqualTo(0)
        // Scanned again, the dismissed link is a new job.
        assertThat(submit(MYMARKET)).isInstanceOf<ImportSubmission.Queued>()
    }

    @Test
    fun `the link of an import not done yet opens, an imported one's does not`() = runTest {
        val failed = failedRetryable(MYMARKET)
        val pending = queued(METRO_SAMPLE)
        val completed = app.import(KOGIMOU)

        for (id in listOf(failed, pending)) {
            val stored = checkNotNull(app.jobs.get(id)).submittedUrl
            assertThat(repository.pendingImportLink(id), name = id).isEqualTo(stored)
        }
        // Its receipt has "Open original"; an unknown job has nothing.
        assertThat(repository.pendingImportLink(completed)).isNull()
        assertThat(repository.pendingImportLink("no-such-job")).isNull()
    }
}
