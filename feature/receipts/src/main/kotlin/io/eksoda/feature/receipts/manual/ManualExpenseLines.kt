package io.eksoda.feature.receipts.manual

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.ManualLineDraft
import io.eksoda.core.model.Money
import io.eksoda.core.model.Option
import io.eksoda.core.ui.component.MoneyText
import io.eksoda.core.ui.text.appLocale
import io.eksoda.core.ui.text.currencySymbol
import io.eksoda.core.ui.text.formatQuantity
import io.eksoda.core.ui.text.parseDecimalInput
import io.eksoda.core.ui.text.parseMoneyInput
import io.eksoda.feature.receipts.R

/** One of the household's shops (those it has receipts from), or none. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShopField(
    merchants: List<Option>,
    selectedId: String?,
    error: ManualExpenseError?,
    onSelect: (String?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val selected = merchants.firstOrNull { it.id == selectedId }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = selected?.name ?: stringResource(R.string.manual_no_shop),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.manual_shop)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            isError = error != null,
            supportingText = {
                val hint = stringResource(R.string.manual_shop_hint)
                Text(error?.let { errorText(it) } ?: hint)
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.manual_no_shop)) },
                onClick = {
                    open = false
                    onSelect(null)
                },
            )
            merchants.forEach { merchant ->
                DropdownMenuItem(
                    text = { Text(merchant.name) },
                    onClick = {
                        open = false
                        onSelect(merchant.id)
                    },
                )
            }
        }
    }
}

/**
 * The products bought, for a paper receipt without a QR code: each a product, a quantity and its
 * price. With any, the expense is their sum and they count in the products' prices.
 */
@Composable
internal fun LinesSection(
    lines: List<ManualLineDraft>,
    currency: String,
    suggestions: List<Option>,
    error: ManualExpenseError?,
    onEvent: (ManualExpenseEvent) -> Unit,
) {
    var adding by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.manual_lines),
                style = MaterialTheme.typography.labelLarge,
                color = EksodaTheme.colors.ink2,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { adding = true }) {
                Icon(Icons.Default.Add, contentDescription = null)
                Text(
                    stringResource(R.string.manual_add_line),
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
        if (lines.isEmpty()) {
            Text(
                text = stringResource(R.string.manual_lines_hint),
                style = MaterialTheme.typography.bodySmall,
                color = EksodaTheme.colors.ink2,
            )
        }
        lines.forEachIndexed { index, line ->
            if (index > 0) HorizontalDivider(color = EksodaTheme.colors.line)
            LineRow(line, currency) { onEvent(ManualExpenseEvent.LineRemoved(index)) }
        }
        if (error != null) {
            Text(
                text = errorText(error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    if (adding) {
        AddLineDialog(
            currency = currency,
            suggestions = suggestions,
            onSearch = { onEvent(ManualExpenseEvent.ProductSearched(it)) },
            onAdd = {
                adding = false
                onEvent(ManualExpenseEvent.ProductSearched(""))
                onEvent(ManualExpenseEvent.LineAdded(it))
            },
            onDismiss = {
                adding = false
                onEvent(ManualExpenseEvent.ProductSearched(""))
            },
        )
    }
}

/** "Γάλα 1L · 2 τεμ." and its price, with a button that removes it. */
@Composable
private fun LineRow(line: ManualLineDraft, currency: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = line.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                // "2 τεμ.", "0,355 κιλά": a quantity, not money, so no forced cents.
                text = formatQuantity(line.quantity, appLocale()) + " " + unitShort(line.unit),
                style = MaterialTheme.typography.bodySmall,
                color = EksodaTheme.colors.ink2,
            )
        }
        MoneyText(Money(line.amount, currency), style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Close, stringResource(R.string.manual_remove_line))
        }
    }
}

/**
 * A line: a product (one of the household's, suggested as it is typed, or a new one by that
 * name), its quantity in pieces, kilos or liters, and what it cost in all.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddLineDialog(
    currency: String,
    suggestions: List<Option>,
    onSearch: (String) -> Unit,
    onAdd: (ManualLineDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var productId by rememberSaveable { mutableStateOf<String?>(null) }
    var quantity by rememberSaveable { mutableStateOf("1") }
    var unit by rememberSaveable { mutableStateOf(ManualLineDraft.UNITS.first()) }
    var amount by rememberSaveable { mutableStateOf("") }
    val parsedQuantity = parseDecimalInput(quantity)?.takeIf { it.signum() > 0 }
    val parsedAmount = parseMoneyInput(amount)?.takeIf { it.signum() > 0 }
    val locale = appLocale()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.manual_add_line)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        productId = null
                        onSearch(it)
                    },
                    label = { Text(stringResource(R.string.manual_line_product)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (productId == null) {
                    suggestions.take(MAX_SUGGESTIONS).forEach { option ->
                        Text(
                            text = option.name,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    name = option.name
                                    productId = option.id
                                    onSearch("")
                                }
                                .padding(vertical = 8.dp),
                        )
                    }
                    if (name.isNotBlank() && suggestions.none { it.name == name.trim() }) {
                        Text(
                            text = stringResource(R.string.manual_line_new_product, name.trim()),
                            style = MaterialTheme.typography.bodySmall,
                            color = EksodaTheme.colors.ink2,
                        )
                    }
                }
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it },
                    label = { Text(stringResource(R.string.manual_line_quantity)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ManualLineDraft.UNITS.forEach { code ->
                        FilterChip(
                            selected = code == unit,
                            onClick = { unit = code },
                            label = { Text(unitLong(code)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text(stringResource(R.string.manual_line_amount)) },
                    suffix = { Text(currencySymbol(currency, locale)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (parsedQuantity != null && parsedAmount != null) {
                        onAdd(
                            ManualLineDraft(
                                productId = productId,
                                name = name.trim(),
                                quantity = parsedQuantity,
                                unit = unit,
                                amount = parsedAmount,
                            ),
                        )
                    }
                },
                enabled = name.isNotBlank() && parsedQuantity != null && parsedAmount != null,
            ) { Text(stringResource(R.string.manual_line_add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun unitShort(code: String): String = stringResource(
    when (code) {
        UNIT_KG -> R.string.manual_unit_kg_short
        UNIT_L -> R.string.manual_unit_l_short
        else -> R.string.manual_unit_piece_short
    },
)

@Composable
private fun unitLong(code: String): String = stringResource(
    when (code) {
        UNIT_KG -> R.string.manual_unit_kg
        UNIT_L -> R.string.manual_unit_l
        else -> R.string.manual_unit_piece
    },
)

private const val UNIT_KG = "kg"
private const val UNIT_L = "l"
private const val MAX_SUGGESTIONS = 5
