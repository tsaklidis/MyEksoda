package io.eksoda.feature.scan.share

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import io.eksoda.core.testing.FakeReceiptRepository
import io.eksoda.core.testing.MainDispatcherRule
import io.eksoda.feature.scan.ImportFeedback
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A picture or a PDF shared with Eksoda: read for its code, then confirmed like a link. */
@RunWith(AndroidJUnit4::class)
class ShareImportFileTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val receipts = FakeReceiptRepository()

    /** What each shared file holds: its code's text, or an error reading it. */
    private val files = mutableMapOf<Uri, Result<String?>>()
    private val read = mutableListOf<SharedReceipt.File>()
    private val viewModel = ShareImportViewModel(receipts) { file ->
        read += file
        files.getValue(file.uri).getOrThrow()
    }
    private val state get() = viewModel.state.value

    private fun file(content: Result<String?>, type: String = SharedReceipt.PDF) =
        SharedReceipt.File(Uri.parse("content://shop.app.files/receipt/${files.size}"), type)
            .also { files[it.uri] = content }

    @Test
    fun `a shared PDF or picture is read for its code, then confirmed like a link`() = runTest {
        for (type in listOf(SharedReceipt.PDF, "image/png")) {
            viewModel.reset()
            val shared = file(Result.success(LINK), type)
            viewModel.open(shared)
            assertThat(state, name = type).isEqualTo(ShareImportUiState.Confirm(LINK))
            assertThat(read.last()).isEqualTo(shared)
        }
        assertThat(receipts.submitted).isEqualTo(emptyList())
        viewModel.import()
        assertThat(receipts.submitted).containsExactly(LINK)
    }

    @Test
    fun `multiple files are decoded in order until an https link is found`() = runTest {
        viewModel.reset()
        val noCode = file(Result.success(null))
        val loyalty = file(Result.success("LIDLPLUS:1234"))
        val receipt = file(Result.success(LINK))
        viewModel.open(SharedReceipt.Files(listOf(noCode, loyalty, receipt)))
        assertThat(state).isEqualTo(ShareImportUiState.Confirm(LINK))
        assertThat(read).containsExactly(noCode, loyalty, receipt)
    }

    @Test
    fun `a code with space around it is confirmed and saved trimmed`() = runTest {
        viewModel.open(file(Result.success(" $LINK\n")))
        assertThat(state).isEqualTo(ShareImportUiState.Confirm(LINK))
        viewModel.import()
        assertThat(receipts.submitted).containsExactly(LINK)
    }

    @Test
    fun `the dialog says it is reading until the file's code is found`() = runTest {
        val gate = CompletableDeferred<String?>()
        val slow = ShareImportViewModel(receipts) { gate.await() }
        slow.open(file(Result.success(LINK)))
        assertThat(slow.state.value).isEqualTo(ShareImportUiState.Reading)
        slow.import()
        assertThat(receipts.submitted).isEqualTo(emptyList())
        gate.complete(LINK)
        assertThat(slow.state.value).isEqualTo(ShareImportUiState.Confirm(LINK))
    }

    @Test
    fun `a file without a code, or one that cannot be read, has no link`() = runTest {
        viewModel.open(file(Result.success(null)))
        assertThat(state).isEqualTo(ShareImportUiState.NoLink)
        viewModel.reset()
        viewModel.open(file(Result.failure(SecurityException("the PDF has a password"))))
        assertThat(state).isEqualTo(ShareImportUiState.NoLink)
        assertThat(receipts.submitted).isEqualTo(emptyList())
    }

    @Test
    fun `a file whose code is not an https link is not a receipt`() = runTest {
        for (text in listOf("http://receipts.example.gr/v/1", "LIDL-PLUS:1234", "https://a b")) {
            viewModel.reset()
            viewModel.open(file(Result.success(text)))
            assertThat(state, name = text)
                .isEqualTo(ShareImportUiState.Done(ImportFeedback.NotAReceipt))
        }
        assertThat(receipts.submitted).isEqualTo(emptyList())
    }

    @Test
    fun `the same share opened again keeps its progress, a new one starts over`() = runTest {
        val shared = file(Result.success(LINK))
        viewModel.open(shared)
        viewModel.import()
        // The screen was recreated: the dialog opens the same share again.
        viewModel.open(shared)
        assertThat(state).isEqualTo(ShareImportUiState.Done(ImportFeedback.Importing(1)))
        assertThat(read).containsExactly(shared)
        viewModel.open(SharedReceipt.Text(OTHER_LINK))
        assertThat(state).isEqualTo(ShareImportUiState.Confirm(OTHER_LINK))
        // Once dismissed, the same file shared again is read again.
        viewModel.reset()
        viewModel.open(shared)
        assertThat(read).containsExactly(shared, shared)
    }

    @Test
    fun `cancelling while a file is read drops what it finds`() = runTest {
        val gate = CompletableDeferred<String?>()
        val slow = ShareImportViewModel(receipts) { gate.await() }
        slow.open(file(Result.success(LINK)))
        slow.reset()
        gate.complete(LINK)
        assertThat(slow.state.value).isEqualTo(ShareImportUiState.Idle)
    }

    private companion object {
        const val LINK = "https://receipts.example.gr/v/1"
        const val OTHER_LINK = "https://receipts.example.gr/v/2"
    }
}
