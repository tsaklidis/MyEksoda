package io.eksoda.feature.scan.imports

import androidx.paging.testing.asSnapshot
import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import io.eksoda.core.model.ImportJob
import io.eksoda.core.model.ImportStatus
import io.eksoda.core.testing.FakeReceiptRepository
import io.eksoda.core.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ImportListViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val receipts = FakeReceiptRepository().apply {
        jobs.value = listOf(
            job("pending", ImportStatus.PENDING),
            job("failed", ImportStatus.FAILED),
            job("done", ImportStatus.COMPLETED),
        )
    }
    private val viewModel = ImportListViewModel(receipts)

    @Test
    fun `every import is listed until a filter narrows the list by status`() = runTest {
        assertThat(viewModel.filter.value).isEqualTo(ImportFilter.ALL)
        assertThat(viewModel.items.asSnapshot().map { it.id })
            .containsExactly("pending", "failed", "done")
        val expected = mapOf(
            ImportFilter.IMPORTING to "pending",
            ImportFilter.FAILED to "failed",
            ImportFilter.DONE to "done",
        )
        for ((filter, id) in expected) {
            viewModel.onEvent(ImportListEvent.FilterChanged(filter))
            assertThat(viewModel.filter.value).isEqualTo(filter)
            assertThat(viewModel.items.asSnapshot().map { it.id }, name = "$filter")
                .containsExactly(id)
        }
    }

    @Test
    fun `status transitions from pending to imported or failed update the item list`() = runTest {
        assertThat(viewModel.items.asSnapshot().map { it.id to it.status }).containsExactly(
            "pending" to ImportStatus.PENDING,
            "failed" to ImportStatus.FAILED,
            "done" to ImportStatus.COMPLETED,
        )

        // PENDING -> COMPLETED
        receipts.jobs.value = listOf(
            job("pending", ImportStatus.COMPLETED),
            job("failed", ImportStatus.FAILED),
            job("done", ImportStatus.COMPLETED),
        )
        advanceUntilIdle()

        assertThat(viewModel.items.asSnapshot().map { it.id to it.status }).containsExactly(
            "pending" to ImportStatus.COMPLETED,
            "failed" to ImportStatus.FAILED,
            "done" to ImportStatus.COMPLETED,
        )

        // PENDING -> FAILED
        receipts.jobs.value = listOf(
            job("pending", ImportStatus.FAILED),
            job("failed", ImportStatus.FAILED),
            job("done", ImportStatus.COMPLETED),
        )
        advanceUntilIdle()

        assertThat(viewModel.items.asSnapshot().map { it.id to it.status }).containsExactly(
            "pending" to ImportStatus.FAILED,
            "failed" to ImportStatus.FAILED,
            "done" to ImportStatus.COMPLETED,
        )

        // Appears under FAILED filter
        viewModel.onEvent(ImportListEvent.FilterChanged(ImportFilter.FAILED))
        advanceUntilIdle()
        assertThat(viewModel.items.asSnapshot().map { it.id }).containsExactly("pending", "failed")
    }

    @Test
    fun `retrying a failed job succeeds when repository operation succeeds`() = runTest {
        viewModel.effects.test {
            viewModel.onEvent(ImportListEvent.Retry("failed"))
            advanceUntilIdle()
            expectNoEvents()
        }
        assertThat(receipts.calls).containsExactly("retryImport(failed)")
    }

    @Test
    fun `retrying a failed job emits RetryFailed effect when repository fails`() = runTest {
        receipts.failNext("retryImport")
        viewModel.effects.test {
            viewModel.onEvent(ImportListEvent.Retry("failed"))
            advanceUntilIdle()
            assertThat(awaitItem()).isEqualTo(ImportListEffect.RetryFailed)
        }
        assertThat(receipts.calls).containsExactly("retryImport(failed)")
    }

    @Test
    fun `job list updates dynamically when status filter is applied and status changes`() =
        runTest {
            viewModel.onEvent(ImportListEvent.FilterChanged(ImportFilter.IMPORTING))
            advanceUntilIdle()
            assertThat(viewModel.items.asSnapshot().map { it.id }).containsExactly("pending")

            receipts.jobs.value = listOf(
                job("pending", ImportStatus.COMPLETED),
                job("failed", ImportStatus.FAILED),
                job("done", ImportStatus.COMPLETED),
            )
            advanceUntilIdle()

            assertThat(viewModel.items.asSnapshot().map { it.id }).containsExactly()
        }

    @Test
    fun `a retry goes to the repository, and a refused one says so`() = runTest {
        viewModel.effects.test {
            viewModel.onEvent(ImportListEvent.Retry("failed"))
            expectNoEvents()
            receipts.failure = IllegalStateException("only a failed import can be retried")
            viewModel.onEvent(ImportListEvent.Retry("done"))
            assertThat(awaitItem()).isEqualTo(ImportListEffect.RetryFailed)
        }
        assertThat(receipts.calls).containsExactly("retryImport(failed)", "retryImport(done)")
    }

    @Test
    fun `a dismissed failed import leaves the list, and a refused one says so`() = runTest {
        viewModel.effects.test {
            viewModel.onEvent(ImportListEvent.Dismiss("failed"))
            expectNoEvents()
            receipts.failNext("dismissImport")
            viewModel.onEvent(ImportListEvent.Dismiss("done"))
            assertThat(awaitItem()).isEqualTo(ImportListEffect.DismissFailed)
        }
        assertThat(receipts.calls).containsExactly("dismissImport(failed)", "dismissImport(done)")
        assertThat(viewModel.items.asSnapshot().map { it.id }).containsExactly("pending", "done")
    }

    @Test
    fun `a confirmed open sends the pending import's link to the browser, never in its text`() =
        runTest {
            receipts.importLinks =
                mapOf("pending" to "https://receipts.example.gr/r/made-up-secret")
            viewModel.effects.test {
                viewModel.onEvent(ImportListEvent.OpenLink("pending"))
                val effect = awaitItem() as ImportListEffect.OpenLink
                assertThat(effect.link).isEqualTo("https://receipts.example.gr/r/made-up-secret")
                // Logged or printed by accident, the effect still hides the link.
                assertThat(effect.toString()).isEqualTo("OpenLink(<link>)")
            }
        }

    @Test
    fun `an import done meanwhile has no link to open, and the screen says so`() = runTest {
        viewModel.effects.test {
            viewModel.onEvent(ImportListEvent.OpenLink("done"))
            assertThat(awaitItem()).isEqualTo(ImportListEffect.LinkGone)
        }
    }

    @Test
    fun `a link that cannot be read says so instead of crashing`() = runTest {
        receipts.importLinks = mapOf("pending" to "https://receipts.example.gr/r/made-up-secret")
        receipts.readFailure = IllegalStateException("database locked")
        viewModel.effects.test {
            viewModel.onEvent(ImportListEvent.OpenLink("pending"))
            assertThat(awaitItem()).isEqualTo(ImportListEffect.OpenFailed)
        }
    }

    private fun job(id: String, status: ImportStatus) = ImportJob(
        id = id,
        status = status,
        outcome = null,
        providerCode = "impact",
        sourceHost = "receipts.example.gr",
        createdAt = Instant.EPOCH,
        finishedAt = null,
        receiptId = null,
        errorCode = null,
        nextAttemptAt = null,
        merchantName = null,
        total = null,
    )
}
