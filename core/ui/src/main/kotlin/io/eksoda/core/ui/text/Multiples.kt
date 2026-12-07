package io.eksoda.core.ui.text

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

private val HUNDRED = BigDecimal("100")

/**
 * How many times as much a rise of [percent] is, once it is at least double (100% or more):
 * "27,3" for +2632%, at most one decimal and no grouping; null below 100%, where the percentage
 * ([formatPercent]) reads well. A rise of thousands of percent misleads in Greek, where "2.632%"
 * reads as a small decimal ("." separates the thousands there).
 */
fun formatMultiple(percent: BigDecimal, locale: Locale): String? {
    if (percent < HUNDRED) return null
    val format = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 1
        roundingMode = RoundingMode.HALF_UP
        isGroupingUsed = false
    }
    // Exact: a division by 100 always ends.
    return format.format(percent.divide(HUNDRED) + BigDecimal.ONE)
}
