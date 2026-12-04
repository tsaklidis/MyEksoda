package io.eksoda.engine

// Receipt import errors.
//
// Every error has a stable `code` (shown to users), a `publicMessage` (safe to show), a retry
// policy, and an internal `detail` for logs. Details must never contain full receipt URLs. The
// app maps codes to local strings and never shows `publicMessage`; it is kept for logs.

/**
 * Each code with its retry policy (the worker's schedule and the user's Retry both follow it) and
 * whether a failed job is retried once on the first start of a new app version, which may bring
 * the parser fix ([retriedAfterUpdate]; core:data ImportStartup).
 */
public enum class ErrorCode(
    public val code: String,
    public val retry: RetryPolicy,
    public val retriedAfterUpdate: Boolean = false,
) {
    INVALID_URL("invalid_url", RetryPolicy.NONE),
    UNSUPPORTED_PROVIDER("unsupported_provider", RetryPolicy.NONE),
    UNSUPPORTED_URL_FORMAT("unsupported_url_format", RetryPolicy.NONE),
    PROVIDER_UNREACHABLE("provider_unreachable", RetryPolicy.TRANSIENT),
    PROVIDER_TIMEOUT("provider_timeout", RetryPolicy.TRANSIENT),
    PROVIDER_ERROR("provider_error", RetryPolicy.TRANSIENT),
    PROVIDER_REFUSED("provider_refused", RetryPolicy.ON_REQUEST),
    RECEIPT_NOT_FOUND("receipt_not_found", RetryPolicy.NOT_FOUND),
    BLOCKED_DESTINATION("blocked_destination", RetryPolicy.ON_REQUEST),
    RESPONSE_TOO_LARGE("response_too_large", RetryPolicy.ON_REQUEST),
    UNEXPECTED_CONTENT_TYPE("unexpected_content_type", RetryPolicy.ON_REQUEST),
    PROVIDER_FORMAT_CHANGED("provider_format_changed", RetryPolicy.NONE, retriedAfterUpdate = true),
    INCONSISTENT_SOURCE("inconsistent_source", RetryPolicy.NONE, retriedAfterUpdate = true),
    NOT_A_PURCHASE("not_a_purchase", RetryPolicy.NONE),
    INTERNAL_ERROR("internal_error", RetryPolicy.INTERNAL, retriedAfterUpdate = true),
    ;

    override fun toString(): String = code

    /**
     * What the user can do about an import that failed with this code: Retry when its policy
     * lets the user ask again, else wait for the app update that retries it, else nothing for
     * this link (the document is not a purchase): only the receipt's own link imports.
     */
    public val remedy: Remedy
        get() = when {
            retry.userMayRetry -> Remedy.RETRY
            retriedAfterUpdate -> Remedy.AFTER_UPDATE
            else -> Remedy.SCAN_RIGHT_LINK
        }

    public companion object {
        /** The code stored as [code], or null for one this version does not know. */
        public fun of(code: String?): ErrorCode? = entries.firstOrNull { it.code == code }
    }
}

/** What the user can do about a failed import ([ErrorCode.remedy], [remedyFor]). */
public enum class Remedy {
    /** Asking again may work: the user may retry. */
    RETRY,

    /** A page this version cannot read: it is retried by itself after an app update. */
    AFTER_UPDATE,

    /**
     * The link is read correctly and will never import (a delivery note): asking again, or
     * submitting it again, gives the same answer. Only another link (the receipt's own) helps.
     */
    SCAN_RIGHT_LINK,
}

/**
 * The [Remedy] for a job that failed with [code]. A code this version does not know is an
 * internal error ([userMayRetry]), retried.
 */
public fun remedyFor(code: String?): Remedy = ErrorCode.of(code)?.remedy ?: Remedy.RETRY

public enum class RetryPolicy(public val code: String, public val userMayRetry: Boolean) {
    /** Network or provider trouble: retried. */
    TRANSIENT("transient", userMayRetry = true),

    /** Retried too: a receipt can appear at the provider after a delay. */
    NOT_FOUND("not_found", userMayRetry = true),

    /** Retried once after an app update; the user may try again. */
    INTERNAL("internal", userMayRetry = true),

    /**
     * The provider's host answered with something other than its receipt page: an address
     * Eksoda does not connect to (a filtering DNS resolver, a redirect elsewhere), a refusal
     * (HTTP 401, 403 or 451: a firewall or bot check in front of the site), another kind of
     * response (a maintenance page) or one too large. Not retried by itself, since asking again
     * at once likely gets the same answer, but it may differ later: the user may retry.
     */
    ON_REQUEST("on_request", userMayRetry = true),

    /**
     * Asking again reads the same page the same way: never retried by the user. A format change
     * or an inconsistent page is retried once after an app update, which may bring the fix.
     */
    NONE("none", userMayRetry = false),
    ;

    override fun toString(): String = code
}

/**
 * Whether the user may retry a job that failed with [code]. A code this version does not know
 * (a newer version's, brought back by a restore) is shown as an internal error, and retried as one.
 */
public fun userMayRetry(code: String?): Boolean =
    (ErrorCode.of(code)?.retry ?: RetryPolicy.INTERNAL).userMayRetry

/** `ReceiptError`. Subclasses fix [code] (and with it [retry]) and [publicMessage]. */
public sealed class ReceiptException(
    public val code: ErrorCode,
    public val publicMessage: String,
    public val detail: String,
) : Exception(if (detail.isNotEmpty()) "$code: $detail" else code.toString()) {
    public val retry: RetryPolicy get() = code.retry
}

// --- Submission errors: rejected at once, never retried ---------------------------------------

public class InvalidUrl(detail: String = "") :
    ReceiptException(
        ErrorCode.INVALID_URL,
        "The receipt link is not a valid https URL.",
        detail,
    )

public class UnsupportedProvider(detail: String = "") :
    ReceiptException(
        ErrorCode.UNSUPPORTED_PROVIDER,
        "Receipts from this provider are not supported yet.",
        detail,
    )

public class UnsupportedUrlFormat(detail: String = "") :
    ReceiptException(
        ErrorCode.UNSUPPORTED_URL_FORMAT,
        "This receipt link has an unexpected format.",
        detail,
    )

// --- Fetch and parse errors -------------------------------------------------------------------

public class ProviderUnreachable(detail: String = "") :
    ReceiptException(
        ErrorCode.PROVIDER_UNREACHABLE,
        "The receipt provider could not be reached.",
        detail,
    )

public class ProviderTimeout(detail: String = "") :
    ReceiptException(
        ErrorCode.PROVIDER_TIMEOUT,
        "The receipt provider did not respond in time.",
        detail,
    )

/** `ProviderHttpError`. */
public class ProviderHttpError(detail: String = "") :
    ReceiptException(
        ErrorCode.PROVIDER_ERROR,
        "The receipt provider returned an error.",
        detail,
    )

/**
 * The provider's host refused the request (HTTP 401, 403 or 451): a firewall, a bot check or a
 * block by country in front of the site, not a sign that its page changed. The user may retry.
 */
public class ProviderRefused(detail: String = "") :
    ReceiptException(
        ErrorCode.PROVIDER_REFUSED,
        "The receipt provider refused the request.",
        detail,
    )

public class BlockedDestination(detail: String = "") :
    ReceiptException(
        ErrorCode.BLOCKED_DESTINATION,
        "The receipt address is not allowed.",
        detail,
    )

public class ResponseTooLarge(detail: String = "") :
    ReceiptException(
        ErrorCode.RESPONSE_TOO_LARGE,
        "The receipt page is too large.",
        detail,
    )

public class UnexpectedContentType(detail: String = "") :
    ReceiptException(
        ErrorCode.UNEXPECTED_CONTENT_TYPE,
        "The receipt provider returned an unexpected kind of response.",
        detail,
    )

public class ReceiptNotFound(detail: String = "") :
    ReceiptException(
        ErrorCode.RECEIPT_NOT_FOUND,
        "The receipt is not available from the provider (yet).",
        detail,
    )

/** `FormatChanged`. */
public class FormatChanged(detail: String = "") :
    ReceiptException(
        ErrorCode.PROVIDER_FORMAT_CHANGED,
        "The receipt page format is not recognized.",
        detail,
    )

public class InconsistentSource(detail: String = "") :
    ReceiptException(
        ErrorCode.INCONSISTENT_SOURCE,
        "The receipt page contains inconsistent data.",
        detail,
    )

/**
 * The link is the document it names, but the document records no purchase: a delivery note
 * (myDATA 9.3) only moves goods, at no value; its sale has an invoice or a receipt of its own.
 */
public class NotAPurchase(detail: String = "") :
    ReceiptException(
        ErrorCode.NOT_A_PURCHASE,
        "The document is not a purchase (a delivery note).",
        detail,
    )

public class InternalError(detail: String = "") :
    ReceiptException(
        ErrorCode.INTERNAL_ERROR,
        "An internal error occurred while importing the receipt.",
        detail,
    )
