package io.eksoda.core.ui.component

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.eksoda.core.ui.R

/**
 * Opens a receipt link (a receipt's "Open original", an import's "Open receipt page") in a
 * Custom Tab with sharing turned off: the link works like a password. Call it only after the user
 * confirmed in [ConfirmOpenReceiptLinkDialog]; never copy the link or put it in a share intent.
 * False when no browser can open it: show [R.string.receipt_link_no_browser].
 */
fun openReceiptLink(context: Context, link: String): Boolean = try {
    CustomTabsIntent.Builder()
        .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
        .build()
        .launchUrl(context, Uri.parse(link))
    true
} catch (_: ActivityNotFoundException) {
    false
}

/**
 * Asks before a receipt link leaves Eksoda for the browser, saying why it matters (the link works
 * like a password). One wording for every screen that opens one; [title] names what opens.
 */
@Composable
fun ConfirmOpenReceiptLinkDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(stringResource(R.string.receipt_link_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.receipt_link_open)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.receipt_link_cancel)) }
        },
    )
}
