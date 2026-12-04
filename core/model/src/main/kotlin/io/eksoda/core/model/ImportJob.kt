package io.eksoda.core.model

import java.time.Instant

public data class ImportJob(
    val id: String,
    val status: ImportStatus,
    val outcome: ImportOutcome?,
    val providerCode: String,
    /** Host of the receipt page. The receipt URL itself is a credential and never shown. */
    val sourceHost: String,
    val createdAt: Instant,
    val finishedAt: Instant?,
    val receiptId: String?,
    /** The engine's error code, mapped to a local string in the UI. */
    val errorCode: String?,
    /** When a retrying job tries again; null when it is not waiting. */
    val nextAttemptAt: Instant?,
    /** The receipt's merchant and total, once imported. */
    val merchantName: String?,
    val total: Money?,
    /** What the user can do about a failed job; null for one that has not failed. */
    val remedy: ImportRemedy? = null,
) {
    /**
     * Pending after an attempt that failed with an error it retries by itself ([errorCode]: a
     * receipt not published yet, a site that was down): it waits for [nextAttemptAt], and the
     * user may have it try now.
     */
    val waiting: Boolean get() = status == ImportStatus.PENDING && errorCode != null
}

/**
 * The imports still pending: [importing] have not failed yet (running, or waiting for a
 * connection), [waiting] wait for their next attempt after an error ([ImportJob.waiting]).
 */
public data class ImportCounts(val importing: Int = 0, val waiting: Int = 0)

/** What can be done about a failed import, by its error. */
public enum class ImportRemedy {
    /**
     * Asking again may work (network, provider, not published yet, internal, the provider
     * answering with no receipt page): Retry.
     */
    RETRY,

    /** A page Eksoda cannot read yet: it is retried by itself after an app update. */
    AFTER_UPDATE,

    /** The linked document will never import (a delivery note): scan the receipt's own link. */
    SCAN_RIGHT_LINK,
}

public enum class ImportStatus(public val code: String) {
    PENDING("pending"),
    COMPLETED("completed"),
    FAILED("failed"),
}

public enum class ImportOutcome(public val code: String) {
    CREATED("created"),
    DUPLICATE("duplicate"),
    RECEIPT_DELETED("receipt_deleted"),
}

/** The result of submitting a receipt link. */
public sealed interface ImportSubmission {
    /** A new job, or a failed or deleted import started again. [offline]: it imports when online. */
    public data class Queued(val jobId: String, val offline: Boolean = false) : ImportSubmission

    /** The receipt is already stored. */
    public data class AlreadyImported(val receiptId: String) : ImportSubmission

    /** The link is already waiting to be imported. */
    public data class AlreadyPending(val jobId: String) : ImportSubmission

    /**
     * Not a receipt link Eksoda can read; [code] is the engine's error code (invalid_url, …).
     * Also a link whose import already failed with an error asking again cannot change
     * (not_a_purchase, provider_format_changed, …): nothing is fetched again.
     */
    public data class Rejected(val code: String) : ImportSubmission
}
