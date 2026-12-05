package io.eksoda.core.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
 * actions move to a line of their own above the title instead of cutting it.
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
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (overline != null) OverlineText(overline)
                Text(
                    title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = EksodaTheme.colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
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
        if (titleWidth + actionRow.width <= width) {
            val titleBlock = measurables[0].measure(
                loose.copy(maxWidth = width - actionRow.width),
            )
            val height = maxOf(titleBlock.height, actionRow.height)
            layout(width, height) {
                titleBlock.placeRelative(0, (height - titleBlock.height) / 2)
                actionRow.placeRelative(width - actionRow.width, (height - actionRow.height) / 2)
            }
        } else {
            // Stacked: the title keeps the same distance from both edges of the screen.
            val inset = TitleEndInset.roundToPx()
            val titleBlock = measurables[0].measure(
                loose.copy(maxWidth = (width - inset).coerceAtLeast(0)),
            )
            layout(width, actionRow.height + titleBlock.height) {
                actionRow.placeRelative(width - actionRow.width, 0)
                titleBlock.placeRelative(0, actionRow.height)
            }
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
