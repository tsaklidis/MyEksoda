package io.eksoda.core.data.imports

import io.eksoda.core.data.db.WriteCoordinator
import io.eksoda.core.database.dao.ImportJobDao
import io.eksoda.core.database.entity.ImportJobEntity
import io.eksoda.core.model.ImportRemedy
import io.eksoda.core.model.ImportSubmission
import io.eksoda.engine.Engine
import io.eksoda.engine.Remedy
import io.eksoda.engine.remedyFor
import io.eksoda.engine.url.parseSubmittedUrl
import java.time.Clock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Submitting receipt links.
 * Nothing is fetched here: the job is stored and the worker is queued.
 */
@Singleton
class ImportService @Inject constructor(
    private val engine: Engine,
    private val jobs: ImportJobDao,
    private val coordinator: WriteCoordinator,
    private val scheduler: ImportScheduler,
    private val clock: Clock,
) {
    /**
     * Stores or reuses the job for this link's identity. Invalid, unsupported and unrecognized
     * links throw the engine's ReceiptException at once and store nothing.
     */
    suspend fun submit(rawUrl: String): ImportSubmission {
        val link = engine.resolve(rawUrl)
        val identity = link.identity
        val now = clock.millis()
        val submission = coordinator.write {
            val existing = jobs.findByIdentity(identity.providerCode, identity.identity)
            val importedReceipt = existing?.receiptId?.takeIf {
                existing.status == STATUS_COMPLETED && existing.outcome != OUTCOME_RECEIPT_DELETED
            }
            when {
                existing == null -> {
                    val job = ImportJobEntity(
                        id = UUID.randomUUID().toString(),
                        providerCode = identity.providerCode,
                        urlIdentity = identity.identity,
                        submittedUrl = identity.canonicalUrl,
                        urlFingerprint = identity.urlFingerprint,
                        sourceHost = parseSubmittedUrl(identity.canonicalUrl).host,
                        issuerVat = identity.issuerVat,
                        status = STATUS_PENDING,
                        outcome = null,
                        attemptCount = 0,
                        nextAttemptAt = now,
                        lastErrorCode = null,
                        lastErrorMessage = null,
                        receiptId = null,
                        finishedAt = null,
                        appVersionAtFailure = null,
                        createdAt = now,
                        updatedAt = now,
                        requestedAt = now,
                    )
                    jobs.insert(job)
                    ImportSubmission.Queued(job.id)
                }

                importedReceipt != null -> ImportSubmission.AlreadyImported(importedReceipt)

                // Failed with an error asking again cannot change (the same rule as Retry: the page
                // was read, and this version reads it the same way): the answer is that error, at
                // once, and nothing is fetched. Removing the import lets the link be tried anew.
                remedyOf(existing.status, existing.lastErrorCode).let {
                    it != null && it != ImportRemedy.RETRY
                } -> ImportSubmission.Rejected(checkNotNull(existing.lastErrorCode))

                // Failed, or its receipt was deleted: start again with the newly submitted link.
                jobs.requeueResubmitted(
                    existing.id,
                    identity.canonicalUrl,
                    identity.urlFingerprint,
                    now,
                ) ==
                    1 ->
                    ImportSubmission.Queued(existing.id)

                else -> ImportSubmission.AlreadyPending(existing.id)
            }
        }
        if (submission is ImportSubmission.Queued) {
            scheduler.enqueue(submission.jobId, userInitiated = true)
        }
        return submission
    }

    /**
     * `retry_import`: a failed job starts again with the full schedule, asked for now (a receipt
     * deleted before is imported again). False unless the job's [remedyOf] is Retry: it is not
     * failed, or the page would be read the same way ([ImportStartup] retries some of those once
     * after an app update).
     */
    suspend fun retry(jobId: String): Boolean {
        val requeued = coordinator.write {
            val job = jobs.get(jobId)
            // requeueFailed checks the status again in its WHERE, against a concurrent change.
            job != null && remedyOf(job.status, job.lastErrorCode) == ImportRemedy.RETRY &&
                jobs.requeueFailed(jobId, clock.millis(), byUser = true) == 1
        }
        if (requeued) scheduler.enqueue(jobId, userInitiated = true)
        return requeued
    }

    /**
     * Removes a failed job and the link it stored. False when it is not failed: a pending job is
     * still importing, and a completed one belongs to its receipt.
     */
    suspend fun dismiss(jobId: String): Boolean =
        coordinator.write { jobs.deleteFailed(jobId) == 1 }

    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_FAILED = "failed"
        const val OUTCOME_RECEIPT_DELETED = "receipt_deleted"

        /**
         * What the user can do about a job with [status] and its last [errorCode]: the one rule
         * for the imports list, Retry and a resubmitted link. Null when it has not failed. The
         * rule is the engine's ([remedyFor]: a code this version does not know is retried as an
         * internal error; the retry after an app update is the one [ImportStartup] makes).
         */
        fun remedyOf(status: String, errorCode: String?): ImportRemedy? =
            if (status != STATUS_FAILED) {
                null
            } else {
                when (remedyFor(errorCode)) {
                    Remedy.RETRY -> ImportRemedy.RETRY
                    Remedy.AFTER_UPDATE -> ImportRemedy.AFTER_UPDATE
                    Remedy.SCAN_RIGHT_LINK -> ImportRemedy.SCAN_RIGHT_LINK
                }
            }
    }
}
