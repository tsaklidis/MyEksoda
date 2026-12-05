package io.eksoda.core.designsystem.component

import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isLessThan
import io.eksoda.core.designsystem.theme.EksodaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TabHeaderTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun theActionsSitBesideTheTitleWhenBothFit() {
        rule.setContent { Header(widthDp = 400) }

        val title = bounds(rule.onNodeWithText(TITLE))
        val sort = bounds(rule.onNodeWithContentDescription(SORT))
        // On one line: the title starts before the actions and shares their vertical band.
        assertThat(title.right).isLessThan(sort.left + 0.5f)
        assertThat(title.top).isLessThan(sort.bottom)
        assertThat(sort.top).isLessThan(title.bottom)
    }

    @Test
    fun theActionsMoveAboveTheTitleWhenTheyDoNotFit() {
        // 92 dp inside the padding: the two 48 dp buttons alone leave no room for any title.
        rule.setContent { Header(widthDp = 120) }

        val title = bounds(rule.onNodeWithText(TITLE))
        val sort = bounds(rule.onNodeWithContentDescription(SORT))
        // The title is whole, on its own line under the actions.
        assertThat(title.top).isGreaterThanOrEqualTo(sort.bottom)
        rule.onNodeWithText(TITLE).assertIsDisplayed()
        // Wider than the header: the first action stays on screen, the last one is cut.
        assertThat(sort.left).isGreaterThanOrEqualTo(0f)
    }

    @Test
    fun aLongOverlineWrapsBesideTheActionsInsteadOfStackingThem() {
        val overline = List(20) { "1 Νοε 2025 – 30 Νοε 2026 · EUR" }.joinToString(" ")
        rule.setContent {
            EksodaTheme {
                TabHeader(
                    title = "Ανάλυση",
                    overline = overline,
                    modifier = Modifier.width(400.dp),
                ) {
                    HeaderTileButton(Icons.Outlined.Settings, SETTINGS, onClick = {})
                }
            }
        }

        val title = bounds(rule.onNodeWithText("Ανάλυση"))
        val tile = bounds(rule.onNodeWithContentDescription(SETTINGS))
        assertThat(title.right).isLessThan(tile.left + 0.5f)
        assertThat(bounds(rule.onNodeWithText(overline)).right).isLessThan(tile.left + 0.5f)
    }

    @Test
    fun anEmptyTitleIsNotAHeading() {
        rule.setContent { EksodaTheme { TabHeader(title = "", overline = "Καλημέρα") } }

        rule.onNode(isHeading()).assertDoesNotExist()
    }

    @Test
    fun theTitleIsAHeadingUnderItsOverline() {
        rule.setContent {
            EksodaTheme {
                TabHeader(title = TITLE, overline = "Καλημέρα") {
                    HeaderTileButton(Icons.Outlined.Settings, SETTINGS, onClick = {})
                }
            }
        }

        rule.onNode(isHeading() and hasText(TITLE)).assertIsDisplayed()
        val overline = bounds(rule.onNodeWithText("Καλημέρα"))
        assertThat(overline.bottom).isLessThan(bounds(rule.onNodeWithText(TITLE)).top + 0.5f)
    }

    @Test
    fun aTileButtonIsClickableAndLabeled() {
        var clicks = 0
        rule.setContent {
            EksodaTheme {
                TabHeader(title = TITLE) {
                    HeaderTileButton(Icons.Outlined.Settings, SETTINGS, onClick = { clicks++ })
                }
            }
        }

        rule.onNodeWithContentDescription(SETTINGS).performClick()

        assertThat(clicks).isEqualTo(1)
    }

    @Test
    fun aLongPressOnATileButtonShowsItsLabel() {
        rule.setContent {
            EksodaTheme {
                HeaderTileButton(Icons.Outlined.Settings, SETTINGS, onClick = {})
            }
        }

        assertTooltipOnLongPress(SETTINGS)
    }

    @Test
    fun aLongPressOnAnIconButtonShowsItsLabel() {
        rule.setContent {
            EksodaTheme { TooltipIconButton(Icons.Default.FilterList, FILTER, onClick = {}) }
        }

        assertTooltipOnLongPress(FILTER)
    }

    @Test
    fun anIconButtonIsClickableAndKeepsItsBadge() {
        var clicks = 0
        rule.setContent {
            EksodaTheme {
                TooltipIconButton(
                    Icons.Default.FilterList,
                    FILTER,
                    onClick = { clicks++ },
                    badge = { Badge { Text("3") } },
                )
            }
        }

        rule.onNodeWithContentDescription(FILTER).performClick()

        assertThat(clicks).isEqualTo(1)
        rule.onNodeWithText("3").assertIsDisplayed()
    }

    @Composable
    private fun Header(widthDp: Int) {
        EksodaTheme {
            TabHeader(title = TITLE, modifier = Modifier.width(widthDp.dp)) {
                TooltipIconButton(Icons.AutoMirrored.Filled.Sort, SORT, onClick = {})
                TooltipIconButton(Icons.Default.FilterList, FILTER, onClick = {})
            }
        }
    }

    /** Before the long press only the content description carries the label; after, a tooltip. */
    private fun assertTooltipOnLongPress(label: String) {
        rule.onNodeWithText(label).assertDoesNotExist()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription(label).performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(TOOLTIP_FADE_IN_MS)
        rule.onNodeWithText(label).assertExists()
    }

    private fun bounds(node: SemanticsNodeInteraction): Rect =
        node.fetchSemanticsNode().boundsInRoot

    private companion object {
        const val TITLE = "Αποδείξεις"
        const val SORT = "Ταξινόμηση"
        const val FILTER = "Φίλτρα"
        const val SETTINGS = "Ρυθμίσεις"
        const val TOOLTIP_FADE_IN_MS = 300L
    }
}
