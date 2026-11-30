package io.eksoda.engine.analytics

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

class CombineTest {
    private fun d(value: String) = BigDecimal(value)

    @Test
    fun `buckets add up to spending, with remainders in the default category`() {
        val (buckets, spending) = combineCategoryBuckets(
            lines = listOf(
                LineTotal("product", "dairy", d("10.00")),
                LineTotal("product", null, d("5.00")),
                LineTotal("discount", null, d("-1.00")),
                LineTotal("fee", null, d("0.08")),
            ),
            receiptsByDefault = listOf(
                DefaultCategoryTotal(null, d("14.08")),
                DefaultCategoryTotal("fuel", d("40.00")),
            ),
            linesByDefault = listOf(DefaultCategoryTotal(null, d("14.08"))),
        )
        assertThat(spending).isEqualTo(d("54.08"))
        assertThat(buckets).containsExactlyInAnyOrder(
            BucketTotal(CATEGORY, "dairy", d("10.00")),
            BucketTotal(UNCATEGORIZED, null, d("5.00")),
            BucketTotal(DISCOUNTS, null, d("-1.00")),
            BucketTotal(FEES, null, d("0.08")),
            BucketTotal(CATEGORY, "fuel", d("40.00")),
        )
        val sum = buckets.fold(BigDecimal.ZERO) { total, bucket -> total + bucket.total }
        assertThat(sum).isEqualTo(spending)
    }

    @Test
    fun `a summary-only receipt without a default category is unallocated`() {
        val (buckets, _) = combineCategoryBuckets(
            lines = emptyList(),
            receiptsByDefault = listOf(DefaultCategoryTotal(null, d("12.00"))),
            linesByDefault = emptyList(),
        )
        assertThat(buckets).containsExactly(BucketTotal(UNALLOCATED, null, d("12.00")))
    }

    @Test
    fun `manual expenses count in their category, else as uncategorized, and in spending`() {
        val (buckets, spending) = combineCategoryBuckets(
            lines = listOf(LineTotal("product", "dairy", d("10.00"))),
            receiptsByDefault = listOf(DefaultCategoryTotal(null, d("10.00"))),
            linesByDefault = listOf(DefaultCategoryTotal(null, d("10.00"))),
            manual = listOf(
                DefaultCategoryTotal("dairy", d("2.50")),
                DefaultCategoryTotal("transport", d("1.40")),
                DefaultCategoryTotal(null, d("6.00")),
            ),
        )
        assertThat(spending).isEqualTo(d("19.90"))
        assertThat(buckets).containsExactlyInAnyOrder(
            BucketTotal(CATEGORY, "dairy", d("12.50")),
            BucketTotal(CATEGORY, "transport", d("1.40")),
            BucketTotal(UNCATEGORIZED, null, d("6.00")),
        )
    }

    @Test
    fun `running totals stop after the day given`() {
        val month = YearMonth.of(2026, 2)
        val running = runningTotals(
            mapOf(LocalDate.of(2026, 2, 1) to d("3"), LocalDate.of(2026, 2, 3) to d("2")),
            month,
            through = LocalDate.of(2026, 2, 3),
        )
        assertThat(running.size).isEqualTo(28)
        assertThat(running.take(4)).containsExactly(d("3"), d("3"), d("5"), null)
    }

    @Test
    fun `the same day is capped at the shorter month`() {
        val february = runningTotals(
            mapOf(LocalDate.of(2026, 2, 28) to d("7")),
            YearMonth.of(2026, 2),
        )
        assertThat(totalBySameDay(february, 31)).isEqualTo(d("7"))
        assertThat(totalBySameDay(listOf(d("1"), d("4")), 31)).isEqualTo(d("4"))
    }

    @Test
    fun `a leap February has its 29th, and the same day as the 30th or 31st is the 29th`() {
        val leap = runningTotals(
            mapOf(LocalDate.of(2028, 2, 28) to d("1.00"), LocalDate.of(2028, 2, 29) to d("2.00")),
            YearMonth.of(2028, 2),
        )
        assertThat(leap.size).isEqualTo(29)
        assertThat(listOf(28, 29, 30, 31).map { totalBySameDay(leap, it) })
            .isEqualTo(listOf(d("1.00"), d("3.00"), d("3.00"), d("3.00")))
        // A day of another month in the map is not counted.
        val march = runningTotals(
            mapOf(LocalDate.of(2028, 2, 29) to d("2.00"), LocalDate.of(2028, 3, 1) to d("5.00")),
            YearMonth.of(2028, 3),
        )
        assertThat(march.first()).isEqualTo(d("5.00"))
    }

    @Test
    fun `running totals run from the month's first day through its last, or the day given`() {
        val month = YearMonth.of(2026, 11)
        val daily = mapOf(month.atDay(1) to d("4.00"), month.atEndOfMonth() to d("6.00"))
        // Through the last day is the whole month; through a day before the month, none of it.
        assertThat(runningTotals(daily, month, through = month.atEndOfMonth()).last())
            .isEqualTo(d("10.00"))
        assertThat(runningTotals(daily, month, through = month.atDay(1).minusDays(1)).toSet())
            .isEqualTo(setOf(null))
        val firstDay = runningTotals(daily, month, through = month.atDay(1))
        assertThat(firstDay.take(2)).containsExactly(d("4.00"), null)
        // A day still to come counts as nothing in the same-day comparison.
        assertThat(totalBySameDay(firstDay, 2)).isEqualTo(BigDecimal.ZERO)
        assertThat(totalBySameDay(emptyList(), 5)).isEqualTo(BigDecimal.ZERO)
    }

    @Test
    fun `a refund lowers the running total, below zero when nothing was bought before it`() {
        val month = YearMonth.of(2026, 11)
        val running = runningTotals(
            mapOf(
                month.atDay(1) to d("-3.00"),
                month.atDay(2) to d("10.00"),
                month.atDay(3) to d("-10.00"),
            ),
            month,
        )
        assertThat(running.take(4)).containsExactly(d("-3.00"), d("7.00"), d("-3.00"), d("-3.00"))
    }

    @Test
    fun `a category a refund cancels out is dropped, and a refund alone is a negative bucket`() {
        val (buckets, spending) = combineCategoryBuckets(
            lines = listOf(
                // A sale and its refund: the dairy nets to nothing.
                LineTotal("product", "dairy", d("5.00")),
                LineTotal("product", "dairy", d("-5.00")),
                LineTotal("product", "bakery", d("-2.50")),
            ),
            receiptsByDefault = listOf(DefaultCategoryTotal(null, d("-2.50"))),
            linesByDefault = listOf(DefaultCategoryTotal(null, d("-2.50"))),
        )
        assertThat(spending).isEqualTo(d("-2.50"))
        assertThat(buckets).containsExactly(BucketTotal(CATEGORY, "bakery", d("-2.50")))
    }

    @Test
    fun `nothing spent is no buckets and zero`() {
        val (buckets, spending) = combineCategoryBuckets(emptyList(), emptyList(), emptyList())
        assertThat(buckets).isEqualTo(emptyList())
        assertThat(spending.signum()).isEqualTo(0)
    }
}
