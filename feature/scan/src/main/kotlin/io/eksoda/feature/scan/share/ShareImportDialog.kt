package io.eksoda.feature.scan.share

import androidx.activity.compose.LocalActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.eksoda.feature.scan.ImportFeedback
import io.eksoda.feature.scan.R
import io.eksoda.feature.scan.ReceiptLinks
import io.eksoda.feature.scan.feedbackText

/**
 * "Import this receipt?" for a link, or a picture or PDF of a receipt, shared from another app.
 * The dialog names the website, never the link itself.
 */
@Composable
fun ShareImportDialog(
    shared: SharedReceipt,
    onDismiss: () -> Unit,
    onViewReceipt: (String) -> Unit,
    viewModel: ShareImportViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(shared) { viewModel.open(shared) }
    // The dialog can also leave without a button (a tapped notification opens a receipt): the
    // share is then over too. Not when the screen is only being recreated: it keeps its progress.
    val activity = LocalActivity.current
    DisposableEffect(viewModel) {
        onDispose { if (activity?.isChangingConfigurations != true) viewModel.reset() }
    }
    val dismiss = {
        viewModel.reset()
        onDismiss()
    }

    when (val current = state) {
        ShareImportUiState.Idle -> Unit

        ShareImportUiState.Reading -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.share_reading)) },
            text = { CircularProgressIndicator() },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.scan_cancel)) }
            },
        )

        ShareImportUiState.NoLink -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.share_no_link_title)) },
            text = { Text(stringResource(R.string.share_no_link_body)) },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.ok)) } },
        )

        is ShareImportUiState.Confirm -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.share_title)) },
            text = {
                val host = ReceiptLinks.host(current.link)
                if (host != null) Text(stringResource(R.string.share_body, host))
            },
            confirmButton = {
                TextButton(onClick = viewModel::import) {
                    Text(stringResource(R.string.share_import))
                }
            },
            dismissButton = {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.scan_cancel)) }
            },
        )

        ShareImportUiState.Saving -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.share_title)) },
            text = { CircularProgressIndicator() },
            confirmButton = {},
        )

        is ShareImportUiState.Done -> AlertDialog(
            onDismissRequest = dismiss,
            text = { Text(feedbackText(current.feedback)) },
            confirmButton = {
                val feedback = current.feedback
                if (feedback is ImportFeedback.AlreadyImported) {
                    TextButton(
                        onClick = {
                            viewModel.reset()
                            onViewReceipt(feedback.receiptId)
                        },
                    ) { Text(stringResource(R.string.feedback_view)) }
                } else {
                    TextButton(onClick = dismiss) { Text(stringResource(R.string.ok)) }
                }
            },
            dismissButton = if (current.feedback is ImportFeedback.AlreadyImported) {
                { TextButton(onClick = dismiss) { Text(stringResource(R.string.ok)) } }
            } else {
                null
            },
        )
    }
}
