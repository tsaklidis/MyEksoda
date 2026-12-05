package io.eksoda.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.eksoda.core.designsystem.theme.ButtonShape
import io.eksoda.core.designsystem.theme.EksodaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Period chips: "This month", "Last month", "3 months", "Year" (docs/design/ui-redesign.md §3).
 * The selected chip is ink with dark text: neutral, not an accent, because the accents mean
 * "this period" and "the previous one".
 *
 * [contentPadding] goes inside the scrolling row, so the chips scroll to the screen edges; the
 * selected chip, with that margin, is kept in view when the selector appears and when the
 * selection or the labels change.
 */
@Composable
fun PeriodSelector(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val colors = EksodaTheme.colors
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val reveal = remember(scrollState, scope) { SelectedChipReveal(scrollState, scope) }
    val layoutDirection = LocalLayoutDirection.current
    val margins = with(LocalDensity.current) {
        contentPadding.calculateLeftPadding(layoutDirection).toPx() to
            contentPadding.calculateRightPadding(layoutDirection).toPx()
    }

    Row(
        modifier = modifier
            .onPlaced { reveal.viewport = it }
            .horizontalScroll(scrollState)
            .padding(contentPadding)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Surface(
                shape = ButtonShape,
                color = if (selected) colors.ink else colors.panel,
                contentColor = if (selected) MaterialTheme.colorScheme.background else colors.ink2,
                border = if (selected) null else BorderStroke(1.dp, colors.line),
                modifier = Modifier
                    .then(
                        if (selected) {
                            Modifier.onGloballyPositioned { chip ->
                                reveal.show(chip, key = index to labels, margins, layoutDirection)
                            }
                        } else {
                            Modifier
                        },
                    )
                    .heightIn(min = 36.dp)
                    .selectable(
                        selected = selected,
                        onClick = { onSelect(index) },
                        role = Role.Tab,
                    ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = label, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * Scrolls the chip row, and only the row, until the selected chip and its margins are in view.
 * A BringIntoViewRequester would not do: its request also scrolls every enclosing scrollable,
 * so the Insights screen would jump back up to the chips whenever it is recreated.
 */
private class SelectedChipReveal(
    private val scrollState: ScrollState,
    private val scope: CoroutineScope,
) {
    /** The visible part of the row, outside the scroll. */
    var viewport: LayoutCoordinates? = null

    // The selection and labels last shown: each is brought into view once, so a swipe away
    // from the selected chip is not undone.
    private var shown: Any? = null

    fun show(
        chip: LayoutCoordinates,
        key: Any,
        margins: Pair<Float, Float>,
        layoutDirection: LayoutDirection,
    ) {
        val viewport = viewport?.takeIf { it.isAttached } ?: return
        if (!chip.isAttached || key == shown) return
        val first = shown == null
        shown = key
        val bounds = viewport.localBoundingBoxOf(chip, clipBounds = false)
        val left = bounds.left - margins.first
        val right = bounds.right + margins.second
        val dx = when {
            left < 0f -> left
            right > viewport.size.width -> right - viewport.size.width
            else -> return
        }
        // Right to left, a larger scroll value moves the row the other way.
        val delta = if (layoutDirection == LayoutDirection.Rtl) -dx else dx
        scope.launch {
            // Appearing, the row starts where it belongs; a new selection glides there.
            if (first) scrollState.scrollBy(delta) else scrollState.animateScrollBy(delta)
        }
    }
}

@Preview(widthDp = 360)
@Composable
private fun PeriodSelectorPreview() {
    EksodaTheme {
        PeriodSelector(
            labels = listOf(
                "Σήμερα",
                "Αυτή η εβδομάδα",
                "Αυτός ο μήνας",
                "Προηγούμενος μήνας",
                "3 μήνες",
                "Φέτος",
                "Προσαρμοσμένο εύρος",
            ),
            selectedIndex = 0,
            onSelect = {},
            contentPadding = PaddingValues(horizontal = 16.dp),
        )
    }
}
