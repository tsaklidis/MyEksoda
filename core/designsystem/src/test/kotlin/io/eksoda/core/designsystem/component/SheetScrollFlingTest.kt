package io.eksoda.core.designsystem.component

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeWithVelocity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import assertk.assertions.isTrue
import io.eksoda.core.designsystem.theme.EksodaTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Config(qualifiers = "w411dp-h891dp")
@RunWith(AndroidJUnit4::class)
class SheetScrollFlingTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var listState: LazyListState
    private lateinit var sheetState: SheetState
    private var dismissed = 0

    @Test
    fun aFlingThatRunsIntoTheBottomStaysInTheList() = runTest {
        val fling = SheetScrollFling(atTop = { false })
        val left = Velocity(0f, -4000f)

        fling.onPreFling(Velocity(0f, -6000f))

        assertThat(fling.onPostFling(Velocity(0f, -2000f), left)).isEqualTo(left)
    }

    @Test
    fun aFlingThatRunsIntoTheTopStaysInTheList() = runTest {
        val fling = SheetScrollFling(atTop = { false })
        val left = Velocity(0f, 4000f)

        fling.onPreFling(Velocity(0f, 6000f))

        assertThat(fling.onPostFling(Velocity(0f, 2000f), left)).isEqualTo(left)
    }

    @Test
    fun aFlingDownFromTheTopReachesTheSheet() = runTest {
        val fling = SheetScrollFling(atTop = { true })

        fling.onPreFling(Velocity(0f, 4000f))

        // The list reports a little as consumed even when it could not move.
        assertThat(fling.onPostFling(Velocity(0f, 30f), Velocity(0f, 3970f)))
            .isEqualTo(Velocity.Zero)
    }

    @Test
    fun aFlingUpFromTheTopStaysInTheList() = runTest {
        val fling = SheetScrollFling(atTop = { true })
        val left = Velocity(0f, -100f)

        fling.onPreFling(Velocity(0f, -4000f))

        assertThat(fling.onPostFling(Velocity(0f, -3900f), left)).isEqualTo(left)
    }

    @Test
    fun aFastScrollIntoTheBottomLeavesTheSheetStill() {
        show(firstItem = 80)

        val moved = flickAndMeasure(-FLICK)

        assertThat(listState.canScrollForward).isEqualTo(false)
        assertThat(moved).isLessThan(1f)
    }

    @Test
    fun aFastScrollIntoTheTopLeavesTheSheetStill() {
        show(firstItem = 4)

        val moved = flickAndMeasure(FLICK)

        assertThat(listState.canScrollBackward).isEqualTo(false)
        assertThat(moved).isLessThan(1f)
        rule.runOnIdle {
            assertThat(sheetState.isVisible).isTrue()
            assertThat(dismissed).isEqualTo(0)
        }
    }

    @Test
    fun aShortFlickDownFromTheTopClosesTheSheet() {
        show(firstItem = 0)

        // Too short to close the sheet by distance: only its speed closes it.
        rule.onNodeWithTag(LIST).performTouchInput {
            swipeWithVelocity(center, center + Offset(0f, SHORT_FLICK), SHORT_FLICK_SPEED)
        }

        rule.runOnIdle { assertThat(dismissed).isEqualTo(1) }
    }

    /** Flicks the list by [distance] (down when positive) and returns how far the sheet moved. */
    private fun flickAndMeasure(distance: Float): Float {
        val open = rule.runOnIdle { sheetState.requireOffset() }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag(LIST).performTouchInput {
            swipe(center, center + Offset(0f, distance), durationMillis = FLICK_MILLIS)
        }
        var moved = 0f
        repeat(FRAMES) {
            rule.mainClock.advanceTimeByFrame()
            moved = max(moved, abs(sheetState.requireOffset() - open))
        }
        rule.mainClock.autoAdvance = true
        return moved
    }

    private fun show(firstItem: Int) {
        rule.setContent {
            EksodaTheme {
                listState = rememberLazyListState()
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ModalBottomSheet(onDismissRequest = { dismissed++ }, sheetState = sheetState) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxHeight(0.9f)
                            .testTag(LIST)
                            .nestedScroll(rememberSheetScrollFling(listState)),
                    ) {
                        items(ROWS) { Text("Row $it", Modifier.fillMaxWidth().height(48.dp)) }
                    }
                }
            }
        }
        rule.runOnIdle { runBlocking { listState.scrollToItem(firstItem) } }
    }

    private companion object {
        const val LIST = "list"
        const val ROWS = 100
        const val FLICK = 120f
        const val FLICK_MILLIS = 40L
        const val SHORT_FLICK = 40f
        const val SHORT_FLICK_SPEED = 2000f
        const val FRAMES = 60
    }
}
