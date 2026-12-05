package io.eksoda.feature.receipts.list

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.feature.receipts.R
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

// A common phone: Robolectric's default screen is too short for the empty state.
@Config(qualifiers = "w411dp-h891dp")
@RunWith(AndroidJUnit4::class)
class ReceiptListScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var scans = 0
    private var imports = 0
    private var manual = 0

    @Test
    fun theTitleIsTheHeaderHeading() {
        show()

        rule.onNode(isHeading() and hasText(context.getString(R.string.receipts_title)))
            .assertIsDisplayed()
    }

    @Test
    fun theEmptyListOffersTheScan() {
        show()

        rule.onNodeWithText(context.getString(R.string.receipts_empty)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.receipts_scan)).performClick()

        assertThat(scans).isEqualTo(1)
    }

    @Test
    fun theHeaderActionsWork() {
        show()

        rule.onNodeWithContentDescription(context.getString(R.string.receipts_imports))
            .performClick()
        rule.onNodeWithContentDescription(context.getString(R.string.manual_add)).performClick()

        assertThat(imports).isEqualTo(1)
        assertThat(manual).isEqualTo(1)
    }

    @Test
    fun aLongPressOnImportsAndAddExpenseShowsTheirLabels() {
        show()

        listOf(R.string.receipts_imports, R.string.manual_add).forEach { label ->
            val text = context.getString(label)
            rule.onNodeWithText(text).assertDoesNotExist()
            rule.mainClock.autoAdvance = false
            rule.onNodeWithContentDescription(text).performTouchInput { longClick() }
            rule.mainClock.advanceTimeBy(TOOLTIP_FADE_IN_MS)
            rule.onNodeWithText(text).assertExists()
            // Past the tooltip's time on screen, before the next one.
            rule.mainClock.autoAdvance = true
            rule.mainClock.advanceTimeBy(TOOLTIP_GONE_MS)
            rule.waitForIdle()
        }
    }

    @Test
    fun sortAndFilterAreLabeled() {
        show()

        rule.onNodeWithContentDescription(context.getString(R.string.sort_title))
            .assertIsDisplayed()
        rule.onNodeWithContentDescription(context.getString(R.string.filter_title))
            .assertIsDisplayed()
    }

    private fun show() {
        rule.setContent {
            EksodaTheme {
                ReceiptListScreen(
                    state = ReceiptListUiState(),
                    // A StateFlow: its cached PagingData shows at once, without a collection.
                    items = MutableStateFlow(PagingData.empty<ReceiptListItem>())
                        .collectAsLazyPagingItems(),
                    onEvent = {},
                    onReceiptClick = {},
                    onScanClick = { scans++ },
                    onImportsClick = { imports++ },
                    onAddManualClick = { manual++ },
                )
            }
        }
    }

    private companion object {
        const val TOOLTIP_FADE_IN_MS = 300L
        const val TOOLTIP_GONE_MS = 3_000L
    }
}
