package io.eksoda.core.data.imports

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import dagger.hilt.android.qualifiers.ApplicationContext
import io.eksoda.core.data.db.WriteCoordinator
import io.eksoda.core.database.dao.ImportJobDao
import io.eksoda.engine.ErrorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** The app's versionCode, for the after-update retry. */
@Singleton
class AppVersion @Inject constructor(@ApplicationContext context: Context) {
    val code: Long = PackageInfoCompat.getLongVersionCode(
        context.packageManager.getPackageInfo(context.packageName, 0),
    )
}

/** Runs once per app start (from the Application). */
class ImportStartup @Inject constructor(
    private val jobs: ImportJobDao,
    private val coordinator: WriteCoordinator,
    private val scheduler: ImportScheduler,
    private val preferences: DataStore<Preferences>,
    private val appVersion: AppVersion,
    private val clock: Clock,
) {
    suspend fun run() {
        // The pending jobs below are queued again whatever goes wrong here; the update's retry
        // is tried again at the next start (the version is recorded only on success).
        val retried = runCatching { retryAfterUpdate() }
        (retried.exceptionOrNull() as? CancellationException)?.let { throw it }
        // WorkManager keeps queued work across restarts; this also covers work that was lost
        // (e.g. a restored database). Queued runs are kept, so nothing runs twice, except for a
        // job still on its first attempt that nothing has touched for [STALE_MILLIS]: an attempt
        // counts itself when it starts and ends well within that, so its run was lost or never
        // starts (a run an older version queued), and it is replaced (issue #108). A job
        // waiting after an error keeps its delayed run.
        val now = clock.millis()
        for (job in jobs.pending()) {
            if (job.lastErrorCode == null && now - job.updatedAt > STALE_MILLIS) {
                scheduler.requeue(job.id)
            } else {
                scheduler.enqueue(job.id)
            }
        }
    }

    /**
     * On the first start of a new versionCode, jobs that failed with a format change, an
     * inconsistent page or an internal error go back to pending once: the new version may have
     * the parser fix. `app_version_at_failure` prevents loops. The user did not ask again, so a
     * receipt deleted since the original request is not brought back.
     */
    private suspend fun retryAfterUpdate() {
        val lastVersion = preferences.data.first()[LAST_VERSION_KEY]
        if (lastVersion != null && lastVersion >= appVersion.code) return
        val candidates = jobs.failedBeforeVersion(AFTER_UPDATE_CODES, appVersion.code)
        val requeued = coordinator.write {
            candidates.filter { jobs.requeueFailed(it.id, clock.millis(), byUser = false) == 1 }
        }
        requeued.forEach { scheduler.enqueue(it.id) }
        preferences.edit { it[LAST_VERSION_KEY] = appVersion.code }
    }

    internal companion object {
        /** How long a job on its first attempt may go untouched before its run is replaced. */
        const val STALE_MILLIS: Long = 60 * 60 * 1000L

        private val LAST_VERSION_KEY = longPreferencesKey("last_started_version_code")

        /** The engine's list: the imports screen promises this retry for the same codes. */
        private val AFTER_UPDATE_CODES = ErrorCode.entries.filter {
            it.retriedAfterUpdate
        }.map { it.code }
    }
}
