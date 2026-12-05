package io.eksoda.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.eksoda.core.designsystem.theme.EksodaTheme

/**
 * The header of a top-level tab (Home, Receipts, Insights, Products): an optional [overline]
 * and the [title] at the top left, the [actions] on the same line at the right.
 *
 * When the title and the actions do not fit on one line (a narrow phone, a large font), the
 * actions move to a line of their own above the title instead of cutting it. Only the title
 * decides: the overline wraps to the width left beside the actions.
 *
 * An empty [title] (Home before its first state) keeps its line but is not a heading.
 *
 * The end inset is sized for icon buttons, whose glyph sits 12 dp inside their touch area; a
 * [HeaderTileButton] makes up the difference itself.
 */
@Composable
fun TabHeader(
    title: String,
    modifier: Modifier = Modifier,
    overline: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Layout(
        content = {
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                color = EksodaTheme.colors.ink,
                modifier = if (title.isNotEmpty()) Modifier.semantics { heading() } else Modifier,
            )
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            if (overline != null) OverlineText(overline)
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 22.dp, bottom = 8.dp),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val actionRow = measurables[1].measure(loose)
        val titleWidth = measurables[0].maxIntrinsicWidth(loose.maxHeight)
        val width = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            titleWidth + actionRow.width
        }
        val sideBySide = titleWidth + actionRow.width <= width
        // Beside the actions, or (stacked) the same distance from both edges of the screen.
        val textWidth = if (sideBySide) {
            width - actionRow.width
        } else {
            width - TitleEndInset.roundToPx()
        }.coerceAtLeast(0)
        val text = loose.copy(maxWidth = textWidth)
        val overlineText = measurables.getOrNull(2)?.measure(text)
        val titleText = measurables[0].measure(text)
        val gap = if (overlineText != null) OverlineGap.roundToPx() else 0
        val block = (overlineText?.height ?: 0) + gap + titleText.height
        // Wider than the header (split screen): keep the first actions on screen.
        val actionsX = (width - actionRow.width).coerceAtLeast(0)
        val height = if (sideBySide) maxOf(block, actionRow.height) else actionRow.height + block
        layout(width, height) {
            val blockY = if (sideBySide) (height - block) / 2 else actionRow.height
            val actionsY = if (sideBySide) (height - actionRow.height) / 2 else 0
            overlineText?.placeRelative(0, blockY)
            titleText.placeRelative(0, blockY + (overlineText?.height ?: 0) + gap)
            actionRow.placeRelative(actionsX, actionsY)
        }
    }
}

/**
 * A tab header's single action as a bordered tile (Settings on Home, the help on Insights), with
 * its [label] as content description and tooltip.
 */
@Composable
fun HeaderTileButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = EksodaTheme.colors
    // Its edge lines up with the glyph of an icon button in another tab's header.
    LabelTooltip(label, modifier.padding(end = TitleEndInset)) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            color = colors.panel,
            border = BorderStroke(1.dp, colors.line),
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = colors.ink2,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** An icon button's glyph sits this far inside its 48 dp touch area. */
private val TitleEndInset = 12.dp

private val OverlineGap = 4.dp

@Preview(widthDp = 360)
@Composable
private fun TabHeaderPreview() {
    EksodaTheme {
        Column {
            TabHeader(title = "Δεκέμβριος", overline = "Καλημέρα") {
                HeaderTileButton(Icons.Outlined.Settings, "Ρυθμίσεις", onClick = {})
            }
            TabHeader(title = "Προϊόντα") {
                TooltipIconButton(Icons.AutoMirrored.Filled.Sort, "Ταξινόμηση", onClick = {})
                TooltipIconButton(Icons.Default.FilterList, "Φίλτρα", onClick = {})
            }
        }
    }
}
