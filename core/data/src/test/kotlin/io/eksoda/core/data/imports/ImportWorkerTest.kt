package io.eksoda.core.data.imports

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.model.ImportSubmission
import io.eksoda.engine.InternalError
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** The import worker's own cases, beyond the pipeline (ImportPipelineTest). */
@RunWith(AndroidJUnit4::class)
class ImportWorkerTest {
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

    @Test
    fun `a job whose every attempt was cut short fails instead of running forever`() = runTest {
        val jobId = (app.service.submit(Fixtures.url(MYMARKET)) as ImportSubmission.Queued).jobId
        // The process was killed during each attempt: none recorded a result.
        app.database.openHelper.writableDatabase.execSQL(
            "UPDATE import_job SET attempt_count = 99 WHERE id = ?",
            arrayOf(jobId),
        )
        app.runWorker(jobId)
        val job = checkNotNull(app.jobs.get(jobId))
        assertThat(listOf(job.status, job.lastErrorCode))
            .isEqualTo(listOf("failed", InternalError().code.code))
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(0)
    }

    @Test
    fun `an Error during an attempt is recorded instead of leaving the job importing`() = runTest {
        val jobId = app.queue(MYMARKET)
        // A class missing on an old Android, a stack overflow: not an Exception (issue #108).
        app.fetcher.hold = { throw NoClassDefFoundError("missing") }
        app.runWorker(jobId)
        val job = checkNotNull(app.jobs.get(jobId))
        assertThat(job.lastErrorCode).isEqualTo(InternalError().code.code)
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(0)
    }

    @Test
    fun `a run that cannot claim its job is run again later`() = runTest {
        val jobId = app.queue(MYMARKET)
        // The database cannot answer (here: no job table at all).
        app.database.openHelper.writableDatabase.execSQL("DROP TABLE import_job")
        assertThat(app.runWorker(jobId)).isEqualTo(ListenableWorker.Result.retry())
    }

    @Test
    fun `the worker asked to run in the foreground shows the quiet progress notification`() =
        runTest {
            // WorkManager asks only for expedited work below Android 12; the answer is the same.
            val notification = app.worker("any-job").getForegroundInfo().notification
            assertThat(notification.channelId).isEqualTo("import_progress")
        }
}
