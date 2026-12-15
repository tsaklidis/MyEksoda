package io.eksoda.feature.products.common

import androidx.compose.ui.unit.Velocity
import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SheetListFlingTest {
    @Test
    fun aFlingThatRunsIntoTheBottomStaysInTheList() = runTest {
        val left = Velocity(0f, -4000f)

        assertThat(SheetListFling.onPostFling(Velocity(0f, -2000f), left)).isEqualTo(left)
    }

    @Test
    fun aFlingUpWithTheListAlreadyAtTheBottomStaysInTheList() = runTest {
        val left = Velocity(0f, -4000f)

        assertThat(SheetListFling.onPostFling(Velocity.Zero, left)).isEqualTo(left)
    }

    @Test
    fun aFlingThatRunsIntoTheTopStaysInTheList() = runTest {
        val left = Velocity(0f, 4000f)

        assertThat(SheetListFling.onPostFling(Velocity(0f, 2000f), left)).isEqualTo(left)
    }

    @Test
    fun aFlingDownWithTheListAlreadyAtTheTopReachesTheSheet() = runTest {
        val left = Velocity(0f, 4000f)

        assertThat(SheetListFling.onPostFling(Velocity.Zero, left)).isEqualTo(Velocity.Zero)
    }
}
