package io.eksoda.feature.products.common

import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.unit.Velocity

/**
 * Sits between a list and the bottom sheet that holds it, so the leftover speed of a fling
 * that runs into an end of the list doesn't reach the sheet.
 *
 * Material's sheet settles with whatever speed is left. At the bottom of the list, that springs
 * the open sheet up and back. While it moves, the sheet takes every touch as a drag, so a fast
 * scroll to the end flickers and taps on the rows pick nothing. At the top, the speed is enough
 * to close the sheet. A fling down that starts with the list already at the top (the list
 * consumed none of it) still reaches the sheet and closes it, as a swipe down should.
 */
internal object SheetListFling : NestedScrollConnection {
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        if (available.y < 0f || consumed.y != 0f) available else Velocity.Zero
}
