package io.eksoda.engine.analytics

import io.eksoda.engine.text.pyLocalToOffset
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

// Reporting periods in the household timezone.

private const val MONTHS_PER_YEAR = 12
private const val MONTHS_PER_QUARTER = 3L

/**
 * How far back the period a figure is compared with lies. The names are core:model's
 * `PeriodStep` (a core:data test keeps them in step).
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

/** Calendar days [first]..[last], both inclusive. */
public data class Period(val first: LocalDate, val last: LocalDate) {
    val days: Int get() = (ChronoUnit.DAYS.between(first, last) + 1).toInt()

    /**
     * The period this one is compared with: the same days one [step] back. "This month" on the
     * 4th (1–4 Dec) compares with 1–4 Nov, "this week" up to Thursday with last Monday to
     * Thursday, "this year" up to 4 Dec with 1 Jan to 4 Dec of the year before.
     *
     * Months are calendar months: a day the shorter month does not have becomes its last day
     * (31 Mar → 28 or 29 Feb), and a period that ends on its month's last day compares with one
     * that ends on the last day of its own month, so a whole month compares with the whole month
     * before it (November with all of October). [PeriodStep.SAME_LENGTH] keeps the days just
     * before.
     */
    public fun comparison(step: PeriodStep): Period = when (step) {
        PeriodStep.SAME_LENGTH -> {
            val end = first.minusDays(1)
            Period(end.minusDays(days - 1L), end)
        }

        PeriodStep.WEEK -> Period(first.minusWeeks(1), last.minusWeeks(1))

        PeriodStep.MONTH -> monthsBack(1)

        PeriodStep.QUARTER -> monthsBack(MONTHS_PER_QUARTER)

        PeriodStep.YEAR -> monthsBack(MONTHS_PER_YEAR.toLong())
    }

    /** [LocalDate.minusMonths] already takes a missing day as the month's last. */
    private fun monthsBack(count: Long): Period {
        val end = last.minusMonths(count)
        val wholeMonth = last == last.with(TemporalAdjusters.lastDayOfMonth())
        return Period(
            first.minusMonths(count),
            if (wholeMonth) end.with(TemporalAdjusters.lastDayOfMonth()) else end,
        )
    }

    /** [start, end) as offset times: local midnights, so DST changes are respected. */
    public fun bounds(zone: ZoneId): Pair<OffsetDateTime, OffsetDateTime> {
        val start = pyLocalToOffset(first.atTime(LocalTime.MIDNIGHT), zone)
        val end = pyLocalToOffset(last.plusDays(1).atTime(LocalTime.MIDNIGHT), zone)
        return start to end
    }
}

public fun monthStart(day: LocalDate): LocalDate = day.withDayOfMonth(1)

/** The first day of the month [count] months after [month] (negative: before). */
public fun addMonths(month: LocalDate, count: Int): LocalDate {
    val index = month.year * MONTHS_PER_YEAR + month.monthValue - 1 + count
    return LocalDate.of(
        Math.floorDiv(index, MONTHS_PER_YEAR),
        Math.floorMod(index, MONTHS_PER_YEAR) + 1,
        1,
    )
}

public fun monthPeriod(day: LocalDate): Period {
    val first = monthStart(day)
    return Period(first, addMonths(first, 1).minusDays(1))
}

/** [count] calendar months, the last one being the month of [day]. */
public fun monthsEnding(day: LocalDate, count: Int): Period {
    val lastMonth = monthStart(day)
    return Period(addMonths(lastMonth, -(count - 1)), monthPeriod(day).last)
}
