package io.eksoda.core.data.imports

import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Enqueues one ImportWorker run per job as unique work "import-<jobId>", needing a network
 * connection. A job waits in `pending` while the phone is offline.
 *
 * A run the user asked for is expedited only from Android 12 ([sdkInt] 31). Below it
 * WorkManager runs expedited work in a foreground service of its own with a notification, and
 * on some phones (MIUI on Android 11) that service and its "Importing receipt…" notification
 * outlive the import and stay until the app is killed. There a normal run starts at once while
 * the app is open (WorkManager runs work whose network is there in the app's process), and
 * otherwise when the system's job scheduler gets to it; the job is stored either way.
 */
@Singleton
class ImportScheduler(private val workManager: WorkManager, private val sdkInt: Int) {
    @Inject
    constructor(workManager: WorkManager) : this(workManager, Build.VERSION.SDK_INT)

    /**
     * A new or requeued job: runs now. An already queued run is kept. [userInitiated]: the user
     * just scanned, pasted, shared or retried it, so from Android 12 the run is expedited and
     * starts at once instead of whenever the scheduler gets to it. Without expedited quota it
     * runs as normal work.
     */
    fun enqueue(jobId: String, userInitiated: Boolean = false) =
        enqueue(jobId, delayMillis = 0, ExistingWorkPolicy.KEEP, expedited = userInitiated)

    /**
     * The next attempt after a retryable failure. Called from the running worker, so the
     * request is appended: the current run finishes first.
     */
    fun enqueueRetry(jobId: String, delayMillis: Long) =
        enqueue(jobId, delayMillis, ExistingWorkPolicy.APPEND_OR_REPLACE)

    /**
     * The user asked a job waiting for its next attempt to try now: its delayed run (and a run
     * in progress) is replaced by one that starts at once, expedited from Android 12.
     */
    fun runNow(jobId: String) =
        enqueue(jobId, delayMillis = 0, ExistingWorkPolicy.REPLACE, expedited = true)

    /**
     * A job left importing with no run in sight (a run lost, or kept queued but never started):
     * its queued run is replaced by a new one. Not expedited: the app is starting, not the user
     * asking.
     */
    fun requeue(jobId: String) = enqueue(jobId, delayMillis = 0, ExistingWorkPolicy.REPLACE)

    /** Whether a run of the job is running now. */
    fun isRunning(jobId: String): Boolean = workManager.getWorkInfosForUniqueWork("import-$jobId")
        .get().any { it.state == WorkInfo.State.RUNNING }

    /** Stops the queued runs of a job that no longer exists (after a restore). */
    fun cancel(jobId: String) {
        workManager.cancelUniqueWork("import-$jobId")
    }

    private fun enqueue(
        jobId: String,
        delayMillis: Long,
        policy: ExistingWorkPolicy,
        expedited: Boolean = false,
    ) {
        val builder = OneTimeWorkRequestBuilder<ImportWorker>()
            .setInputData(workDataOf(ImportWorker.KEY_JOB_ID to jobId))
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
            )
        // Expedited work cannot be delayed. This branch also takes a run the user asked for
        // below Android 12 (delay 0), not only delayed retries: keep it free of retry-only rules.
        if (expedited && sdkInt >= Build.VERSION_CODES.S) {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        } else {
            builder.setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
        }
        workManager.enqueueUniqueWork("import-$jobId", policy, builder.build())
    }
}
