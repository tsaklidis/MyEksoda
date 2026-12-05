package io.eksoda.core.designsystem.component

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Shows [label] in a plain tooltip when [content] is long-pressed or hovered. Every icon-only
 * action gets one, so sighted users can read what TalkBack already says.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabelTooltip(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    TooltipBox(
        // Below: the actions sit at the top of the screen, under the status bar.
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            TooltipAnchorPosition.Below,
        ),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        modifier = modifier,
        content = content,
    )
}

/** An icon-only button whose [label] is both its content description and its tooltip. */
@Composable
fun TooltipIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: (@Composable BoxScope.() -> Unit)? = null,
) {
    LabelTooltip(label, modifier) {
        IconButton(onClick = onClick) {
            if (badge == null) {
                Icon(icon, contentDescription = label)
            } else {
                BadgedBox(badge = badge) { Icon(icon, contentDescription = label) }
            }
        }
    }
}
