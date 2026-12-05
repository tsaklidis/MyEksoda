package io.eksoda.engine.analytics

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

class PeriodsTest {
    private fun day(text: String): LocalDate = LocalDate.parse(text)

    private fun period(first: String, last: String) = Period(day(first), day(last))

    @Test
    fun `a range picked by hand compares with the days of equal length just before`() {
        val march = period("2024-03-01", "2024-03-31")
        assertThat(march.days).isEqualTo(31)
        assertThat(march.comparison(PeriodStep.SAME_LENGTH))
            .isEqualTo(period("2024-01-30", "2024-02-29"))
        // Today compares with yesterday.
        assertThat(period("2026-12-04", "2026-12-04").comparison(PeriodStep.SAME_LENGTH))
            .isEqualTo(period("2026-12-03", "2026-12-03"))
    }

    /** Issue #80: the presets on Thursday 4 December 2026. */
    @Test
    fun `a preset compares with the same days one week, month or year back`() {
        // This month so far: 1–4 Dec with 1–4 Nov, not 27–30 Nov.
        assertThat(period("2026-12-01", "2026-12-04").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2026-11-01", "2026-11-04"))
        // This week: Monday to Thursday with the Monday to Thursday before.
        assertThat(period("2026-11-30", "2026-12-03").comparison(PeriodStep.WEEK))
            .isEqualTo(period("2026-11-23", "2026-11-26"))
        // This year so far: with the same days of last year, not the 338 days before.
        assertThat(period("2026-01-01", "2026-12-04").comparison(PeriodStep.YEAR))
            .isEqualTo(period("2025-01-01", "2025-12-04"))
        // Last month: all of November with all of October, its 31st included.
        assertThat(period("2026-11-01", "2026-11-30").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2026-10-01", "2026-10-31"))
        // The last 3 months so far: with the same days of the 3 months before.
        assertThat(period("2026-10-01", "2026-12-04").comparison(PeriodStep.QUARTER))
            .isEqualTo(period("2026-07-01", "2026-09-04"))
        // ...and three whole months with the three whole months before.
        assertThat(period("2026-10-01", "2026-12-31").comparison(PeriodStep.QUARTER))
            .isEqualTo(period("2026-07-01", "2026-09-30"))
    }

    @Test
    fun `a day the shorter month lacks becomes its last day`() {
        // 31 March so far: the whole of March with the whole of February.
        assertThat(period("2027-03-01", "2027-03-31").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2027-02-01", "2027-02-28"))
        // 30 March: February has no 30th.
        assertThat(period("2027-03-01", "2027-03-30").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2027-02-01", "2027-02-28"))
        assertThat(period("2028-03-01", "2028-03-30").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2028-02-01", "2028-02-29"))
        // 31 May so far with all of April; 30 May with 1–30 April.
        assertThat(period("2026-05-01", "2026-05-31").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2026-04-01", "2026-04-30"))
        assertThat(period("2026-05-01", "2026-05-30").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2026-04-01", "2026-04-30"))
        // A shorter month before a longer one: all of February with all of January.
        assertThat(period("2027-02-01", "2027-02-28").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2027-01-01", "2027-01-31"))
        // Across New Year.
        assertThat(period("2027-01-01", "2027-01-04").comparison(PeriodStep.MONTH))
            .isEqualTo(period("2026-12-01", "2026-12-04"))
    }

    @Test
    fun `a leap day compares with the end of February a year back`() {
        // This year so far on 29 February 2028.
        assertThat(period("2028-01-01", "2028-02-29").comparison(PeriodStep.YEAR))
            .isEqualTo(period("2027-01-01", "2027-02-28"))
        // On 28 February 2029 that February is whole, so it compares with all of February 2028.
        assertThat(period("2029-01-01", "2029-02-28").comparison(PeriodStep.YEAR))
            .isEqualTo(period("2028-01-01", "2028-02-29"))
        // Midway through February the same day is kept.
        assertThat(period("2029-01-01", "2029-02-27").comparison(PeriodStep.YEAR))
            .isEqualTo(period("2028-01-01", "2028-02-27"))
        // A whole year with the whole year before.
        assertThat(period("2025-01-01", "2025-12-31").comparison(PeriodStep.YEAR))
            .isEqualTo(period("2024-01-01", "2024-12-31"))
    }

    @Test
    fun `a week across a DST change compares with the week before at local midnights`() {
        val athens = ZoneId.of("Europe/Athens")
        // Summer time starts on Sunday 29 March 2026: Monday 30 March to Thursday 2 April
        // compares with Monday 23 to Thursday 26 March, still in winter time.
        val week = period("2026-03-30", "2026-04-02")
        val before = week.comparison(PeriodStep.WEEK)
        assertThat(before).isEqualTo(period("2026-03-23", "2026-03-26"))
        assertThat(week.bounds(athens)).isEqualTo(
            OffsetDateTime.parse("2026-03-30T00:00+03:00") to
                OffsetDateTime.parse("2026-04-03T00:00+03:00"),
        )
        assertThat(before.bounds(athens)).isEqualTo(
            OffsetDateTime.parse("2026-03-23T00:00+02:00") to
                OffsetDateTime.parse("2026-03-27T00:00+02:00"),
        )
        // The week that holds the change (winter time from Sunday 25 October) is seven days
        // either way.
        assertThat(period("2026-10-19", "2026-10-25").comparison(PeriodStep.WEEK))
            .isEqualTo(period("2026-10-12", "2026-10-18"))
    }

    @Test
    fun `bounds are local midnights across a DST change`() {
        val dstStart = Period(day("2024-03-31"), day("2024-03-31"))
        val (start, end) = dstStart.bounds(ZoneId.of("Europe/Athens"))
        assertThat(start).isEqualTo(OffsetDateTime.parse("2024-03-31T00:00+02:00"))
        assertThat(end).isEqualTo(OffsetDateTime.parse("2024-04-01T00:00+03:00"))
    }

    @Test
    fun `months are counted across years`() {
        assertThat(monthStart(day("2024-02-15"))).isEqualTo(day("2024-02-01"))
        assertThat(addMonths(day("2024-01-01"), -1)).isEqualTo(day("2023-12-01"))
        assertThat(addMonths(day("2024-11-01"), 3)).isEqualTo(day("2025-02-01"))
        assertThat(monthPeriod(day("2024-02-10")))
            .isEqualTo(Period(day("2024-02-01"), day("2024-02-29")))
        assertThat(monthsEnding(day("2024-03-15"), 3))
            .isEqualTo(Period(day("2024-01-01"), day("2024-03-31")))
        assertThat(monthsEnding(day("2024-01-15"), 1))
            .isEqualTo(Period(day("2024-01-01"), day("2024-01-31")))
    }
}
