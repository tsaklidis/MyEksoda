package io.eksoda.feature.products.list

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.Product
import io.eksoda.feature.products.R
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

// A common phone: Robolectric's default screen is too short for the empty state.
@Config(qualifiers = "w411dp-h891dp")
@RunWith(AndroidJUnit4::class)
class ProductListScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val newProduct = context.getString(R.string.product_new)
    private var creates = 0

    @Test
    fun theEmptyListOffersANewProduct() {
        show()

        rule.onNode(emptyStateButton).performClick()

        assertThat(creates).isEqualTo(1)
    }

    @Test
    fun newProductIsAHeaderActionWithATooltip() {
        show()

        rule.onNodeWithContentDescription(newProduct).performClick()
        assertThat(creates).isEqualTo(1)

        // Only the empty state's button carries the words until the long press.
        rule.onNode(emptyStateButton).assertIsDisplayed()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription(newProduct).performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(TOOLTIP_FADE_IN_MS)
        assertThat(rule.onAllNodes(hasText(newProduct)).fetchSemanticsNodes().size).isEqualTo(2)
    }

    @Test
    fun theOtherHeaderActionsAreLabeled() {
        show()

        listOf(R.string.review_title, R.string.sort_title, R.string.more_options).forEach {
            rule.onNodeWithContentDescription(context.getString(it)).assertIsDisplayed()
        }
    }

    private fun show() {
        rule.setContent {
            EksodaTheme {
                ProductListScreen(
                    state = ProductListUiState(),
                    // A StateFlow: its cached PagingData shows at once, without a collection.
                    items = MutableStateFlow(PagingData.empty<Product>())
                        .collectAsLazyPagingItems(),
                    onEvent = {},
                    onProductClick = {},
                    onReviewClick = {},
                    onCategoriesClick = {},
                    onMerchantsClick = {},
                    onCreateClick = { creates++ },
                )
            }
        }
    }

    private val emptyStateButton get() = hasText(newProduct) and hasClickAction()

    private companion object {
        const val TOOLTIP_FADE_IN_MS = 300L
    }
}
