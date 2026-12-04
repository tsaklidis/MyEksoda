package io.eksoda.feature.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.data.repository.UpdateCheckError
import io.eksoda.core.data.repository.UpdateCheckException
import io.eksoda.core.model.AppUpdate
import io.eksoda.core.testing.FakeBackupRepository
import io.eksoda.core.testing.FakeHouseholdRepository
import io.eksoda.core.testing.FakeSettingsRepository
import io.eksoda.core.testing.FakeSyncRepository
import io.eksoda.core.testing.FakeUpdateRepository
import io.eksoda.core.testing.MainDispatcherRule
import io.eksoda.core.testing.keepCollecting
import io.eksoda.core.testing.testHousehold
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock

/** The update check behind the Version row in Settings. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class SettingsUpdateCheckTest {
    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private val updates = FakeUpdateRepository()
    private val viewModel = SettingsViewModel(
        FakeHouseholdRepository(testHousehold()),
        FakeSettingsRepository(),
        FakeBackupRepository(),
        FakeSyncRepository(),
        updates,
        Clock.systemUTC(),
    )
    private val update get() = viewModel.uiState.value.update

    @Test
    fun `a check shows it is running, asks once however often tapped, then says so`() = runTest {
        keepCollecting(viewModel.uiState)
        advanceUntilIdle()
        val hold = CompletableDeferred<Unit>()
        updates.hold = hold
        viewModel.effects.test {
            viewModel.onEvent(SettingsEvent.CheckForUpdate)
            advanceUntilIdle()
            assertThat(update).isEqualTo(UpdateStatus(checking = true))
            viewModel.onEvent(SettingsEvent.CheckForUpdate)
            advanceUntilIdle()
            assertThat(updates.checks).isEqualTo(1)
            hold.complete(Unit)
            advanceUntilIdle()
            assertThat(awaitItem()).isEqualTo(SettingsEffect.UpToDate)
        }
        assertThat(update).isEqualTo(UpdateStatus())
    }

    @Test
    fun `a newer release stays offered until the dialog is closed`() = runTest {
        keepCollecting(viewModel.uiState)
        advanceUntilIdle()
        val newer = AppUpdate("0.3.20", "https://github.com/tsaklidis/MyEksoda/x.apk", true)
        updates.result = Result.success(newer)
        viewModel.effects.test {
            viewModel.onEvent(SettingsEvent.CheckForUpdate)
            advanceUntilIdle()
            expectNoEvents()
        }
        assertThat(update).isEqualTo(UpdateStatus(available = newer))
        viewModel.onEvent(SettingsEvent.UpdateDialogDismissed)
        advanceUntilIdle()
        assertThat(update).isEqualTo(UpdateStatus())
    }

    @Test
    fun `a failed check says why, and may be asked again`() = runTest {
        keepCollecting(viewModel.uiState)
        advanceUntilIdle()
        viewModel.effects.test {
            updates.result = Result.failure(UpdateCheckException(UpdateCheckError.BUSY))
            viewModel.onEvent(SettingsEvent.CheckForUpdate)
            advanceUntilIdle()
            assertThat(awaitItem())
                .isEqualTo(SettingsEffect.UpdateCheckFailed(UpdateCheckError.BUSY))
            assertThat(update).isEqualTo(UpdateStatus())
            // Anything unexpected counts as an unreadable answer.
            updates.result = Result.failure(IllegalStateException("?"))
            viewModel.onEvent(SettingsEvent.CheckForUpdate)
            advanceUntilIdle()
            assertThat(awaitItem())
                .isEqualTo(SettingsEffect.UpdateCheckFailed(UpdateCheckError.UNREADABLE))
        }
        assertThat(updates.checks).isEqualTo(2)
    }
}
