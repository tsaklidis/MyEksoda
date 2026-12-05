package io.eksoda.core.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.model.Period
import io.eksoda.core.model.PeriodPreset
import io.eksoda.core.model.PeriodTotals
import io.eksoda.core.model.SpendingSummary
import io.eksoda.engine.mydata.DocumentKind
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/**
 * The statistics at their edges: a sum can't quietly change which receipts it includes. Money is
 * compared exactly, as the plain string of its BigDecimal. A receipt counts on the household's
 * local day of its issue (Athens). Today is 2026-11-22.
 */
@RunWith(AndroidJUnit4::class)
class AnalyticsBoundariesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness
    private lateinit var made: MadeReceipts
    private lateinit var analytics: AnalyticsRepositoryImpl

    @Before
    fun setUp() = runTest {
        app = ImportHarness(folder.root)
        made = MadeReceipts.of(app)
        val database = app.database
        analytics = AnalyticsRepositoryImpl(
            database,
            database.analyticsDao(),
            database.categoryDao(),
            database.householdDao(),
            HouseholdZone(database.householdDao()),
            app.clock,
            app.dispatcher,
        )
    }

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::app.isInitialized) app.close()
    }

    private suspend fun month(month: String): PeriodTotals =
        analytics.getSummary(Period.Month(YearMonth.parse(month))).getOrThrow().current

    private suspend fun spent(period: Period): String =
        analytics.getSummary(period).getOrThrow().current.spending.toPlainString()

    /**
     * The pace's running totals as amounts of cents. Days before the first receipt are a bare
     * zero (engine `runningTotals`); `setScale(2)` never rounds (it throws instead), so the
     * comparison stays exact.
     */
    private fun cents(values: List<BigDecimal?>): List<String?> =
        values.map { it?.setScale(2)?.toPlainString() }

    /** The period's spending and the spending of the period it is compared with. */
    private fun SpendingSummary.amounts(): List<String> =
        listOf(current.spending, previous.spending).map { it.toPlainString() }

    private fun year(year: Int) = Period.Range(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))

    /** The last twelve months' totals, December 2025 to November 2026, by month. */
    private suspend fun trend(): Map<String, String> =
        analytics.getMonthlyTrend(12).getOrThrow().months
            .associate { it.month.toString() to it.total.toPlainString() }

    private fun trendWith(vararg months: Pair<String, String>): Map<String, String> {
        val first = YearMonth.of(2025, 12)
        val empty = (0L until 12L).associate { first.plusMonths(it).toString() to "0.00" }
        return empty + months
    }

    @Test
    fun `month sums split at the household's midnight, in summer and winter time`() = runTest {
        made.store("2026-03-31T20:59:59Z", total = "1.00") // March 31, 23:59:59 (UTC+3)
        made.store("2026-03-31T21:00:00Z", total = "2.00") // April 1, 00:00
        made.store("2026-10-31T21:59:59Z", total = "10.00") // October 31, 23:59:59 (UTC+2)
        made.store("2026-10-31T22:00:00Z", total = "20.00") // November 1, 00:00

        val months = listOf("2026-03", "2026-04", "2026-10", "2026-11")
        assertThat(months.map { month(it).spending.toPlainString() })
            .isEqualTo(listOf("1.00", "2.00", "10.00", "20.00"))
        assertThat(trend()).isEqualTo(
            trendWith(
                "2026-03" to "1.00",
                "2026-04" to "2.00",
                "2026-10" to "10.00",
                "2026-11" to "20.00",
            ),
        )
        // November's pace starts with its first day; October's ends with its last.
        val pace = analytics.getMonthPace().getOrThrow()
        assertThat(pace.current.first()?.toPlainString()).isEqualTo("20.00")
        assertThat(cents(pace.previous.takeLast(2))).isEqualTo(listOf("0.00", "10.00"))
    }

    @Test
    fun `a year's sum keeps New Year's Eve and New Year's Day in their own years`() = runTest {
        made.store("2025-12-31T21:59:59Z", total = "5.00") // December 31, 23:59:59
        made.store("2025-12-31T22:00:00Z", total = "7.00") // January 1, 00:00
        made.store("2026-12-31T21:59:59Z", total = "11.00")
        made.store("2026-12-31T22:00:00Z", total = "13.00")

        assertThat(listOf(2025, 2026, 2027).map { spent(year(it)) })
            .isEqualTo(listOf("5.00", "18.00", "13.00"))
        // The year before 2026, as the comparison shows it, is 2025.
        val summary = analytics.getSummary(year(2026)).getOrThrow()
        assertThat(summary.previous.from to summary.previous.to)
            .isEqualTo(LocalDate.of(2025, 1, 1) to LocalDate.of(2025, 12, 31))
        assertThat(summary.previous.spending.toPlainString()).isEqualTo("5.00")
        assertThat(trend()).isEqualTo(trendWith("2025-12" to "5.00", "2026-01" to "7.00"))
    }

    @Test
    fun `this month so far compares with the same days of last month`() = runTest {
        made.store("2026-10-04T10:00:00Z", total = "4.00") // in October 1–22
        made.store("2026-10-25T10:00:00Z", total = "8.00") // in the 22 days just before November
        made.store("2026-11-03T10:00:00Z", total = "1.00")

        val month = analytics.getSummary(PeriodPreset.THIS_MONTH.soFar(analytics.today()))
            .getOrThrow()
        assertThat(month.previous.from to month.previous.to)
            .isEqualTo(LocalDate.of(2026, 10, 1) to LocalDate.of(2026, 10, 22))
        assertThat(month.amounts()).isEqualTo(listOf("1.00", "4.00"))
        // The same days picked by hand compare with the 22 days just before: October 10–31.
        val byHand = analytics.getSummary(Period.Range(month.current.from, month.current.to))
            .getOrThrow()
        assertThat(byHand.previous.from to byHand.previous.to)
            .isEqualTo(LocalDate.of(2026, 10, 10) to LocalDate.of(2026, 10, 31))
        assertThat(byHand.previous.spending.toPlainString()).isEqualTo("8.00")
    }

    @Test
    fun `last month compares with the whole month before, both its ends included`() = runTest {
        made.store("2026-09-30T20:59:59Z", total = "1.00") // September 30, 23:59:59 (UTC+3)
        made.store("2026-09-30T21:00:00Z", total = "2.00") // October 1, 00:00
        made.store("2026-10-31T21:59:59Z", total = "4.00") // October 31, 23:59:59 (UTC+2)
        made.store("2026-10-31T22:00:00Z", total = "8.00") // November 1, 00:00

        // Today is November 22: last month is October, compared with September.
        val october = analytics.getSummary(PeriodPreset.LAST_MONTH.soFar(analytics.today()))
            .getOrThrow()
        assertThat(october.previous.from to october.previous.to)
            .isEqualTo(LocalDate.of(2026, 9, 1) to LocalDate.of(2026, 9, 30))
        assertThat(october.amounts()).isEqualTo(listOf("6.00", "1.00"))
        // November (30 days) with all 31 days of October.
        val november = analytics.getSummary(Period.Month(YearMonth.of(2026, 11))).getOrThrow()
        assertThat(november.previous.from to november.previous.to)
            .isEqualTo(LocalDate.of(2026, 10, 1) to LocalDate.of(2026, 10, 31))
        assertThat(november.previous.spending.toPlainString()).isEqualTo("6.00")
    }

    @Test
    fun `a week with the change to winter time compares with the week before`() = runTest {
        // Monday 19 to Sunday 25 October 2026; winter time from 04:00 on the 25th.
        made.store("2026-10-25T21:59:59Z", total = "1.00") // Sunday 25, 23:59:59 (UTC+2)
        made.store("2026-10-18T21:00:00Z", total = "2.00") // Monday 19, 00:00 (UTC+3)
        made.store("2026-10-18T20:59:59Z", total = "4.00") // Sunday 18, 23:59:59
        made.store("2026-10-11T21:00:00Z", total = "8.00") // Monday 12, 00:00
        made.store("2026-10-11T20:59:59Z", total = "16.00") // Sunday 11, 23:59:59: neither week

        val week = analytics.getSummary(PeriodPreset.THIS_WEEK.soFar(LocalDate.of(2026, 10, 25)))
            .getOrThrow()
        assertThat(week.previous.from to week.previous.to)
            .isEqualTo(LocalDate.of(2026, 10, 12) to LocalDate.of(2026, 10, 18))
        assertThat(week.amounts()).isEqualTo(listOf("3.00", "12.00"))
    }

    @Test
    fun `cancelled and excluded receipts are left out of every sum`() = runTest {
        made.store("2026-11-10T10:00:00Z", total = "10.00")
        made.store("2026-11-11T10:00:00Z", total = "20.00", cancelled = true)
        val excluded = made.store("2026-11-12T10:00:00Z", total = "40.00")
        app.repository.setExcludedFromAnalytics(excluded, true).getOrThrow()
        val november = Period.Month(YearMonth.of(2026, 11))

        val totals = month("2026-11")
        assertThat(listOf(totals.receiptCount, totals.salesCount)).isEqualTo(listOf(1, 1))
        assertThat(
            listOf(
                totals.spending,
                totals.averageSale,
                analytics.getSpendingByCategory(november).getOrThrow().total,
                analytics.getMonthPace().getOrThrow().spentSoFar,
            ).map { it?.toPlainString() },
        ).isEqualTo(listOf("10.00", "10.00", "10.00", "10.00"))
        assertThat(trend()).isEqualTo(trendWith("2026-11" to "10.00"))
        val shops = analytics.getSpendingByMerchant(november).getOrThrow()
        assertThat(shops.map { it.total.toPlainString() to it.receipts })
            .isEqualTo(listOf("10.00" to 1))

        // Counted again once it is put back; the cancelled one never is.
        app.repository.setExcludedFromAnalytics(excluded, false).getOrThrow()
        assertThat(spent(november)).isEqualTo("50.00")
    }

    @Test
    fun `refunds subtract from the sums and stay out of the average sale`() = runTest {
        made.store("2026-11-03T10:00:00Z", total = "10.00")
        made.store("2026-11-04T10:00:00Z", total = "20.05")
        made.store("2026-11-05T10:00:00Z", total = "5.00", kind = DocumentKind.CREDIT_NOTE)
        val november = Period.Month(YearMonth.of(2026, 11))

        val totals = month("2026-11")
        assertThat(
            listOf(
                totals.spending.toPlainString(),
                totals.creditNotesTotal.toPlainString(),
                // (10.00 + 20.05) / 2 = 15.025, rounded half up.
                totals.averageSale?.toPlainString(),
            ),
        ).isEqualTo(listOf("25.05", "5.00", "15.03"))
        assertThat(listOf(totals.receiptCount, totals.salesCount)).isEqualTo(listOf(3, 2))
        assertThat(analytics.getSpendingByCategory(november).getOrThrow().total.toPlainString())
            .isEqualTo("25.05")
        assertThat(
            analytics.getSpendingByMerchant(november).getOrThrow()
                .map { it.total.toPlainString() to it.receipts },
        ).isEqualTo(listOf("25.05" to 3))
        // The running total goes down on the day of the refund.
        val pace = analytics.getMonthPace().getOrThrow().current.take(5)
        assertThat(cents(pace)).isEqualTo(listOf("0.00", "0.00", "10.00", "30.05", "25.05"))
    }

    @Test
    fun `a period with only a refund spends less than nothing and has no average sale`() = runTest {
        made.store("2026-10-10T10:00:00Z", total = "3.00", kind = DocumentKind.CREDIT_NOTE)

        val october = month("2026-10")
        assertThat(october.spending.toPlainString()).isEqualTo("-3.00")
        assertThat(october.averageSale).isNull()
        assertThat(listOf(october.receiptCount, october.salesCount)).isEqualTo(listOf(1, 0))
        assertThat(trend()).isEqualTo(trendWith("2026-10" to "-3.00"))
        assertThat(
            analytics.getSpendingByMerchant(Period.Month(YearMonth.of(2026, 10))).getOrThrow()
                .map { it.total.toPlainString() },
        ).isEqualTo(listOf("-3.00"))
    }
}
