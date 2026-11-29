package io.eksoda.core.data.repository

import io.eksoda.core.model.HistoryEntry
import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.Receipt

/** The receipts among the list's rows (the manual expenses left out). */
internal fun List<HistoryEntry>.receipts(): List<Receipt> = filterIsInstance<Receipt>()

/** The manual expenses among the list's rows. */
internal fun List<HistoryEntry>.manual(): List<ManualExpense> = filterIsInstance<ManualExpense>()
