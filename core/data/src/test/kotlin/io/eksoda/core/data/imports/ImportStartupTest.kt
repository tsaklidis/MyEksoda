package io.eksoda.core.data.imports

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.model.ImportSubmission
import io.eksoda.engine.FormatChanged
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

/** What runs at every app start: queued imports, and the retry after an update. */
@RunWith(AndroidJUnit4::class)
class ImportStartupTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness
    private lateinit var scope: CoroutineScope
    private lateinit var startup: ImportStartup
    private lateinit var version: AppVersion

    @Before
    fun setUp() {
        app = ImportHarness(folder.root)
        app.fetcher.serve(MYMARKET)
        scope = CoroutineScope(SupervisorJob() + app.dispatcher)
        version = AppVersion(app.context)
        startup = startupWith("startup")
    }

    /** The app start with its preferences in [file]: another file is a start with them cleared. */
    private fun startupWith(file: String) = ImportStartup(
        app.jobs,
        app.coordinator,
        ImportScheduler(app.workManager),
        PreferenceDataStoreFactory.create(scope = scope) {
            folder.root.resolve("$file.preferences_pb")
        },
        version,
        app.clock,
    )

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::scope.isInitialized) scope.cancel()
        if (::app.isInitialized) app.close()
    }

    private suspend fun status(jobId: String): String? = app.jobs.get(jobId)?.status

    /** The job failed as it would have with the version before this one. */
    private fun failedWithOlderVersion(jobId: String) {
        app.database.openHelper.writableDatabase.execSQL(
            "UPDATE import_job SET status = 'failed', app_version_at_failure = ? WHERE id = ?",
            arrayOf<Any>(version.code - 1, jobId),
        )
    }

    private fun runs(jobId: String): List<WorkInfo.State> =
        app.workManager.getWorkInfosForUniqueWork("import-$jobId").get().map { it.state }

    @Test
    fun `after an update, an import that failed on a changed page is tried once more`() = runTest {
        app.fetcher.failure = FormatChanged()
        val jobId = app.import(MYMARKET)
        assertThat(status(jobId)).isEqualTo("failed")
        failedWithOlderVersion(jobId)
        // The run queued when the link was scanned is gone: a queued run now is the startup's.
        app.workManager.cancelUniqueWork("import-$jobId")
        assertThat(runs(jobId)).isEqualTo(listOf(WorkInfo.State.CANCELLED))

        startup.run()
        assertThat(status(jobId)).isEqualTo("pending")
        assertThat(runs(jobId).last()).isEqualTo(WorkInfo.State.ENQUEUED)

        // It fails again, now with this version: that is recorded, so it is not retried, not
        // even by a start that forgot which version ran last.
        app.runWorker(jobId)
        assertThat(status(jobId)).isEqualTo("failed")
        assertThat(app.jobs.get(jobId)?.appVersionAtFailure).isEqualTo(version.code)
        startup.run()
        assertThat(status(jobId)).isEqualTo("failed")
        startupWith("cleared").run()
        assertThat(status(jobId)).isEqualTo("failed")
    }

    @Test
    fun `the retry after an update does not bring back a receipt deleted since the scan`() =
        runTest {
            // One link imported the receipt; another link to it failed on a changed page first.
            val imported = checkNotNull(app.jobs.get(app.import(MYMARKET)))
            val failed = imported.copy(
                id = "other-link",
                urlIdentity = "other",
                status = "failed",
                outcome = null,
                receiptId = null,
                lastErrorCode = FormatChanged().code.code,
                appVersionAtFailure = version.code - 1,
                requestedAt = ImportHarness.NOW - 60_000,
            )
            app.jobs.insert(failed)
            assertThat(app.repository.deleteReceipt(checkNotNull(imported.receiptId)).isSuccess)
                .isEqualTo(true)

            startup.run()
            val requeued = checkNotNull(app.jobs.get(failed.id))
            assertThat(listOf(requeued.status, requeued.requestedAt))
                .isEqualTo(listOf("pending", failed.requestedAt))
            app.runWorker(failed.id)
            assertThat(app.jobs.get(failed.id)?.outcome).isEqualTo("receipt_deleted")
            assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(0)
        }

    @Test
    fun `a failure no update can fix stays failed`() = runTest {
        app.fetcher.failure = FormatChanged()
        val jobId = app.import(MYMARKET)
        // The receipt was not found: a parser fix does not change that.
        app.database.openHelper.writableDatabase.execSQL(
            "UPDATE import_job SET last_error_code = ? WHERE id = ?",
            arrayOf(ReceiptNotFound().code.code, jobId),
        )
        failedWithOlderVersion(jobId)
        startup.run()
        assertThat(status(jobId)).isEqualTo("failed")
    }

    @Test
    fun `a pending import whose run was lost is queued again`() = runTest {
        val submission = app.service.submit(Fixtures.url(MYMARKET))
        val jobId = (submission as ImportSubmission.Queued).jobId
        app.workManager.cancelUniqueWork("import-$jobId")
        assertThat(runs(jobId)).isEqualTo(listOf(WorkInfo.State.CANCELLED))

        startup.run()
        assertThat(runs(jobId).last()).isEqualTo(WorkInfo.State.ENQUEUED)
        assertThat(status(jobId)).isEqualTo("pending")
    }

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

        startup.run()
        assertThat(waitingRun(jobId).initialDelayMillis).isEqualTo(0L)
        assertThat(status(jobId)).isEqualTo("pending")
    }

    @Test
    fun `a recent import keeps its queued run`() = runTest {
        val jobId = app.queue(MYMARKET)
        queueRunThatNeverStarts(jobId)
        lastTouched(jobId, ImportStartup.STALE_MILLIS - 1)

        startup.run()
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

        startup.run()
        assertThat(waitingRun(jobId).initialDelayMillis).isEqualTo(MONTH)
    }

    @Test
    fun `pending imports are queued again even when the retry after an update fails`() = runTest {
        val jobId = app.queue(MYMARKET)
        app.workManager.cancelUniqueWork("import-$jobId")
        // Preferences that cannot be read: a directory where their file should be.
        folder.root.resolve("broken.preferences_pb").mkdirs()

        startupWith("broken").run()
        assertThat(runs(jobId).last()).isEqualTo(WorkInfo.State.ENQUEUED)
    }

    @Test
    fun `scanning a link whose import lost its run queues it again`() = runTest {
        val jobId = app.queue(MYMARKET)
        app.workManager.cancelUniqueWork("import-$jobId")

        assertThat(app.service.submit(Fixtures.url(MYMARKET)))
            .isEqualTo(ImportSubmission.AlreadyPending(jobId))
        assertThat(runs(jobId).last()).isEqualTo(WorkInfo.State.ENQUEUED)
    }

    private companion object {
        const val MONTH: Long = 30L * 24 * 60 * 60 * 1000
    }
}
