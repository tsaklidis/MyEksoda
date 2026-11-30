package io.eksoda.core.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import io.eksoda.core.model.DocumentKind
import io.eksoda.core.model.Option
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.model.Period
import io.eksoda.core.model.PeriodTotals
import io.eksoda.core.model.ReceiptFilter
import io.eksoda.core.model.ReceiptOrdering
import io.eksoda.core.model.SpendingBucketKind
import kotlinx.coroutines.flow.first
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
 * Manual expenses listed with the receipts, and counted by the statistics next to them. Today is
 * 2026-11-22, 12:00 in Athens; a receipt made at 08:00Z is at 10:00 there.
 */
@RunWith(AndroidJUnit4::class)
class ManualExpenseListAndStatisticsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var harness: ManualExpenseHarness
    private val analytics get() = harness.analytics
    private val november = Period.Month(YearMonth.of(2026, 11))

    @Before
    fun setUp() = runTest { harness = ManualExpenseHarness.create(folder.root) }

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::harness.isInitialized) harness.close()
    }

    private suspend fun month(): PeriodTotals = analytics.getSummary(november).getOrThrow().current

    private fun ordered(ordering: ReceiptOrdering) = ReceiptFilter(ordering = ordering)

    @Test
    fun `manual expenses are listed among the receipts, marked as such`() = runTest {
        val receipt = harness.made.store("2026-11-21T08:00:00Z", total = "30.00")
        val kiosk = harness.save(draft(amount = "2.00", description = "Περίπτερο"))
        val taxi = harness.save(
            draft(amount = "9.00", date = "2026-11-20", categoryId = harness.transport.id),
        )

        // Newest first: the kiosk at noon, then the receipt at 10:00, then the day before.
        assertThat(harness.ids()).containsExactly(kiosk, receipt, taxi)
        assertThat(harness.ids(ordered(ReceiptOrdering.OLDEST)))
            .containsExactly(taxi, receipt, kiosk)
        assertThat(harness.ids(ordered(ReceiptOrdering.HIGHEST_TOTAL)))
            .containsExactly(receipt, taxi, kiosk)
        assertThat(harness.ids(ordered(ReceiptOrdering.LOWEST_TOTAL)))
            .containsExactly(kiosk, taxi, receipt)

        val listed = harness.list().manual().first { it.id == taxi }
        assertThat(listed).isEqualTo(harness.expense(taxi))
        assertThat(harness.app.repository.getRecentReceipts(2).first().map { it.id })
            .containsExactly(kiosk, receipt)
    }

    @Test
    fun `the list's filters find manual expenses where they can`() = runTest {
        val receipt = harness.made.store("2026-11-21T08:00:00Z", total = "30.00")
        val kiosk = harness.save(draft(amount = "2.00", description = "Περίπτερο"))
        val taxi = harness.save(
            draft(amount = "9.00", date = "2026-11-10", categoryId = harness.transport.id),
        )
        val category = Option(harness.transport.id, harness.transport.slug)
        val from = LocalDate.of(2026, 11, 15)

        assertThat(harness.ids(ReceiptFilter(query = "περιπτερο"))).containsExactly(kiosk)
        assertThat(harness.ids(ReceiptFilter(category = category))).containsExactly(taxi)
        assertThat(harness.ids(ReceiptFilter(issuedFrom = from))).containsExactly(kiosk, receipt)
        assertThat(harness.ids(ReceiptFilter(issuedTo = from))).containsExactly(taxi)
        assertThat(harness.ids(ReceiptFilter(minTotal = BigDecimal("5"))))
            .containsExactly(receipt, taxi)
        assertThat(harness.ids(ReceiptFilter(maxTotal = BigDecimal("5")))).containsExactly(kiosk)
        assertThat(harness.list(ReceiptFilter(documentKind = DocumentKind.SALE)).size)
            .isEqualTo(3)
        assertThat(harness.list(ReceiptFilter(hideCancelled = true)).size).isEqualTo(3)
    }

    @Test
    fun `filters only a receipt can match leave the manual expenses out`() = runTest {
        harness.made.store("2026-11-21T08:00:00Z", total = "30.00")
        harness.save(draft())
        val merchant = harness.list().receipts().single().merchant
        val filters = listOf(
            ReceiptFilter(merchant = Option(merchant.id, merchant.name)),
            ReceiptFilter(documentKind = DocumentKind.CREDIT_NOTE),
            ReceiptFilter(needsReview = true),
            ReceiptFilter(hasWarnings = true),
            ReceiptFilter(store = Option("s", "s")),
            ReceiptFilter(product = Option("p", "p")),
        )
        for (filter in filters) {
            assertThat(harness.list(filter).manual(), name = filter.toString())
                .isEqualTo(emptyList())
        }
    }

    @Test
    fun `a manual expense whose day is not a date lists on the day of its time, in no range`() =
        runTest {
            val id = harness.save(draft())
            harness.execSQL(
                "UPDATE manual_expense SET spent_local_date = 'x', payment_method = 'barter' " +
                    "WHERE id = ?",
                id,
            )
            val listed = harness.list().manual().single()
            assertThat(listed.date).isEqualTo(LocalDate.of(2026, 11, 21))
            assertThat(listed.paymentMethod).isEqualTo(PaymentMethod.UNKNOWN)
            assertThat(harness.list(ReceiptFilter(issuedFrom = LocalDate.of(2026, 11, 1))))
                .isEqualTo(emptyList())
            assertThat(month().spending.toPlainString()).isEqualTo("0.00")
        }

    @Test
    fun `manual expenses count in spending, as purchases, but not as receipts`() = runTest {
        harness.made.store("2026-11-20T10:00:00Z", total = "10.00")
        harness.save(draft(amount = "12.50", categoryId = harness.transport.id))
        harness.save(draft(amount = "3.00", date = "2026-11-22", method = PaymentMethod.CASH))
        val excluded = harness.save(draft(amount = "100.00"))
        harness.expenses.setExcludedFromAnalytics(excluded, true).getOrThrow()
        assertThat(month().spending.toPlainString()).isEqualTo("25.50")
        // In another currency (a household that changed its own) it is left out, and counted.
        harness.execSQL(
            "UPDATE manual_expense SET currency = 'USD', excluded_from_analytics = 0 WHERE id = ?",
            excluded,
        )

        val totals = month()
        assertThat(totals.spending.toPlainString()).isEqualTo("25.50")
        assertThat(totals.receiptCount).isEqualTo(1)
        assertThat(totals.manualCount).isEqualTo(2)
        assertThat(totals.salesCount).isEqualTo(3)
        assertThat(totals.averageSale?.toPlainString()).isEqualTo("8.50")
        assertThat(totals.otherCurrencyReceipts).isEqualTo(1)

        val trend = analytics.getMonthlyTrend(2).getOrThrow().months.last()
        assertThat(trend.total.toPlainString()).isEqualTo("25.50")
        assertThat(trend.receipts).isEqualTo(3)

        val pace = analytics.getMonthPace().getOrThrow()
        assertThat(pace.spentSoFar.toPlainString()).isEqualTo("25.50")
        assertThat(pace.current[19]?.toPlainString()).isEqualTo("10.00") // 20 Nov
        assertThat(pace.current[20]?.toPlainString()).isEqualTo("22.50") // 21 Nov
    }

    @Test
    fun `manual expenses count in their category, else as uncategorized, never as lines`() =
        runTest {
            harness.made.store("2026-11-20T10:00:00Z", total = "10.00")
            val transport = harness.transport.id
            harness.save(draft(amount = "12.50", categoryId = transport))
            harness.save(draft(amount = "3.00", method = PaymentMethod.CASH))

            val spending = analytics.getSpendingByCategory(november).getOrThrow()
            assertThat(spending.total.toPlainString()).isEqualTo("25.50")
            val sum = spending.buckets.fold(BigDecimal.ZERO) { total, bucket ->
                total + bucket.total
            }
            assertThat(sum).isEqualTo(spending.total)
            val own = spending.buckets.single { it.category?.id == transport }
            assertThat(own.total.toPlainString()).isEqualTo("12.50")
            val none = spending.buckets.single { it.kind == SpendingBucketKind.UNCATEGORIZED }
            assertThat(none.total.toPlainString()).isEqualTo("3.00")

            val detail = analytics.getCategoryDetail(transport, november).getOrThrow()
            assertThat(detail.total.toPlainString()).isEqualTo("12.50")
            assertThat(detail.manual.toPlainString()).isEqualTo("12.50")
            assertThat(detail.manualCount).isEqualTo(1)
            assertThat(detail.shops).isEqualTo(emptyList())
            assertThat(detail.products).isEqualTo(emptyList())
            assertThat(detail.share?.toPlainString()).isEqualTo("49.02")
            val uncategorized = analytics.getCategoryDetail(null, november).getOrThrow()
            assertThat(uncategorized.manual.toPlainString()).isEqualTo("3.00")
            assertThat(uncategorized.total.toPlainString()).isEqualTo("3.00")
            // Merchants and products never see them.
            assertThat(analytics.getSpendingByMerchant(november).getOrThrow().size).isEqualTo(1)
            assertThat(analytics.getTopProducts(november, byCount = false, limit = 5).getOrThrow())
                .isEqualTo(emptyList())
        }

    @Test
    fun `paid by card or bank, they count to the e-payment goal, in cash they do not`() = runTest {
        harness.save(draft(amount = "12.50", method = PaymentMethod.CARD))
        harness.save(draft(amount = "7.50", method = PaymentMethod.BANK))
        harness.save(draft(amount = "3.00", method = PaymentMethod.CASH))
        harness.save(draft(amount = "1.00", method = PaymentMethod.OTHER))
        assertThat(harness.goals.getEPayments().getOrThrow().paid.toPlainString())
            .isEqualTo("20.00")
    }
}
