package io.eksoda.core.data.imports

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.engine.ReceiptNotFound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** The sweep a while after the app starts: an import whose run never starts gets a new one. */
@RunWith(AndroidJUnit4::class)
class ImportStaleSweepTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness
    private lateinit var scope: CoroutineScope
    private lateinit var startup: ImportStartup

    @Before
    fun setUp() {
        app = ImportHarness(folder.root)
        app.fetcher.serve(MYMARKET)
        scope = CoroutineScope(SupervisorJob() + app.dispatcher)
        startup = ImportStartup(
            app.jobs,
            app.coordinator,
            ImportScheduler(app.workManager),
            PreferenceDataStoreFactory.create(scope = scope) {
                folder.root.resolve("startup.preferences_pb")
            },
            AppVersion(app.context),
            app.clock,
        )
    }

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::scope.isInitialized) scope.cancel()
        if (::app.isInitialized) app.close()
    }

    private suspend fun status(jobId: String): String? = app.jobs.get(jobId)?.status

    /** A queued run of [jobId] that would start only in a month (a run that never starts). */
    private fun queueRunThatNeverStarts(jobId: String) {
        app.workManager.cancelUniqueWork("import-$jobId")
        ImportScheduler(app.workManager).enqueueRetry(jobId, MONTH)
        assertThat(app.queuedRun(jobId).delayMillis).isEqualTo(MONTH)
    }

    private fun lastTouched(jobId: String, millisAgo: Long) {
        app.database.openHelper.writableDatabase.execSQL(
            "UPDATE import_job SET updated_at = ? WHERE id = ?",
            arrayOf<Any>(ImportHarness.NOW - millisAgo, jobId),
        )
    }

    private fun waitingRun(jobId: String): WorkInfo = app.workManager
        .getWorkInfosForUniqueWork("import-$jobId").get()
        .single { it.state == WorkInfo.State.ENQUEUED }

    @Test
    fun `an import left importing whose run never starts is queued afresh`() = runTest {
        val jobId = app.queue(MYMARKET)
        queueRunThatNeverStarts(jobId)
        lastTouched(jobId, ImportStartup.STALE_MILLIS + 1)

        startup.requeueStale()
        assertThat(waitingRun(jobId).initialDelayMillis).isEqualTo(0L)
        assertThat(status(jobId)).isEqualTo("pending")
    }

    @Test
    fun `the app start keeps the queued run of an import left importing`() = runTest {
        // The start may be WorkManager waking the app for that very run: it must not be
        // cancelled. The later sweep (requeueStale) replaces it if it still has not started.
        val jobId = app.queue(MYMARKET)
        queueRunThatNeverStarts(jobId)
        lastTouched(jobId, ImportStartup.STALE_MILLIS + 1)

        startup.run()
        assertThat(waitingRun(jobId).initialDelayMillis).isEqualTo(MONTH)
    }

    @Test
    fun `an import whose run claimed it since the start keeps its run`() = runTest {
        val jobId = app.queue(MYMARKET)
        queueRunThatNeverStarts(jobId)
        lastTouched(jobId, ImportStartup.STALE_MILLIS + 1)
        startup.run()
        // Its run started meanwhile and counted its attempt, touching the job.
        lastTouched(jobId, 0)

        startup.requeueStale()
        assertThat(waitingRun(jobId).initialDelayMillis).isEqualTo(MONTH)
    }

    @Test
    fun `a recent import keeps its queued run`() = runTest {
        val jobId = app.queue(MYMARKET)
        queueRunThatNeverStarts(jobId)
        lastTouched(jobId, ImportStartup.STALE_MILLIS - 1)

        startup.requeueStale()
        assertThat(waitingRun(jobId).initialDelayMillis).isEqualTo(MONTH)
    }

    @Test
    fun `an import waiting after an error keeps its delayed run`() = runTest {
        val jobId = app.queue(MYMARKET)
        queueRunThatNeverStarts(jobId)
        app.database.openHelper.writableDatabase.execSQL(
            "UPDATE import_job SET last_error_code = ? WHERE id = ?",
            arrayOf(ReceiptNotFound().code.code, jobId),
        )
        lastTouched(jobId, ImportStartup.STALE_MILLIS + 1)

        startup.requeueStale()
        assertThat(waitingRun(jobId).initialDelayMillis).isEqualTo(MONTH)
    }

    private companion object {
        const val MONTH: Long = 30L * 24 * 60 * 60 * 1000
    }
}
