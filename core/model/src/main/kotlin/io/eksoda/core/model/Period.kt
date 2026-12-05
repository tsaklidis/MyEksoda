package io.eksoda.core.model

import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

public sealed interface Period {
    public val start: LocalDate
    public val end: LocalDate

    /** How far back the period its figures are compared with lies. */
    public val step: PeriodStep

    public data class Month(val yearMonth: YearMonth) : Period {
        override val start: LocalDate = yearMonth.atDay(1)
        override val end: LocalDate = yearMonth.atEndOfMonth()
        override val step: PeriodStep get() = PeriodStep.MONTH
    }

    public data class Range(
        override val start: LocalDate,
        override val end: LocalDate,
        override val step: PeriodStep = PeriodStep.SAME_LENGTH,
    ) : Period

    public companion object {
        public fun current(clock: Clock): Month = Month(YearMonth.now(clock))
    }
}

/**
 * How far back a period's comparison lies: the same days one step back (core:engine
 * `Period.comparison` has the rule, under the same names).
 */
public enum class PeriodStep {
    /** The days just before, as many as the period has: a single day, or a range picked by hand. */
    SAME_LENGTH,
    WEEK,
    MONTH,

    /** Three months, for "the last 3 months". */
    QUARTER,
    YEAR,
}
