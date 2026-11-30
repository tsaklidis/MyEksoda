package io.eksoda.core.data.imports

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.model.ImportSubmission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * One link's identity is one job, and one receipt's keys are one receipt, however many
 * submissions, runs or links race for it (ImportConsistencyTest has the rest of the contract).
 */
@RunWith(AndroidJUnit4::class)
class ImportRaceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness

    /** Two threads, so the racing calls really run at once. */
    private val threads: ExecutorCoroutineDispatcher =
        Executors.newFixedThreadPool(2).asCoroutineDispatcher()

    @Before
    fun setUp() {
        app = ImportHarness(folder.root)
        app.fetcher.serve(MYMARKET)
    }

    @After
    fun tearDown() {
        threads.close()
        // A failed setUp keeps its own error.
        if (::app.isInitialized) app.close()
    }

    /** Two runs both reach the fetch (both claimed their job) before either goes on. */
    private fun bothFetchBeforeEitherWrites() {
        val arrived = AtomicInteger()
        val both = CompletableDeferred<Unit>()
        app.fetcher.hold = {
            if (arrived.incrementAndGet() == 2) both.complete(Unit)
            both.await()
        }
    }

    private suspend fun runAtOnce(jobIds: List<String>) = withContext(threads) {
        jobIds.map { async { app.runWorker(it) } }.awaitAll()
    }

    @Test
    fun `the same link submitted twice at once is one job`() = runTest {
        val submissions = withContext(threads) {
            List(2) { async { app.service.submit(Fixtures.url(MYMARKET)) } }.awaitAll()
        }
        val jobId = submissions.filterIsInstance<ImportSubmission.Queued>().single().jobId
        assertThat(submissions)
            .containsExactlyInAnyOrder(
                ImportSubmission.Queued(jobId),
                ImportSubmission.AlreadyPending(jobId),
            )
        assertThat(app.count("SELECT COUNT(*) FROM import_job")).isEqualTo(1)
    }

    @Test
    fun `two runs of one job at once store one receipt`() = runTest {
        val jobId = app.queue(MYMARKET)
        bothFetchBeforeEitherWrites()
        runAtOnce(listOf(jobId, jobId))

        val job = checkNotNull(app.jobs.get(jobId))
        assertThat(listOf(job.status, job.outcome, job.attemptCount))
            .isEqualTo(listOf("completed", "created", 2))
        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
        assertThat(app.count("SELECT COUNT(*) FROM receipt_item")).isEqualTo(7)
        assertThat(app.count("SELECT COUNT(*) FROM merchant")).isEqualTo(1)
    }

    @Test
    fun `two links to one receipt imported at once store one receipt`() = runTest {
        val first = app.queue(MYMARKET)
        // Another link form of the same receipt: another job, the same receipt keys.
        val second = checkNotNull(app.jobs.get(first)).copy(id = "second", urlIdentity = "other")
        app.jobs.insert(second)
        bothFetchBeforeEitherWrites()
        runAtOnce(listOf(first, second.id))

        assertThat(app.count("SELECT COUNT(*) FROM receipt")).isEqualTo(1)
        assertThat(app.count("SELECT COUNT(*) FROM receipt_item")).isEqualTo(7)
        val jobs = listOf(first, second.id).map { checkNotNull(app.jobs.get(it)) }
        assertThat(jobs.map { it.outcome })
            .containsExactlyInAnyOrder(Persister.OUTCOME_CREATED, Persister.OUTCOME_DUPLICATE)
        assertThat(jobs.map { it.receiptId }.distinct().single()).isNotNull()
        assertThat(jobs.map { it.status }.distinct().single()).isEqualTo("completed")
        assertThat(jobs.firstNotNullOfOrNull { it.lastErrorCode }).isNull()
    }
}
