package io.eksoda.feature.scan.share

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import io.eksoda.core.data.repository.ReceiptRepository
import io.eksoda.core.model.ImportSubmission
import io.eksoda.core.testing.FakeReceiptRepository
import io.eksoda.core.testing.MainDispatcherRule
import io.eksoda.feature.scan.ImportFeedback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** Shared text, and saving what was shared. Files: [ShareImportFileTest]. */
class ShareImportViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val receipts = FakeReceiptRepository()
    private val viewModel = ShareImportViewModel(receipts) { error("no file is read") }
    private val state get() = viewModel.state.value

    @Test
    fun `a shared link is saved only after the user confirms`() = runTest {
        assertThat(state).isEqualTo(ShareImportUiState.Idle)
        viewModel.open(SharedReceipt.Text("look $LINK."))
        assertThat(state).isEqualTo(ShareImportUiState.Confirm(LINK))
        assertThat(receipts.submitted).isEqualTo(emptyList())
        viewModel.import()
        assertThat(receipts.submitted).containsExactly(LINK)
        assertThat(state).isEqualTo(ShareImportUiState.Done(ImportFeedback.Importing(1)))
    }

    @Test
    fun `shared text without a link says so and saves nothing`() = runTest {
        viewModel.open(SharedReceipt.Text("thanks for shopping"))
        assertThat(state).isEqualTo(ShareImportUiState.NoLink)
        viewModel.import()
        assertThat(receipts.submitted).isEqualTo(emptyList())
    }

    @Test
    fun `a share Eksoda does not read is answered, not ignored`() = runTest {
        viewModel.open(SharedReceipt.Unreadable)
        assertThat(state).isEqualTo(ShareImportUiState.NoLink)
    }

    @Test
    fun `a save that ends after the next share opened does not answer for it`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val saving = ShareImportViewModel(slow(gate)) { null }
        saving.open(SharedReceipt.Text(LINK))
        saving.import()
        saving.open(SharedReceipt.Text(OTHER_LINK))
        gate.complete(Unit)
        // The first receipt is saved, and the second still waits for the user.
        assertThat(receipts.submitted).containsExactly(LINK)
        assertThat(saving.state.value).isEqualTo(ShareImportUiState.Confirm(OTHER_LINK))
    }

    @Test
    fun `each submission's answer is what the user is told`() = runTest {
        val answers = listOf(
            ImportSubmission.Queued("job", offline = true) to ImportFeedback.SavedOffline(1),
            ImportSubmission.AlreadyImported(
                "receipt",
            ) to ImportFeedback.AlreadyImported("receipt"),
            ImportSubmission.AlreadyPending("job") to ImportFeedback.AlreadyPending,
            ImportSubmission.Rejected("invalid_url") to ImportFeedback.Rejected("invalid_url"),
        )
        for ((submission, feedback) in answers) {
            receipts.submission = { submission }
            viewModel.reset()
            viewModel.open(SharedReceipt.Text(LINK))
            viewModel.import()
            assertThat(state, name = "$submission").isEqualTo(ShareImportUiState.Done(feedback))
        }
    }

    @Test
    fun `an unexpected error saves nothing and says so`() = runTest {
        receipts.failure = IllegalStateException("database closed")
        viewModel.open(SharedReceipt.Text(LINK))
        viewModel.import()
        assertThat(state).isEqualTo(ShareImportUiState.Done(ImportFeedback.Failed))
    }

    @Test
    fun `a second tap while saving or after is not a second import`() = runTest {
        val gate = CompletableDeferred<Unit>()
        receipts.submission = { ImportSubmission.Queued("job") }
        val saving = ShareImportViewModel(slow(gate)) { null }
        saving.open(SharedReceipt.Text(LINK))
        saving.import()
        assertThat(saving.state.value).isEqualTo(ShareImportUiState.Saving)
        saving.import()
        gate.complete(Unit)
        saving.import()
        assertThat(receipts.submitted).containsExactly(LINK)
        // Reset, the next shared link can be saved, even the same one.
        saving.reset()
        saving.open(SharedReceipt.Text(LINK))
        saving.import()
        assertThat(receipts.submitted).containsExactly(LINK, LINK)
    }

    /** [receipts], whose saves wait for [gate]. */
    private fun slow(gate: CompletableDeferred<Unit>) = object : ReceiptRepository by receipts {
        override suspend fun importReceipt(url: String): Result<ImportSubmission> {
            gate.await()
            return receipts.importReceipt(url)
        }
    }

    private companion object {
        const val LINK = "https://receipts.example.gr/v/1"
        const val OTHER_LINK = "https://receipts.example.gr/v/2"
    }
}
