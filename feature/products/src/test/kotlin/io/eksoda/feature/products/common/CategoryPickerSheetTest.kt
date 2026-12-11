package io.eksoda.feature.products.common

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.Category
import io.eksoda.feature.products.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@Config(qualifiers = "w411dp-h891dp")
@RunWith(AndroidJUnit4::class)
class CategoryPickerSheetTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val search = context.getString(R.string.categories_search)
    private val noMatch = context.getString(R.string.categories_no_match)
    private val office = Category("office", "Office coffee", slug = "office", isSystem = false)
    private val snacks = Category("snacks", "Snacks", slug = "snacks", isSystem = false)
    private val picked = mutableListOf<String?>()

    @Test
    fun theSelectedCategoryIsMarked() {
        show(selectedId = snacks.id)

        rule.onNodeWithText("Snacks").assertIsSelected()
    }

    @Test
    fun searchingNarrowsTheListAndATapPicks() {
        show(selectedId = null)

        rule.onNodeWithText(search).performTextInput("coffee")
        rule.onNodeWithText("Snacks").assertDoesNotExist()
        rule.onNodeWithText("Office coffee").performClick()

        // The pick arrives once the sheet has slid away.
        rule.runOnIdle { assertThat(picked).containsExactly("office") }
    }

    @Test
    fun noMatchSaysSo() {
        show(selectedId = null)

        rule.onNodeWithText(search).performTextInput("zzz")

        rule.onNodeWithText(noMatch).assertIsDisplayed()
    }

    @Test
    fun noListYetIsNotANoMatch() {
        show(selectedId = null, categories = emptyList())

        rule.onNodeWithText(noMatch).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.category_none)).assertIsDisplayed()
    }

    @Test
    fun noCategoryClearsTheChoice() {
        show(selectedId = snacks.id)

        rule.onNodeWithText(context.getString(R.string.category_none)).performClick()

        rule.runOnIdle { assertThat(picked).containsExactly(null) }
    }

    @Test
    fun theFieldShowsTheChosenCategoryAndOpensOnTap() {
        var clicks = 0
        rule.setContent {
            EksodaTheme { CategoryField(label = "Category", category = office) { clicks++ } }
        }

        rule.onNodeWithText("Office coffee").assertIsDisplayed().performClick()

        assertThat(clicks).isEqualTo(1)
    }

    private fun show(selectedId: String?, categories: List<Category> = listOf(office, snacks)) {
        rule.setContent {
            EksodaTheme {
                CategoryPickerSheet(
                    title = "Category",
                    categories = categories,
                    selectedId = selectedId,
                    onSelect = { picked += it },
                    onDismiss = {},
                )
            }
        }
    }
}
