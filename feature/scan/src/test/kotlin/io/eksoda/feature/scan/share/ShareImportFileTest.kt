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

    /** A share of one file or more, as the share sheet hands them over. */
    private fun share(vararg shared: SharedReceipt.File) = SharedReceipt.Files(shared.toList())

    private fun share(content: Result<String?>) = share(file(content))

    @Test
    fun `a shared PDF or picture is read for its code, then confirmed like a link`() = runTest {
        for (type in listOf(SharedReceipt.PDF, "image/png")) {
            viewModel.reset()
            val shared = file(Result.success(LINK), type)
            viewModel.open(share(shared))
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
        val after = file(Result.success(OTHER_LINK))
        viewModel.open(share(noCode, loyalty, receipt, after))
        assertThat(state).isEqualTo(ShareImportUiState.Confirm(LINK))
        assertThat(read).containsExactly(noCode, loyalty, receipt)
    }

    @Test
    fun `a file that cannot be read does not stop the next one from being read`() = runTest {
        val unreadable = file(Result.failure(SecurityException("the PDF has a password")))
        val receipt = file(Result.success(LINK))
        viewModel.open(share(unreadable, receipt))
        assertThat(state).isEqualTo(ShareImportUiState.Confirm(LINK))
    }

    @Test
    fun `with no link among the files, the first other code says it is not a receipt`() = runTest {
        viewModel.open(
            share(file(Result.success("  ")), file(Result.success("LIDLPLUS:1234"))),
        )
        assertThat(state).isEqualTo(ShareImportUiState.Done(ImportFeedback.NotAReceipt))
    }

    @Test
    fun `a code with space around it is confirmed and saved trimmed`() = runTest {
        viewModel.open(share(Result.success(" $LINK\n")))
        assertThat(state).isEqualTo(ShareImportUiState.Confirm(LINK))
        viewModel.import()
        assertThat(receipts.submitted).containsExactly(LINK)
    }

    @Test
    fun `the dialog says it is reading until the file's code is found`() = runTest {
        val gate = CompletableDeferred<String?>()
        val slow = ShareImportViewModel(receipts) { gate.await() }
        slow.open(share(Result.success(LINK)))
        assertThat(slow.state.value).isEqualTo(ShareImportUiState.Reading)
        slow.import()
        assertThat(receipts.submitted).isEqualTo(emptyList())
        gate.complete(LINK)
        assertThat(slow.state.value).isEqualTo(ShareImportUiState.Confirm(LINK))
    }

    @Test
    fun `a file without a code, or one that cannot be read, has no link`() = runTest {
        viewModel.open(share(Result.success(null)))
        assertThat(state).isEqualTo(ShareImportUiState.NoLink)
        viewModel.reset()
        viewModel.open(share(Result.failure(SecurityException("the PDF has a password"))))
        assertThat(state).isEqualTo(ShareImportUiState.NoLink)
        assertThat(receipts.submitted).isEqualTo(emptyList())
    }

    @Test
    fun `a file whose code is not an https link is not a receipt`() = runTest {
        for (text in listOf("http://receipts.example.gr/v/1", "LIDL-PLUS:1234", "https://a b")) {
            viewModel.reset()
            viewModel.open(share(Result.success(text)))
            assertThat(state, name = text)
                .isEqualTo(ShareImportUiState.Done(ImportFeedback.NotAReceipt))
        }
        assertThat(receipts.submitted).isEqualTo(emptyList())
    }

    @Test
    fun `the same share opened again keeps its progress, a new one starts over`() = runTest {
        val file = file(Result.success(LINK))
        viewModel.open(share(file))
        viewModel.import()
        // The screen was recreated: the dialog opens the same share again.
        viewModel.open(share(file))
        assertThat(state).isEqualTo(ShareImportUiState.Done(ImportFeedback.Importing(1)))
        assertThat(read).containsExactly(file)
        viewModel.open(SharedReceipt.Text(OTHER_LINK))
        assertThat(state).isEqualTo(ShareImportUiState.Confirm(OTHER_LINK))
        // Once dismissed, the same file shared again is read again.
        viewModel.reset()
        viewModel.open(share(file))
        assertThat(read).containsExactly(file, file)
    }

    @Test
    fun `cancelling while a file is read drops what it finds`() = runTest {
        val gate = CompletableDeferred<String?>()
        val slow = ShareImportViewModel(receipts) { gate.await() }
        slow.open(share(Result.success(LINK)))
        slow.reset()
        gate.complete(LINK)
        assertThat(slow.state.value).isEqualTo(ShareImportUiState.Idle)
    }

    private companion object {
        const val LINK = "https://receipts.example.gr/v/1"
        const val OTHER_LINK = "https://receipts.example.gr/v/2"
    }
}
