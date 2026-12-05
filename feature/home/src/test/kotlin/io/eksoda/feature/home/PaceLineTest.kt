package io.eksoda.feature.home

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.model.MonthPace
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

class PaceLineTest {
    @Test
    fun `nothing spent in either month hides the line`() {
        assertThat(paceLine(pace(spent = "0", previousTotal = "0", bySameDay = "0")))
            .isEqualTo(PaceLine.HIDDEN)
    }

    @Test
    fun `nothing spent this month yet hides the line when last month had nothing by today`() {
        assertThat(paceLine(pace(spent = "0", previousTotal = "50.00", bySameDay = "0")))
            .isEqualTo(PaceLine.HIDDEN)
    }

    @Test
    fun `spending with none last month is the first month`() {
        assertThat(paceLine(pace(spent = "12.40", previousTotal = "0", bySameDay = "0")))
            .isEqualTo(PaceLine.FIRST_MONTH)
    }

    @Test
    fun `spending when last month only started after this day says so`() {
        assertThat(paceLine(pace(spent = "12.40", previousTotal = "80.00", bySameDay = "0")))
            .isEqualTo(PaceLine.NOTHING_BEFORE)
    }

    @Test
    fun `last month by the same day gives a change`() {
        assertThat(paceLine(pace(spent = "12.40", previousTotal = "80.00", bySameDay = "10.00")))
            .isEqualTo(PaceLine.CHANGE)
    }

    @Test
    fun `nothing spent yet against last month by the same day is still a change`() {
        assertThat(paceLine(pace(spent = "0", previousTotal = "80.00", bySameDay = "10.00")))
            .isEqualTo(PaceLine.CHANGE)
    }
}

/** A December pace on the 5th: [spent] so far, last month [previousTotal] in all. */
internal fun pace(spent: String, previousTotal: String, bySameDay: String) = MonthPace(
    currency = "EUR",
    month = YearMonth.of(2026, 12),
    today = LocalDate.of(2026, 12, 5),
    current = List(5) { BigDecimal(spent) } + List(26) { null },
    previous = List(29) { BigDecimal(bySameDay) } + BigDecimal(previousTotal),
    previousBySameDay = BigDecimal(bySameDay),
)
