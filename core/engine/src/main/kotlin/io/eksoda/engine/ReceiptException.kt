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
    RECEIPT_NOT_FOUND("receipt_not_found", RetryPolicy.NOT_FOUND),
    BLOCKED_DESTINATION("blocked_destination", RetryPolicy.NONE),
    RESPONSE_TOO_LARGE("response_too_large", RetryPolicy.NONE),
    UNEXPECTED_CONTENT_TYPE("unexpected_content_type", RetryPolicy.NONE),
    PROVIDER_FORMAT_CHANGED("provider_format_changed", RetryPolicy.NONE, retriedAfterUpdate = true),
    INCONSISTENT_SOURCE("inconsistent_source", RetryPolicy.NONE, retriedAfterUpdate = true),
    NOT_A_PURCHASE("not_a_purchase", RetryPolicy.NONE),
    INTERNAL_ERROR("internal_error", RetryPolicy.INTERNAL, retriedAfterUpdate = true),
    ;

    override fun toString(): String = code

    public companion object {
        /** The code stored as [code], or null for one this version does not know. */
        public fun of(code: String?): ErrorCode? = entries.firstOrNull { it.code == code }
    }
}

public enum class RetryPolicy(public val code: String, public val userMayRetry: Boolean) {
    /** Network or provider trouble: retried. */
    TRANSIENT("transient", userMayRetry = true),

    /** Retried too: a receipt can appear at the provider after a delay. */
    NOT_FOUND("not_found", userMayRetry = true),

    /** Retried once after an app update; the user may try again. */
    INTERNAL("internal", userMayRetry = true),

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
