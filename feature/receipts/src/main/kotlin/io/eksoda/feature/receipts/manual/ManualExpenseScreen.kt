package io.eksoda.feature.receipts.manual

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.eksoda.core.designsystem.component.CategoryIcon
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.Category
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.ui.component.DelayedProgressIndicator
import io.eksoda.core.ui.text.appLocale
import io.eksoda.core.ui.text.categoryName
import io.eksoda.core.ui.text.currencySymbol
import io.eksoda.core.ui.text.dateFormatter
import io.eksoda.feature.receipts.R
import io.eksoda.feature.receipts.list.paymentLabel
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

@Composable
fun ManualExpenseRoute(onDone: () -> Unit, viewModel: ManualExpenseViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val failed = stringResource(R.string.detail_save_failed)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                ManualExpenseEffect.Saved, ManualExpenseEffect.Deleted -> onDone()
                ManualExpenseEffect.Failed -> snackbarHostState.showSnackbar(failed)
            }
        }
    }
    ManualExpenseScreen(state, viewModel::onEvent, onBack = onDone, snackbarHostState)
}

/**
 * An expense without a receipt: the amount, how it was paid, its category, the day, and an
 * optional description and note. The same screen changes one (opened from its row).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualExpenseScreen(
    state: ManualExpenseUiState,
    onEvent: (ManualExpenseEvent) -> Unit,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.manual_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    if (state.editing && !state.missing && !state.loading) {
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Default.Delete, stringResource(R.string.manual_delete))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            val text = state.text
            when {
                state.missing -> Text(
                    text = stringResource(R.string.manual_missing),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )

                state.loading || text == null ->
                    DelayedProgressIndicator(modifier = Modifier.align(Alignment.Center))

                else -> ManualExpenseForm(state, text, onEvent)
            }
        }
    }
    if (confirmDelete) {
        DeleteDialog(
            onConfirm = {
                confirmDelete = false
                onEvent(ManualExpenseEvent.Delete)
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun ManualExpenseForm(
    state: ManualExpenseUiState,
    text: ManualExpenseText,
    onEvent: (ManualExpenseEvent) -> Unit,
) {
    // The texts live here while they are typed (seeded once from the expense being changed, the
    // amount with this language's decimal separator); the ViewModel gets every change, and all
    // of them again whenever the form starts (after the process was recreated, it has none).
    val locale = appLocale()
    var amount by rememberSaveable(text) { mutableStateOf(amountInput(text.amount, locale)) }
    var description by rememberSaveable(text) { mutableStateOf(text.description) }
    var note by rememberSaveable(text) { mutableStateOf(text.note) }
    LaunchedEffect(text) {
        onEvent(ManualExpenseEvent.AmountChanged(amount))
        onEvent(ManualExpenseEvent.DescriptionChanged(description))
        onEvent(ManualExpenseEvent.NoteChanged(note))
    }
    val error = state.error
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val linesTotal = state.linesTotal
        // With lines, the amount is their sum: shown, not typed.
        OutlinedTextField(
            value = if (linesTotal != null) {
                amountInput(linesTotal.toPlainString(), locale)
            } else {
                amount
            },
            onValueChange = {
                amount = it
                onEvent(ManualExpenseEvent.AmountChanged(it))
            },
            readOnly = linesTotal != null,
            label = { Text(stringResource(R.string.manual_amount)) },
            suffix = { Text(currencySymbol(state.currency, locale)) },
            isError = error?.isAboutAmount == true,
            supportingText = when {
                error?.isAboutAmount == true -> {
                    { Text(errorText(error)) }
                }

                linesTotal != null -> {
                    { Text(stringResource(R.string.manual_amount_from_lines)) }
                }

                else -> null
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Next,
            ),
            textStyle = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.fillMaxWidth(),
        )
        PaymentChoice(
            methods = state.paymentMethods,
            selected = state.paymentMethod,
            error = error?.takeIf { it == ManualExpenseError.PAYMENT_METHOD },
            onSelect = { onEvent(ManualExpenseEvent.PaymentMethodChanged(it)) },
        )
        CategoryField(
            categories = state.categories,
            selectedId = state.categoryId,
            error = error?.takeIf { it == ManualExpenseError.CATEGORY_NOT_FOUND },
            onSelect = { onEvent(ManualExpenseEvent.CategoryChanged(it)) },
        )
        state.date?.let { date ->
            DateField(
                date = date,
                today = state.today ?: date,
                error = error?.takeIf { it == ManualExpenseError.DATE_IN_FUTURE },
                onPick = { onEvent(ManualExpenseEvent.DateChanged(it)) },
            )
        }
        OutlinedTextField(
            value = description,
            onValueChange = {
                description = it
                onEvent(ManualExpenseEvent.DescriptionChanged(it))
            },
            label = { Text(stringResource(R.string.manual_description)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Next,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        ShopField(
            merchants = state.merchants,
            selectedId = state.merchantId,
            error = error?.takeIf { it == ManualExpenseError.MERCHANT_NOT_FOUND },
            onSelect = { onEvent(ManualExpenseEvent.MerchantChanged(it)) },
        )
        LinesSection(
            lines = state.lines,
            currency = state.currency,
            suggestions = state.productSuggestions,
            error = error?.takeIf { it in ManualExpenseViewModel.LINE_ERRORS },
            onEvent = onEvent,
        )
        OutlinedTextField(
            value = note,
            onValueChange = {
                note = it
                onEvent(ManualExpenseEvent.NoteChanged(it))
            },
            label = { Text(stringResource(R.string.manual_note)) },
            minLines = 3,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(R.string.manual_hint),
            style = MaterialTheme.typography.bodySmall,
            color = EksodaTheme.colors.ink2,
        )
        Button(
            onClick = { onEvent(ManualExpenseEvent.Save) },
            enabled = !state.saving,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.manual_save)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaymentChoice(
    methods: List<PaymentMethod>,
    selected: PaymentMethod?,
    error: ManualExpenseError?,
    onSelect: (PaymentMethod) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.manual_paid_with),
            style = MaterialTheme.typography.labelLarge,
            color = EksodaTheme.colors.ink2,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            methods.forEach { method ->
                FilterChip(
                    selected = method == selected,
                    onClick = { onSelect(method) },
                    label = { Text(paymentLabel(method)?.let { stringResource(it) }.orEmpty()) },
                )
            }
        }
        if (error != null) {
            Text(
                text = errorText(error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** The app's categories (the same ones products and shops use), and "No category". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryField(
    categories: List<Category>,
    selectedId: String?,
    error: ManualExpenseError?,
    onSelect: (String?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val named = categories.map { it to categoryName(it) }.sortedBy { it.second }
    val selected = named.firstOrNull { it.first.id == selectedId }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = selected?.second ?: stringResource(R.string.manual_no_category),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.manual_category)) },
            leadingIcon = { CategoryIcon(selected?.first?.slug) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            isError = error != null,
            supportingText = error?.let { { Text(errorText(it)) } },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.manual_no_category)) },
                onClick = {
                    open = false
                    onSelect(null)
                },
            )
            named.forEach { (category, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    leadingIcon = { CategoryIcon(category.slug) },
                    onClick = {
                        open = false
                        onSelect(category.id)
                    },
                )
            }
        }
    }
}

/** The day, picked from a calendar that ends today. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(
    date: LocalDate,
    today: LocalDate,
    error: ManualExpenseError?,
    onPick: (LocalDate) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val pressed = remember { MutableInteractionSource() }
    LaunchedEffect(pressed) {
        pressed.interactions.collect { if (it is PressInteraction.Release) open = true }
    }
    val locale = appLocale()
    OutlinedTextField(
        value = date.format(dateFormatter(DATE_PATTERN, locale)),
        onValueChange = {},
        readOnly = true,
        label = { Text(stringResource(R.string.manual_date)) },
        trailingIcon = { Icon(Icons.Default.CalendarMonth, contentDescription = null) },
        isError = error != null,
        supportingText = error?.let { { Text(errorText(it)) } },
        singleLine = true,
        interactionSource = pressed,
        modifier = Modifier.fillMaxWidth(),
    )
    if (open) {
        // The picker counts days as UTC midnights.
        val lastDay = today.toUtcMillis()
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = date.toUtcMillis(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    utcTimeMillis <= lastDay

                override fun isSelectableYear(year: Int): Boolean = year <= today.year
            },
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        open = false
                        picker.selectedDateMillis?.let { onPick(it.toUtcDate()) }
                    },
                ) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) }
            },
        ) { DatePicker(state = picker) }
    }
}

@Composable
private fun DeleteDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manual_delete_title)) },
        text = { Text(stringResource(R.string.manual_delete_body)) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) { Text(stringResource(R.string.manual_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private val ManualExpenseError.isAboutAmount: Boolean
    get() = this == ManualExpenseError.AMOUNT_MISSING ||
        this == ManualExpenseError.AMOUNT_UNREADABLE ||
        this == ManualExpenseError.AMOUNT_NOT_POSITIVE ||
        this == ManualExpenseError.AMOUNT_TOO_PRECISE ||
        this == ManualExpenseError.AMOUNT_TOO_LARGE

@Composable
internal fun errorText(error: ManualExpenseError): String = stringResource(
    when (error) {
        ManualExpenseError.AMOUNT_MISSING -> R.string.manual_error_amount_missing
        ManualExpenseError.AMOUNT_UNREADABLE -> R.string.manual_error_amount_unreadable
        ManualExpenseError.AMOUNT_NOT_POSITIVE -> R.string.manual_error_amount_not_positive
        ManualExpenseError.AMOUNT_TOO_PRECISE -> R.string.manual_error_amount_too_precise
        ManualExpenseError.AMOUNT_TOO_LARGE -> R.string.manual_error_amount_too_large
        ManualExpenseError.PAYMENT_METHOD -> R.string.manual_error_payment
        ManualExpenseError.DATE_IN_FUTURE -> R.string.manual_error_date
        ManualExpenseError.CATEGORY_NOT_FOUND -> R.string.manual_error_category
        ManualExpenseError.MERCHANT_NOT_FOUND -> R.string.manual_error_shop
        ManualExpenseError.PRODUCT_NOT_FOUND -> R.string.manual_error_product
        ManualExpenseError.TOO_MANY_LINES -> R.string.manual_error_too_many_lines
        ManualExpenseError.LINE_QUANTITY -> R.string.manual_error_line
        ManualExpenseError.LINE_UNIT -> R.string.manual_error_line
        ManualExpenseError.LINE_AMOUNT -> R.string.manual_error_line
        ManualExpenseError.NOT_FOUND -> R.string.manual_missing
    },
)

private const val DATE_PATTERN = "EEEE d MMMM yyyy"

/**
 * A stored amount ("4.50", plain) as this language writes it for editing: "4,50" in Greek. Text
 * that is not a plain amount is left as it is. Never grouped, so `parseMoneyInput` reads it back.
 */
internal fun amountInput(plain: String, locale: Locale): String {
    val value = plain.toBigDecimalOrNull() ?: return plain
    val format = NumberFormat.getNumberInstance(locale)
    format.isGroupingUsed = false
    format.minimumFractionDigits = CENTS
    format.maximumFractionDigits = CENTS
    return format.format(value)
}

private const val CENTS = 2

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate(): LocalDate =
    Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@Preview
@Composable
private fun ManualExpenseScreenPreview() {
    EksodaTheme {
        ManualExpenseScreen(
            state = ManualExpenseUiState(
                loading = false,
                today = LocalDate.of(2026, 11, 29),
                text = ManualExpenseText(amount = "4,50", description = "Λαϊκή"),
                date = LocalDate.of(2026, 11, 29),
                error = ManualExpenseError.AMOUNT_NOT_POSITIVE,
            ),
            onEvent = {},
            onBack = {},
        )
    }
}
