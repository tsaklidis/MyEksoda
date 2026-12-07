package io.eksoda.feature.home

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.Category
import io.eksoda.core.model.CategorySpending
import io.eksoda.core.model.MonthPace
import io.eksoda.core.model.SpendingBucket
import io.eksoda.core.model.SpendingBucketKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var scans = 0
    private var settings = 0
    private var insights = 0
    private var categories = 0

    @Test
    fun withNoReceiptsAtAllTheMonthCardMakesNoComparison() {
        show(pace(spent = "0", previousTotal = "0", bySameDay = "0"))

        rule.onNodeWithText(context.getString(R.string.home_change_first)).assertDoesNotExist()
    }

    @Test
    fun withNoReceiptsAtAllTheEmptyStateOffersTheScan() {
        show(pace(spent = "0", previousTotal = "0", bySameDay = "0"))

        rule.onNodeWithText(context.getString(R.string.home_empty_title)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.home_empty_scan)).performClick()

        assertThat(scans).isEqualTo(1)
    }

    @Test
    fun theFirstMonthWithSpendingSaysSo() {
        show(pace(spent = "12.40", previousTotal = "0", bySameDay = "0"))

        rule.onNodeWithText(context.getString(R.string.home_change_first)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.home_empty_scan)).assertDoesNotExist()
    }

    @Test
    fun aRiseOfAtLeastDoubleSaysHowManyTimes() {
        // +2632%: "2.632%" in Greek would read as a small decimal.
        show(pace(spent = "136.60", previousTotal = "300", bySameDay = "5.00"))

        // The badge puts its arrow before the words.
        rule.onNodeWithText(
            context.getString(R.string.home_change_times, "27.3"),
            substring = true,
        ).assertIsDisplayed()
        rule.onNodeWithText("%", substring = true).assertDoesNotExist()
    }

    @Test
    fun aSmallerRiseStaysAPercentage() {
        show(pace(spent = "110", previousTotal = "300", bySameDay = "100"))

        rule.onNodeWithText(context.getString(R.string.home_change_more, "10%"), substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun whereItWentOpensTheCategoriesNotJustInsights() {
        val spending = CategorySpending(
            from = LocalDate.of(2026, 12, 1),
            to = LocalDate.of(2026, 12, 5),
            currency = "EUR",
            total = BigDecimal("12.40"),
            buckets = listOf(
                SpendingBucket(
                    SpendingBucketKind.CATEGORY,
                    Category(id = "c-snacks", name = "Snacks", slug = "snacks", isSystem = false),
                    BigDecimal("12.40"),
                    BigDecimal("100.00"),
                ),
            ),
        )
        show(pace(spent = "12.40", previousTotal = "0", bySameDay = "0"), spending)

        rule.onNodeWithText(context.getString(R.string.home_all_categories)).performClick()
        rule.onNodeWithText("Snacks").performClick()

        assertThat(categories).isEqualTo(2)
        assertThat(insights).isEqualTo(0)
    }

    @Test
    fun theSettingsTileOpensSettings() {
        show(pace(spent = "0", previousTotal = "0", bySameDay = "0"))

        rule.onNodeWithContentDescription(context.getString(R.string.home_settings)).performClick()

        assertThat(settings).isEqualTo(1)
    }

    private fun show(pace: MonthPace, spending: CategorySpending? = null) {
        val state = HomeUiState(
            loading = false,
            today = LocalDate.of(2026, 12, 5),
            pace = pace,
            categories = spending,
        )
        rule.setContent {
            EksodaTheme {
                HomeScreen(
                    state = state,
                    onReceiptsClick = {},
                    onInsightsClick = { insights++ },
                    onBudgetsOverClick = {},
                    onReviewClick = {},
                    onImportsClick = {},
                    onReceiptClick = {},
                    onSettingsClick = { settings++ },
                    onScanClick = { scans++ },
                    onRetry = {},
                    onCategoriesClick = { categories++ },
                )
            }
        }
    }
}
