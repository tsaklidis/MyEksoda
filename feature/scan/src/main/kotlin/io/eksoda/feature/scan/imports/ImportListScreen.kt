package io.eksoda.feature.scan.imports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.ImportJob
import io.eksoda.core.model.ImportOutcome
import io.eksoda.core.model.ImportRemedy
import io.eksoda.core.model.ImportStatus
import io.eksoda.core.ui.component.ConfirmOpenReceiptLinkDialog
import io.eksoda.core.ui.component.DelayedProgressIndicator
import io.eksoda.core.ui.component.EmptyState
import io.eksoda.core.ui.component.MoneyText
import io.eksoda.core.ui.component.openReceiptLink
import io.eksoda.core.ui.text.appLocale
import io.eksoda.core.ui.text.dateFormatter
import io.eksoda.core.ui.text.dayLabel
import io.eksoda.core.ui.text.dayTimeLabel
import io.eksoda.core.ui.text.importErrorRes
import io.eksoda.feature.scan.R
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import io.eksoda.core.ui.R as UiR

@Composable
fun ImportListRoute(
    onBack: () -> Unit,
    onReceiptClick: (String) -> Unit,
    onScan: () -> Unit,
    viewModel: ImportListViewModel = hiltViewModel(),
) {
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val items = viewModel.items.collectAsLazyPagingItems()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val retryFailed = stringResource(R.string.imports_retry_failed)
    val removeFailed = stringResource(R.string.imports_remove_failed)
    val noBrowser = stringResource(UiR.string.receipt_link_no_browser)
    val linkGone = stringResource(R.string.imports_link_gone)
    val openFailed = stringResource(R.string.imports_open_failed)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                ImportListEffect.RetryFailed -> snackbarHostState.showSnackbar(retryFailed)

                ImportListEffect.DismissFailed -> snackbarHostState.showSnackbar(removeFailed)

                is ImportListEffect.OpenLink ->
                    if (!openReceiptLink(context, effect.link)) {
                        snackbarHostState.showSnackbar(noBrowser)
                    }

                ImportListEffect.LinkGone -> snackbarHostState.showSnackbar(linkGone)

                ImportListEffect.OpenFailed -> snackbarHostState.showSnackbar(openFailed)
            }
        }
    }
    ImportListScreen(
        filter = filter,
        items = items,
        onEvent = viewModel::onEvent,
        onBack = onBack,
        onReceiptClick = onReceiptClick,
        onScan = onScan,
        snackbarHostState = snackbarHostState,
    )
}

/** The imports screen, from the local `import_job` table. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportListScreen(
    filter: ImportFilter,
    items: LazyPagingItems<ImportJob>,
    onEvent: (ImportListEvent) -> Unit,
    onBack: () -> Unit,
    onReceiptClick: (String) -> Unit,
    onScan: () -> Unit = {},
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    // The failed import the user asked to remove, until they confirm (an id, never the link).
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    removing?.let { jobId ->
        RemoveDialog(
            onConfirm = {
                removing = null
                onEvent(ImportListEvent.Dismiss(jobId))
            },
            onDismiss = { removing = null },
        )
    }
    // The import whose receipt page the user asked to open, until they confirm (an id as well).
    var opening by rememberSaveable { mutableStateOf<String?>(null) }
    opening?.let { jobId ->
        ConfirmOpenReceiptLinkDialog(
            title = stringResource(R.string.imports_open_title),
            onConfirm = {
                opening = null
                onEvent(ImportListEvent.OpenLink(jobId))
            },
            onDismiss = { opening = null },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.imports_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            FilterRow(selected = filter, onSelect = {
                onEvent(ImportListEvent.FilterChanged(it))
            })
            Box(modifier = Modifier.fillMaxSize()) {
                val refresh = items.loadState.refresh
                when {
                    refresh is LoadState.Loading && items.itemCount == 0 ->
                        DelayedProgressIndicator(Modifier.align(Alignment.Center))

                    items.itemCount == 0 && refresh is LoadState.NotLoading -> EmptyState(
                        title = stringResource(R.string.imports_empty),
                        description = stringResource(R.string.imports_empty_hint),
                        icon = Icons.Default.Inbox,
                    )

                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(count = items.itemCount, key = items.itemKey { it.id }) { index ->
                            val job = items[index] ?: return@items
                            Column(modifier = Modifier.animateItem()) {
                                ImportRow(
                                    job = job,
                                    actions = RowActions(
                                        onRetry = { onEvent(ImportListEvent.Retry(job.id)) },
                                        onScan = onScan,
                                        onRemove = { removing = job.id },
                                        onOpenLink = { opening = job.id },
                                    ),
                                    onOpen = onReceiptClick,
                                )
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterRow(selected: ImportFilter, onSelect: (ImportFilter) -> Unit) {
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ImportFilter.entries.forEach { filter ->
            FilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(filter.label)) },
            )
        }
    }
}

private val ImportFilter.label: Int
    get() = when (this) {
        ImportFilter.ALL -> R.string.imports_filter_all
        ImportFilter.IMPORTING -> R.string.imports_filter_importing
        ImportFilter.FAILED -> R.string.imports_filter_failed
        ImportFilter.DONE -> R.string.imports_filter_done
    }

/**
 * What a row not imported yet offers: Retry (also "Try now" on one waiting after an error), Scan
 * again and Remove on a failed one, and on both the receipt page, to see which receipt it is.
 */
private class RowActions(
    val onRetry: () -> Unit,
    val onScan: () -> Unit,
    val onRemove: () -> Unit,
    val onOpenLink: () -> Unit,
)

@Composable
private fun RemoveDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.imports_remove_title)) },
        text = { Text(stringResource(R.string.imports_remove_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.imports_remove)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.scan_cancel)) }
        },
    )
}

@Composable
private fun ImportRow(job: ImportJob, actions: RowActions, onOpen: (String) -> Unit) {
    val deleted = job.outcome == ImportOutcome.RECEIPT_DELETED
    val receiptId = job.receiptId?.takeIf { job.status == ImportStatus.COMPLETED && !deleted }
    ListItem(
        modifier = if (receiptId != null) {
            Modifier.clickable { onOpen(receiptId) }
        } else {
            Modifier
        },
        leadingContent = { StatusIcon(job, deleted) },
        headlineContent = { Text(job.merchantName ?: job.sourceHost, maxLines = 1) },
        supportingContent = {
            if (job.status == ImportStatus.FAILED) {
                FailedDetail(job, actions)
            } else {
                ImportDetail(job, deleted, actions)
            }
        },
        // None when the detail already says when ("Added: Today, 14:20", "Failed: Thursday,
        // 10:07"): the actions below it then get the row's full width and share a line.
        trailingContent = if (job.timeInDetail) {
            null
        } else {
            {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = timeLabel(job.createdAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (receiptId != null) job.total?.let { MoneyText(money = it) }
                }
            }
        },
    )
}

/** A pending row says when it was added, a failed one when it failed ([FailedDetail]). */
private val ImportJob.timeInDetail: Boolean
    get() = status == ImportStatus.PENDING ||
        (status == ImportStatus.FAILED && finishedAt != null)

/**
 * Why the import failed, what to do about it ([ImportJob.remedy]) and when it failed, with the
 * actions its error allows: Retry when asking again can help, scanning the right link when this
 * one will not import, nothing more when an app update brings the retry; Remove always.
 */
@Composable
private fun FailedDetail(job: ImportJob, actions: RowActions) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(importErrorRes(job.errorCode)),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
        job.remedy?.let { remedy ->
            Text(
                stringResource(remedy.hintRes),
                color = secondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        job.finishedAt?.let { failedAt ->
            Text(
                text = stringResource(R.string.imports_failed_at, dayTimeLabel(failedAt)),
                color = secondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        // Wraps when the labels do not fit on one line (never shortened to capitals).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            when (job.remedy) {
                ImportRemedy.RETRY -> TextButton(onClick = actions.onRetry) {
                    Text(stringResource(R.string.imports_retry))
                }

                // The same link would be refused again: only another one helps.
                ImportRemedy.SCAN_RIGHT_LINK -> TextButton(onClick = actions.onScan) {
                    Text(stringResource(R.string.imports_scan_again))
                }

                ImportRemedy.AFTER_UPDATE, null -> Unit
            }
            TextButton(onClick = actions.onOpenLink) {
                Text(stringResource(R.string.imports_open))
            }
            TextButton(onClick = actions.onRemove) {
                Text(stringResource(R.string.imports_remove))
            }
        }
    }
}

private val ImportRemedy.hintRes: Int
    get() = when (this) {
        ImportRemedy.RETRY -> R.string.imports_hint_retry
        ImportRemedy.AFTER_UPDATE -> R.string.imports_hint_after_update
        ImportRemedy.SCAN_RIGHT_LINK -> R.string.imports_hint_wrong_link
    }

/**
 * A pending or completed import. A pending one says when it was added and offers its receipt
 * page, to see which receipt it is. One waiting for its next attempt after an error
 * ([ImportJob.waiting]) says when and why, explains a receipt not published yet, and offers to
 * try now instead of waiting.
 */
@Composable
private fun ImportDetail(job: ImportJob, deleted: Boolean, actions: RowActions) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val text = when {
        deleted -> stringResource(R.string.imports_receipt_deleted)

        job.status == ImportStatus.COMPLETED -> job.sourceHost

        job.waiting ->
            retryLabel(job.nextAttemptAt, stringResource(importErrorRes(job.errorCode)))

        else -> stringResource(R.string.imports_importing)
    }
    val pending = job.status == ImportStatus.PENDING
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = text, color = secondary, style = MaterialTheme.typography.bodySmall)
        // Most often a receipt the provider has not published yet: not stuck, just early.
        if (job.waiting && job.errorCode == NOT_PUBLISHED_YET) {
            Text(
                text = stringResource(R.string.imports_hint_not_published),
                color = secondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (pending) {
            Text(
                text = stringResource(R.string.imports_added_at, dayTimeLabel(job.createdAt)),
                color = secondary,
                style = MaterialTheme.typography.bodySmall,
            )
            // Wraps when the labels do not fit on one line (never shortened to capitals).
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (job.waiting) {
                    TextButton(onClick = actions.onRetry) {
                        Text(stringResource(R.string.imports_try_now))
                    }
                }
                TextButton(onClick = actions.onOpenLink) {
                    Text(stringResource(R.string.imports_open))
                }
            }
        }
    }
}

/** The engine's code for a receipt the provider does not have yet. */
private const val NOT_PUBLISHED_YET = "receipt_not_found"

/**
 * The time now, read again at the start of every minute while shown, so a waiting row's label
 * moves on by itself: "at 14:20" becomes "soon" once it passes, "tomorrow" becomes today after
 * midnight, even when nothing in the database changes (an offline phone).
 */
@Composable
private fun minuteClock(): Instant {
    val now by produceState(Instant.now()) {
        while (true) {
            delay(millisToNextMinute(value))
            value = Instant.now()
        }
    }
    return now
}

/** "Retrying tomorrow at 09:12: The receipt isn't published yet." ([retryTime]). */
@Composable
private fun retryLabel(at: Instant?, error: String): String {
    val locale = appLocale()
    val clock = dateFormatter("HH:mm", locale)
    val now = minuteClock()
    val time = at?.let { retryTime(it, now, ZoneId.systemDefault()) } ?: RetryTime.Soon
    return when (time) {
        RetryTime.Soon -> stringResource(R.string.imports_retrying_soon, error)

        is RetryTime.Today ->
            stringResource(R.string.imports_retrying, time.time.format(clock), error)

        is RetryTime.Tomorrow ->
            stringResource(R.string.imports_retrying_tomorrow, time.time.format(clock), error)

        is RetryTime.OnDay -> stringResource(
            R.string.imports_retrying_on,
            time.date.format(dateFormatter("d MMM", locale)),
            time.time.format(clock),
            error,
        )
    }
}

@Composable
private fun StatusIcon(job: ImportJob, deleted: Boolean) {
    val status = job.status
    when {
        deleted -> Icon(
            Icons.Default.Delete,
            contentDescription = stringResource(R.string.imports_receipt_deleted),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Not the hourglass of one being imported: it waits for a set time.
        job.waiting -> Icon(
            Icons.Default.Update,
            contentDescription = stringResource(R.string.imports_waiting),
            tint = EksodaTheme.colors.compare,
        )

        status == ImportStatus.PENDING -> Icon(
            Icons.Default.HourglassTop,
            contentDescription = stringResource(R.string.imports_filter_importing),
            tint = EksodaTheme.colors.compare,
        )

        status == ImportStatus.COMPLETED -> Icon(
            Icons.Default.CheckCircle,
            contentDescription = stringResource(R.string.imports_filter_done),
            tint = EksodaTheme.colors.ink2,
        )

        else -> Icon(
            Icons.Default.Error,
            contentDescription = stringResource(R.string.imports_filter_failed),
            tint = MaterialTheme.colorScheme.error,
        )
    }
}

/** Today: the time; otherwise the day. Shown in the phone's timezone. */
@Composable
private fun timeLabel(instant: Instant): String {
    val zone = ZoneId.systemDefault()
    val date = instant.atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return if (date == today) clockTime(instant) else dayLabel(date, today)
}

@Composable
private fun clockTime(instant: Instant): String = dateFormatter("HH:mm", appLocale())
    .format(instant.atZone(ZoneId.systemDefault()))
