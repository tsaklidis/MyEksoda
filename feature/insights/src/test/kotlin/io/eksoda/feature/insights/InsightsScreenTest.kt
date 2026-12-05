package io.eksoda.feature.insights

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.Category
import io.eksoda.core.model.CategorySpending
import io.eksoda.core.model.Period
import io.eksoda.core.model.PeriodPreset
import io.eksoda.core.model.PeriodStep
import io.eksoda.core.model.PeriodTotals
import io.eksoda.core.model.SpendingBucket
import io.eksoda.core.model.SpendingBucketKind
import io.eksoda.core.model.SpendingSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class InsightsScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private var opened: Pair<String?, Period>? = null

    @Test
    fun aCategoryOpensOverThePeriodShownWithItsComparisonStep() {
        val thisMonth = Period.Range(day("2026-12-01"), day("2026-12-05"), PeriodStep.MONTH)
        show(
            InsightsUiState(
                period = InsightsPeriod.Preset(PeriodPreset.THIS_MONTH),
                range = thisMonth,
                categories = CardState.Ready(spending(thisMonth)),
            ),
        )

        rule.onNodeWithText(SNACKS.name).performScrollTo().performClick()

        // Not the days just before (SAME_LENGTH): the detail compares as Insights does.
        assertThat(opened).isEqualTo(SNACKS.id to thisMonth)
    }

    @Test
    fun aCategoryOfACustomRangeComparesWithTheDaysJustBefore() {
        val picked = Period.Range(day("2026-11-10"), day("2026-11-20"))
        show(
            InsightsUiState(
                period = InsightsPeriod.Custom(picked.start, picked.end),
                range = picked,
                categories = CardState.Ready(spending(picked)),
            ),
        )

        rule.onNodeWithText(SNACKS.name).performScrollTo().performClick()

        assertThat(opened).isNotNull()
        assertThat(opened?.second?.step).isEqualTo(PeriodStep.SAME_LENGTH)
    }

    @Test
    fun thisYearsChangeLineNamesLastYear() {
        val thisYear = Period.Range(day("2026-01-01"), day("2026-12-05"), PeriodStep.YEAR)
        show(
            InsightsUiState(
                period = InsightsPeriod.Preset(PeriodPreset.THIS_YEAR),
                range = thisYear,
                summary = CardState.Ready(
                    SpendingSummary(
                        currency = "EUR",
                        current = totals("2026-01-01", "2026-12-05", "12.34"),
                        previous = totals("2025-01-01", "2025-12-05", "0"),
                        needsReviewCount = 0,
                    ),
                ),
            ),
        )

        // "Nothing spent in 1 Jan – 5 Dec 2025", not the same words as the period shown.
        rule.onNodeWithText("2025", substring = true).performScrollTo()
    }

    @Test
    fun theComparisonHasItsYearOnlyWhenItLiesInAnotherYear() {
        val english = Locale.ENGLISH
        val december = Period.Range(day("2026-12-01"), day("2026-12-05"))

        assertThat(
            comparisonLabel(Period.Range(day("2026-11-01"), day("2026-11-05")), december, english),
        ).isEqualTo("1–5 Nov")
        assertThat(
            comparisonLabel(
                Period.Range(day("2025-01-01"), day("2025-12-05")),
                Period.Range(day("2026-01-01"), day("2026-12-05")),
                english,
            ),
        ).isEqualTo("1 Jan – 5 Dec 2025")
        // January compared with December: the previous month is last year's.
        assertThat(
            comparisonLabel(
                Period.Range(day("2026-12-01"), day("2026-12-05")),
                Period.Range(day("2027-01-01"), day("2027-01-05")),
                english,
            ),
        ).isEqualTo("1–5 December 2026")
    }

    private fun show(state: InsightsUiState) {
        rule.setContent {
            EksodaTheme {
                InsightsScreen(
                    state = state,
                    onEvent = {},
                    onProductClick = {},
                    onMerchantsClick = {},
                    onBudgetsClick = {},
                    onCategoryClick = { id, period -> opened = id to period },
                )
            }
        }
    }

    private fun spending(period: Period) = CategorySpending(
        from = period.start,
        to = period.end,
        currency = "EUR",
        total = BigDecimal("12.34"),
        buckets = listOf(
            SpendingBucket(
                SpendingBucketKind.CATEGORY,
                SNACKS,
                BigDecimal("12.34"),
                BigDecimal("100.00"),
            ),
        ),
    )

    private fun totals(from: String, to: String, spending: String) = PeriodTotals(
        from = day(from),
        to = day(to),
        spending = BigDecimal(spending),
        receiptCount = 0,
        salesCount = 0,
        averageSale = null,
        creditNotesTotal = BigDecimal.ZERO,
        otherCurrencyReceipts = 0,
    )

    private fun day(text: String) = LocalDate.parse(text)

    private companion object {
        val SNACKS = Category(id = "c-snacks", name = "Snacks", slug = "snacks", isSystem = false)
    }
}
