package io.eksoda.feature.receipts.manual

import androidx.lifecycle.SavedStateHandle
import io.eksoda.core.model.ManualLineDraft

// The form's choices kept in the destination's SavedStateHandle, so they survive a recreated
// process (the screen keeps its texts itself). Only what a Bundle holds: strings and lists of
// strings.

internal const val CHOSEN_DATE = "chosenDate"
internal const val CHOSEN_METHOD = "chosenPaymentMethod"

/** The category's id, or "" for none. */
internal const val CHOSEN_CATEGORY = "chosenCategory"

/** The shop's id, or "" for none. */
internal const val CHOSEN_MERCHANT = "chosenMerchant"

// The lines, one list per field, in order (a product id is "" for a new product).
private const val LINE_PRODUCTS = "chosenLineProducts"
private const val LINE_NAMES = "chosenLineNames"
private const val LINE_QUANTITIES = "chosenLineQuantities"
private const val LINE_UNITS = "chosenLineUnits"
private const val LINE_AMOUNTS = "chosenLineAmounts"

/** An id kept as "" for none; [fallback] when nothing was kept. */
internal fun SavedStateHandle.keptId(key: String, fallback: String?): String? =
    if (key in this) get<String>(key)?.ifEmpty { null } else fallback

internal fun SavedStateHandle.keepLines(lines: List<ManualLineDraft>) {
    this[LINE_PRODUCTS] = ArrayList(lines.map { it.productId.orEmpty() })
    this[LINE_NAMES] = ArrayList(lines.map { it.name })
    this[LINE_QUANTITIES] = ArrayList(lines.map { it.quantity.toPlainString() })
    this[LINE_UNITS] = ArrayList(lines.map { it.unit })
    this[LINE_AMOUNTS] = ArrayList(lines.map { it.amount.toPlainString() })
}

/** The lines kept, or [fallback] when none were (or what was kept cannot be read). */
internal fun SavedStateHandle.keptLines(fallback: List<ManualLineDraft>): List<ManualLineDraft> {
    val products = get<List<String>>(LINE_PRODUCTS) ?: return fallback
    val names = get<List<String>>(LINE_NAMES).orEmpty()
    val quantities = get<List<String>>(LINE_QUANTITIES).orEmpty()
    val units = get<List<String>>(LINE_UNITS).orEmpty()
    val amounts = get<List<String>>(LINE_AMOUNTS).orEmpty()
    val even = listOf(names, quantities, units, amounts).all { it.size == products.size }
    if (!even) return fallback
    val lines = products.indices.mapNotNull { index ->
        val quantity = quantities[index].toBigDecimalOrNull()
        val amount = amounts[index].toBigDecimalOrNull()
        if (quantity == null || amount == null) {
            null
        } else {
            ManualLineDraft(
                products[index].ifEmpty { null },
                names[index],
                quantity,
                units[index],
                amount,
            )
        }
    }
    return lines.takeIf { it.size == products.size } ?: fallback
}
