package io.eksoda.core.designsystem.component

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.unit.Velocity

/**
 * For a list or a scrolling column inside a bottom sheet: put
 * `Modifier.nestedScroll(rememberSheetScrollFling(state))` before its scroll modifier, so the
 * leftover speed of a fling that runs into an end of the content doesn't reach the sheet.
 *
 * Material's sheet settles with whatever speed is left, which springs the open sheet past its
 * place and back. While it moves, the sheet takes every touch as a drag, so a fast scroll to an
 * end flickers and taps pick nothing. A fling down that starts with the content already at the
 * top still reaches the sheet, so a flick down there closes it as before.
 */
@Composable
fun rememberSheetScrollFling(state: ScrollableState): NestedScrollConnection =
    remember(state) { SheetScrollFling(atTop = { !state.canScrollBackward }) }

/**
 * Whether the content was at the top is read when the fling starts: the list reports a little
 * of a fling as consumed even when it could not move, so `consumed` can't tell.
 */
internal class SheetScrollFling(private val atTop: () -> Boolean) : NestedScrollConnection {
    private var startedAtTop = false

    override suspend fun onPreFling(available: Velocity): Velocity {
        startedAtTop = atTop()
        return Velocity.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.y > 0f && startedAtTop) Velocity.Zero else available
}
