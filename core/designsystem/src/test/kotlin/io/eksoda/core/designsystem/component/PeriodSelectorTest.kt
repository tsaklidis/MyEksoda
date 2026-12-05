package io.eksoda.core.designsystem.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isLessThanOrEqualTo
import io.eksoda.core.designsystem.theme.EksodaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PeriodSelectorTest {
    @get:Rule
    val rule = createComposeRule()

    private val labels = listOf(
        "Σήμερα",
        "Αυτή η εβδομάδα",
        "Αυτός ο μήνας",
        "Προηγούμενος μήνας",
        "3 μήνες",
        "Φέτος",
        "Προσαρμοσμένο εύρος",
    )
    private val width = 360f
    private val padding = 16f

    @Test
    fun theSelectedChipIsScrolledIntoViewWhenTheSelectorAppears() {
        rule.setContent { Selector(labels, labels.lastIndex) }

        assertInView(labels.last())
    }

    @Test
    fun theSelectedChipIsScrolledIntoViewRightToLeft() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Selector(labels, labels.lastIndex)
            }
        }

        assertInView(labels.last())
    }

    @Test
    fun theSelectedChipIsScrolledIntoViewWhenTheSelectionChanges() {
        var selected by mutableIntStateOf(0)
        rule.setContent { Selector(labels, selected) }
        assertInView(labels.first())

        // A chip in the middle, past the right edge: it stops one margin short of the edge.
        selected = 4
        assertInView(labels[4])

        selected = 0
        assertInView(labels.first())
    }

    @Test
    fun theSelectedChipStaysInViewWhenItsLabelGrows() {
        var custom by mutableStateOf("Εύρος")
        rule.setContent { Selector(labels.dropLast(1) + custom, labels.lastIndex) }
        assertInView("Εύρος")

        custom = "1 Ιανουαρίου – 31 Δεκεμβρίου 2026"
        assertInView(custom)
    }

    @Test
    fun aSwipeAwayFromTheSelectedChipIsNotUndone() {
        rule.setContent { Selector(labels, labels.lastIndex) }
        rule.waitForIdle()
        val revealed = rowScroll()

        rule.onNode(hasScrollAction()).performTouchInput { swipeRight() }
        rule.waitForIdle()

        assertThat(revealed - rowScroll()).isGreaterThan(0f)
    }

    @Test
    fun anEnclosingVerticalScrollStaysWhereItIs() {
        lateinit var outer: ScrollState
        rule.setContent {
            outer = rememberScrollState(initial = 1_000)
            Column(Modifier.height(300.dp).verticalScroll(outer)) {
                Spacer(Modifier.height(100.dp))
                Selector(labels, labels.lastIndex)
                Spacer(Modifier.height(3_000.dp))
            }
        }
        rule.waitForIdle()

        assertThat(outer.value).isEqualTo(1_000)
    }

    @Composable
    private fun Selector(labels: List<String>, selectedIndex: Int) {
        EksodaTheme {
            PeriodSelector(
                labels = labels,
                selectedIndex = selectedIndex,
                onSelect = {},
                modifier = Modifier.width(width.dp),
                contentPadding = PaddingValues(horizontal = padding.dp),
            )
        }
    }

    private fun rowScroll(): Float = rule.onNode(hasScrollAction()).fetchSemanticsNode()
        .config[SemanticsProperties.HorizontalScrollAxisRange].value()

    /** The whole chip lies inside the selector, at least [padding] from both of its edges. */
    private fun assertInView(label: String) {
        rule.waitForIdle()
        val density = rule.density.density
        val text = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
        // Unclipped bounds; the chip reaches 14 dp past its text on both sides.
        val left = text.positionInRoot.x / density - 14f
        val right = text.positionInRoot.x / density + text.size.width / density + 14f
        assertThat(left).isGreaterThanOrEqualTo(padding - 0.5f)
        assertThat(right).isLessThanOrEqualTo(width - padding + 0.5f)
    }
}
