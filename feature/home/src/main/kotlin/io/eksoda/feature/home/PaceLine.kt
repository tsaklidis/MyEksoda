package io.eksoda.feature.home

import io.eksoda.core.model.MonthPace

/** What the line under Home's month total says about the same day of last month. */
internal enum class PaceLine {
    /** Nothing spent this month yet: there is nothing to compare, so the line is hidden. */
    HIDDEN,

    /** Spending this month, none at all last month. */
    FIRST_MONTH,

    /** Spending this month, and last month only after this day of the month. */
    NOTHING_BEFORE,

    /** "12% more than by 5 Nov (€80.00)". */
    CHANGE,
}

internal fun paceLine(pace: MonthPace): PaceLine = when {
    pace.changePercent != null -> PaceLine.CHANGE
    pace.spentSoFar.signum() == 0 -> PaceLine.HIDDEN
    pace.previousTotal.signum() == 0 -> PaceLine.FIRST_MONTH
    else -> PaceLine.NOTHING_BEFORE
}
