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
import io.eksoda.core.model.MonthPace
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class HomeScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var scans = 0
    private var settings = 0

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
    fun theSettingsTileOpensSettings() {
        show(pace(spent = "0", previousTotal = "0", bySameDay = "0"))

        rule.onNodeWithContentDescription(context.getString(R.string.home_settings)).performClick()

        assertThat(settings).isEqualTo(1)
    }

    private fun show(pace: MonthPace) {
        val state = HomeUiState(loading = false, today = LocalDate.of(2026, 12, 5), pace = pace)
        rule.setContent {
            EksodaTheme {
                HomeScreen(
                    state = state,
                    onReceiptsClick = {},
                    onInsightsClick = {},
                    onBudgetsOverClick = {},
                    onReviewClick = {},
                    onImportsClick = {},
                    onReceiptClick = {},
                    onSettingsClick = { settings++ },
                    onScanClick = { scans++ },
                    onRetry = {},
                )
            }
        }
    }
}
