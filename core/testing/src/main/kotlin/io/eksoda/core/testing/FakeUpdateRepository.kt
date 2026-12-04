package io.eksoda.core.testing

import io.eksoda.core.data.repository.UpdateRepository
import io.eksoda.core.model.AppUpdate
import kotlinx.coroutines.CompletableDeferred

/**
 * [UpdateRepository] answering [result] (up to date by default). With [hold] set, a check waits
 * until it completes, so a test sees the check while it runs.
 */
class FakeUpdateRepository : UpdateRepository {
    var result: Result<AppUpdate?> = Result.success(null)
    var hold: CompletableDeferred<Unit>? = null

    /** How many checks were asked. */
    var checks = 0
        private set

    override suspend fun check(): Result<AppUpdate?> {
        checks++
        hold?.await()
        return result
    }
}
