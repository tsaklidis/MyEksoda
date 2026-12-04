package io.eksoda.core.data.repository

import androidx.paging.testing.asSnapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.eksoda.core.data.imports.Fixtures
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.data.imports.ImportHarness.Companion.KOGIMOU
import io.eksoda.core.data.imports.ImportHarness.Companion.METRO_SAMPLE
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.data.imports.ImportHarness.Companion.NOW
import io.eksoda.core.model.ImportCounts
import io.eksoda.core.model.ImportOutcome
import io.eksoda.core.model.ImportRemedy
import io.eksoda.core.model.ImportStatus
import io.eksoda.core.model.ImportSubmission
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.ReceiptNotFound
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * An import job from submission to its end, through the repository the scan and imports screens
 * use: one job per receipt whatever is scanned again, retries that end coherently, the list and
 * counts following each step. Asserted on the stored rows and on what the repository returns.
 */
@RunWith(AndroidJUnit4::class)
class ImportLifecycleTest {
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

    private fun jobCount() = app.count("SELECT COUNT(*) FROM import_job")

    private suspend fun submit(fixture: String) =
        repository.importReceipt(Fixtures.url(fixture)).getOrThrow()

    private suspend fun queued(fixture: String) = (submit(fixture) as ImportSubmission.Queued).jobId

    @Test
    fun `a link scanned again while it waits is that job, not a second one`() = runTest {
        val jobId = queued(MYMARKET)
        assertThat(submit(MYMARKET)).isEqualTo(ImportSubmission.AlreadyPending(jobId))
        assertThat(submit(MYMARKET)).isEqualTo(ImportSubmission.AlreadyPending(jobId))
        assertThat(jobCount()).isEqualTo(1)
    }

    /** A job that failed with an internal error, which the user may retry. */
    private suspend fun failedRetryable(fixture: String): String {
        app.fetcher.failure = IllegalStateException("bug")
        val jobId = queued(fixture)
        app.runWorker(jobId)
        app.fetcher.failure = null
        return jobId
    }

    /** A job whose first attempt found no receipt yet: pending, waiting for its next attempt. */
    private suspend fun waiting(fixture: String): String {
        app.fetcher.failure = ReceiptNotFound()
        val jobId = queued(fixture)
        app.runWorker(jobId)
        return jobId
    }

    private fun liveRuns(jobId: String): List<WorkInfo.State> =
        app.workManager.getWorkInfosForUniqueWork("import-$jobId").get()
            .map { it.state }.filterNot { it.isFinished }

    @Test
    fun `a job waiting after an error tries now on Retry, at the same point in its schedule`() =
        runTest {
            val jobId = waiting(MYMARKET)
            val before = checkNotNull(app.jobs.get(jobId))
            assertThat(before.status).isEqualTo("pending")
            assertThat(before.attemptCount).isEqualTo(1)
            // The current run and the delayed one behind it.
            assertThat(liveRuns(jobId).size).isEqualTo(2)

            repository.retryImport(jobId).getOrThrow()
            val due = checkNotNull(app.jobs.get(jobId))
            assertThat(due.status).isEqualTo("pending")
            assertThat(due.nextAttemptAt).isEqualTo(NOW)
            assertThat(due.requestedAt).isEqualTo(NOW)
            // The attempt about to be made is not counted against the schedule.
            assertThat(due.attemptCount).isEqualTo(0)
            // The delayed run is replaced by one that runs at once.
            assertThat(liveRuns(jobId)).isEqualTo(listOf(WorkInfo.State.ENQUEUED))

            // Still not there: it waits as long as after the first attempt, 60 s ±10%.
            app.runWorker(jobId)
            val again = checkNotNull(app.jobs.get(jobId))
            assertThat(again.attemptCount).isEqualTo(1)
            assertThat(checkNotNull(again.nextAttemptAt) - NOW in 54_000L..66_000L).isTrue()

            // Published now: trying now imports it.
            app.fetcher.failure = null
            repository.retryImport(jobId).getOrThrow()
            app.runWorker(jobId)
            assertThat(app.jobs.get(jobId)?.status).isEqualTo("completed")
            assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
        }

    @Test
    fun `a link scanned again while it waits after an error tries now`() = runTest {
        val jobId = waiting(MYMARKET)
        val scanned = checkNotNull(app.jobs.get(jobId))
        // The link stored first was another form of the same receipt's link.
        app.database.openHelper.writableDatabase.execSQL(
            "UPDATE import_job SET submitted_url = ?, url_fingerprint = ? WHERE id = ?",
            arrayOf("${scanned.submittedUrl}#old", "old", jobId),
        )

        assertThat((submit(MYMARKET) as ImportSubmission.Queued).jobId).isEqualTo(jobId)
        val due = checkNotNull(app.jobs.get(jobId))
        assertThat(due.nextAttemptAt).isEqualTo(NOW)
        assertThat(due.attemptCount).isEqualTo(0)
        // It tries the link just scanned, as a failed job scanned again does.
        assertThat(due.submittedUrl).isEqualTo(scanned.submittedUrl)
        assertThat(due.urlFingerprint).isEqualTo(scanned.urlFingerprint)
        assertThat(liveRuns(jobId)).isEqualTo(listOf(WorkInfo.State.ENQUEUED))
        assertThat(jobCount()).isEqualTo(1)

        app.fetcher.failure = null
        app.runWorker(jobId)
        assertThat(app.jobs.get(jobId)?.status).isEqualTo("completed")
    }

    @Test
    fun `trying now again before it runs keeps its run and gives back one attempt only`() =
        runTest {
            val jobId = waiting(MYMARKET)
            // Its second attempt is not published either: it now waits 5 min.
            app.runWorker(jobId)
            assertThat(app.jobs.get(jobId)?.attemptCount).isEqualTo(2)

            repository.retryImport(jobId).getOrThrow()
            assertThat(app.jobs.get(jobId)?.attemptCount).isEqualTo(1)
            val run = app.workManager.getWorkInfosForUniqueWork("import-$jobId").get()
                .single { !it.state.isFinished }.id

            // Tapped again, and its link scanned again, before the run started (or while it
            // runs): already due, so the run is kept and no second attempt is given back.
            repository.retryImport(jobId).getOrThrow()
            assertThat((submit(MYMARKET) as ImportSubmission.Queued).jobId).isEqualTo(jobId)
            assertThat(app.jobs.get(jobId)?.attemptCount).isEqualTo(1)
            val live = app.workManager.getWorkInfosForUniqueWork("import-$jobId").get()
                .filterNot { it.state.isFinished }
            assertThat(live.map { it.id }).isEqualTo(listOf(run))

            // Still not there: it waits as long as after its second attempt, 5 min ±10%.
            app.runWorker(jobId)
            val again = checkNotNull(app.jobs.get(jobId))
            assertThat(again.attemptCount).isEqualTo(2)
            assertThat(checkNotNull(again.nextAttemptAt) - NOW in 270_000L..330_000L).isTrue()
        }

    @Test
    fun `only a failed job, or one waiting after an error, can be retried`() = runTest {
        val failed = failedRetryable(MYMARKET)
        // On its first attempt: nothing to hurry.
        val pending = queued(METRO_SAMPLE)
        val completed = app.import(KOGIMOU)

        assertThat(repository.retryImport(failed).isSuccess).isTrue()
        for ((name, id) in listOf("pending" to pending, "completed" to completed, "gone" to "x")) {
            assertThat(repository.retryImport(id).isFailure, name = name).isTrue()
        }
        // The refused retries changed nothing.
        assertThat(app.jobs.get(completed)?.status).isEqualTo("completed")
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
    }

    @Test
    fun `a retry that succeeds stores the receipt once and ends the job cleanly`() = runTest {
        val jobId = failedRetryable(MYMARKET)

        repository.retryImport(jobId).getOrThrow()
        app.runWorker(jobId)
        // A second run of the same work, as WorkManager may start it, adds nothing.
        app.runWorker(jobId)

        val job = checkNotNull(app.jobs.get(jobId))
        assertThat(job.status).isEqualTo("completed")
        assertThat(job.outcome).isEqualTo("created")
        assertThat(job.receiptId).isNotNull()
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
        // The list shows it done, with no error left over from the failed attempt.
        val listed = repository.getImportJobs(ImportStatus.COMPLETED).asSnapshot().single()
        assertThat(listed.errorCode).isNull()
        assertThat(listed.nextAttemptAt).isNull()
        assertThat(listed.outcome).isEqualTo(ImportOutcome.CREATED)
    }

    @Test
    fun `a retry that fails again is failed with the new error, and nothing stored`() = runTest {
        val jobId = failedRetryable(MYMARKET)

        repository.retryImport(jobId).getOrThrow()
        // A retry starts the schedule over.
        assertThat(app.jobs.get(jobId)?.attemptCount).isEqualTo(0)
        app.fetcher.failure = FormatChanged()
        app.runWorker(jobId)

        val job = checkNotNull(app.jobs.get(jobId))
        assertThat(job.status).isEqualTo("failed")
        assertThat(job.lastErrorCode).isEqualTo("provider_format_changed")
        assertThat(job.receiptId).isNull()
        assertThat(job.attemptCount).isEqualTo(1)
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(0)
        val listed = repository.getImportJobs(ImportStatus.FAILED).asSnapshot().single()
        assertThat(listed.errorCode).isEqualTo("provider_format_changed")
        assertThat(listed.nextAttemptAt).isNull()
        // The new error decides: a changed page is not the user's to retry.
        assertThat(listed.remedy).isEqualTo(ImportRemedy.AFTER_UPDATE)
    }

    @Test
    fun `each status lists its own jobs, and no status lists them all`() = runTest {
        app.fetcher.failure = FormatChanged()
        val failed = queued(MYMARKET)
        app.runWorker(failed)
        app.fetcher.failure = null
        val pending = queued(METRO_SAMPLE)
        val completed = app.import(KOGIMOU)

        suspend fun ids(status: ImportStatus?) =
            repository.getImportJobs(status).asSnapshot().map { it.id }
        assertThat(ids(ImportStatus.PENDING)).isEqualTo(listOf(pending))
        assertThat(ids(ImportStatus.FAILED)).isEqualTo(listOf(failed))
        assertThat(ids(ImportStatus.COMPLETED)).isEqualTo(listOf(completed))
        assertThat(ids(null)).containsExactlyInAnyOrder(pending, failed, completed)
    }

    @Test
    fun `the pending counts and the recent receipts follow a job as it moves`() = runTest {
        // Room re-emits on every change to the table; the counts are what is shown.
        repository.pendingImportCounts.distinctUntilChanged().test {
            assertThat(awaitItem()).isEqualTo(ImportCounts())
            app.fetcher.failure = ReceiptNotFound()
            val jobId = queued(MYMARKET)
            assertThat(awaitItem()).isEqualTo(ImportCounts(importing = 1))
            // Not published yet: it waits for its next attempt, still pending but not importing.
            app.runWorker(jobId)
            assertThat(awaitItem()).isEqualTo(ImportCounts(waiting = 1))
            val waiting = repository.getImportJobs(ImportStatus.PENDING).asSnapshot().single()
            assertThat(waiting.nextAttemptAt).isNotNull()
            assertThat(waiting.waiting).isTrue()
            // A second link on its first attempt is importing beside it.
            val other = queued(KOGIMOU)
            assertThat(awaitItem()).isEqualTo(ImportCounts(importing = 1, waiting = 1))
            val pending = repository.getImportJobs(ImportStatus.PENDING).asSnapshot()
            assertThat(pending.single { it.id == other }.waiting).isFalse()

            app.fetcher.failure = null
            repository.getRecentReceipts(3).test {
                assertThat(awaitItem()).isEqualTo(emptyList())
                app.runWorker(jobId)
                assertThat(awaitItem().single().id).isEqualTo(app.receiptOf(jobId))
            }
            assertThat(awaitItem()).isEqualTo(ImportCounts(importing = 1))
            app.runWorker(other)
            assertThat(awaitItem()).isEqualTo(ImportCounts())
            // Done or failed, a job is not waiting.
            val done = repository.getImportJobs(ImportStatus.COMPLETED).asSnapshot()
            assertThat(done.none { it.waiting }).isTrue()
        }
    }
}
