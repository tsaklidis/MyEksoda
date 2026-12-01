package io.eksoda.feature.scan.share

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.eksoda.core.data.repository.ReceiptRepository
import io.eksoda.feature.scan.ImportFeedback
import io.eksoda.feature.scan.ReceiptLinks
import io.eksoda.feature.scan.toFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface ShareImportUiState {
    /** Nothing shared yet, or the last share was dismissed. */
    data object Idle : ShareImportUiState

    /** A shared picture or PDF is being read for its QR code. */
    data object Reading : ShareImportUiState

    /** What was shared holds no receipt link: no link in the text, no QR code in the file. */
    data object NoLink : ShareImportUiState

    /** A receipt link was found. It is saved only once the user confirms. */
    data class Confirm(val link: String) : ShareImportUiState

    data object Saving : ShareImportUiState

    data class Done(val feedback: ImportFeedback) : ShareImportUiState
}

/**
 * Finds the receipt link in what another app shared (a link in text, or the QR code of a picture
 * or a PDF) and submits it after the user confirms. A file that cannot be read is a file without
 * a code, not a crash. The link stays in memory only and is never logged.
 */
@HiltViewModel
class ShareImportViewModel @Inject constructor(
    private val receipts: ReceiptRepository,
    private val files: SharedFileQrReader,
) : ViewModel() {
    private val _state = MutableStateFlow<ShareImportUiState>(ShareImportUiState.Idle)
    val state: StateFlow<ShareImportUiState> = _state.asStateFlow()

    /** The share on screen: opening it again (the screen was recreated) keeps its progress. */
    private var opened: SharedReceipt? = null
    private var reading: Job? = null

    /**
     * Counts the shares opened. A save still running when the next share opens is not stopped
     * (the receipt is saved), but its answer belongs to a share no longer on screen.
     */
    private var generation = 0

    fun open(shared: SharedReceipt) {
        if (shared == opened) return
        reading?.cancel()
        generation++
        opened = shared
        when (shared) {
            is SharedReceipt.Text -> _state.value = ReceiptLinks.extract(shared.text)
                ?.let { ShareImportUiState.Confirm(it) }
                ?: ShareImportUiState.NoLink

            is SharedReceipt.File -> read(listOf(shared))

            is SharedReceipt.Files -> read(shared.files)

            SharedReceipt.Unreadable -> _state.value = ShareImportUiState.NoLink
        }
    }

    private fun read(filesList: List<SharedReceipt.File>) {
        _state.value = ShareImportUiState.Reading
        reading = viewModelScope.launch {
            val text = try {
                decodeFirstCode(filesList)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            _state.value = when {
                text == null -> ShareImportUiState.NoLink
                ReceiptLinks.isHttpsLink(text) -> ShareImportUiState.Confirm(text)
                else -> ShareImportUiState.Done(ImportFeedback.NotAReceipt)
            }
        }
    }

    private suspend fun decodeFirstCode(filesList: List<SharedReceipt.File>): String? {
        var firstNonLink: String? = null
        for (file in filesList) {
            val text = files.decode(file)?.trim() ?: continue
            if (ReceiptLinks.isHttpsLink(text)) return text
            if (firstNonLink == null) firstNonLink = text
        }
        return firstNonLink
    }

    fun import() {
        val link = (_state.value as? ShareImportUiState.Confirm)?.link ?: return
        _state.value = ShareImportUiState.Saving
        val share = generation
        viewModelScope.launch {
            val feedback = receipts.importReceipt(link).getOrNull()?.toFeedback(number = 1)
                ?: ImportFeedback.Failed
            if (share == generation) _state.value = ShareImportUiState.Done(feedback)
        }
    }

    /** Ready for the next share. */
    fun reset() {
        reading?.cancel()
        reading = null
        opened = null
        generation++
        _state.value = ShareImportUiState.Idle
    }
}
