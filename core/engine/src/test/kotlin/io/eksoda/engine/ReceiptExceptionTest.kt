package io.eksoda.engine

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEmpty
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test

class ReceiptExceptionTest {
    private val all: List<Pair<ReceiptException, RetryPolicy>> = listOf(
        InvalidUrl() to RetryPolicy.NONE,
        UnsupportedProvider() to RetryPolicy.NONE,
        UnsupportedUrlFormat() to RetryPolicy.NONE,
        ProviderUnreachable() to RetryPolicy.TRANSIENT,
        ProviderTimeout() to RetryPolicy.TRANSIENT,
        ProviderHttpError() to RetryPolicy.TRANSIENT,
        ProviderRefused() to RetryPolicy.ON_REQUEST,
        BlockedDestination() to RetryPolicy.ON_REQUEST,
        ResponseTooLarge() to RetryPolicy.ON_REQUEST,
        UnexpectedContentType() to RetryPolicy.ON_REQUEST,
        ReceiptNotFound() to RetryPolicy.NOT_FOUND,
        FormatChanged() to RetryPolicy.NONE,
        InconsistentSource() to RetryPolicy.NONE,
        NotAPurchase() to RetryPolicy.NONE,
        InternalError() to RetryPolicy.INTERNAL,
    )

    @Test
    fun `every error has its own code, a retry policy and a public message`() {
        assertThat(all.map { it.first.code }.toSet()).isEqualTo(ErrorCode.entries.toSet())
        all.forEach { (error, retry) ->
            assertThat(error.retry, name = error.code.code).isEqualTo(retry)
            assertThat(error.publicMessage, name = error.code.code).isNotEmpty()
            assertThat(error.message).isEqualTo(error.code.code)
        }
    }

    @Test
    fun `the message carries the detail after the code`() {
        assertThat(ReceiptNotFound("HTTP 404").message).isEqualTo("receipt_not_found: HTTP 404")
        assertThat(ReceiptNotFound("HTTP 404").detail).isEqualTo("HTTP 404")
        assertThat(ErrorCode.PROVIDER_TIMEOUT.toString()).isEqualTo("provider_timeout")
        assertThat(RetryPolicy.NOT_FOUND.toString()).isEqualTo("not_found")
    }

    @Test
    fun `a new version retries what its parser may now read`() {
        assertThat(ErrorCode.entries.filter { it.retriedAfterUpdate }).isEqualTo(
            listOf(
                ErrorCode.PROVIDER_FORMAT_CHANGED,
                ErrorCode.INCONSISTENT_SOURCE,
                ErrorCode.INTERNAL_ERROR,
            ),
        )
    }

    @Test
    fun `the user may retry what asking again can change`() {
        val retryable = all.filter { (error, _) -> userMayRetry(error.code.code) }
            .map { it.first.code }
        assertThat(retryable).isEqualTo(
            listOf(
                ErrorCode.PROVIDER_UNREACHABLE,
                ErrorCode.PROVIDER_TIMEOUT,
                ErrorCode.PROVIDER_ERROR,
                ErrorCode.PROVIDER_REFUSED,
                ErrorCode.BLOCKED_DESTINATION,
                ErrorCode.RESPONSE_TOO_LARGE,
                ErrorCode.UNEXPECTED_CONTENT_TYPE,
                ErrorCode.RECEIPT_NOT_FOUND,
                ErrorCode.INTERNAL_ERROR,
            ),
        )
        // A code this version does not know is shown and retried as an internal error.
        assertThat(ErrorCode.of("a_newer_code")).isNull()
        assertThat(userMayRetry("a_newer_code")).isTrue()
        assertThat(userMayRetry(null)).isTrue()
        assertThat(ErrorCode.of("not_a_purchase")).isEqualTo(ErrorCode.NOT_A_PURCHASE)
    }

    @Test
    fun `each error code has its remedy`() {
        val expected = mapOf(
            ErrorCode.PROVIDER_UNREACHABLE to Remedy.RETRY,
            ErrorCode.PROVIDER_TIMEOUT to Remedy.RETRY,
            ErrorCode.PROVIDER_ERROR to Remedy.RETRY,
            ErrorCode.RECEIPT_NOT_FOUND to Remedy.RETRY,
            ErrorCode.INTERNAL_ERROR to Remedy.RETRY,
            // The provider's answer may differ later: not the user's link.
            ErrorCode.PROVIDER_REFUSED to Remedy.RETRY,
            ErrorCode.BLOCKED_DESTINATION to Remedy.RETRY,
            ErrorCode.RESPONSE_TOO_LARGE to Remedy.RETRY,
            ErrorCode.UNEXPECTED_CONTENT_TYPE to Remedy.RETRY,
            ErrorCode.PROVIDER_FORMAT_CHANGED to Remedy.AFTER_UPDATE,
            ErrorCode.INCONSISTENT_SOURCE to Remedy.AFTER_UPDATE,
            ErrorCode.NOT_A_PURCHASE to Remedy.SCAN_RIGHT_LINK,
            // Refused before anything is stored; a job never fails with these.
            ErrorCode.INVALID_URL to Remedy.SCAN_RIGHT_LINK,
            ErrorCode.UNSUPPORTED_PROVIDER to Remedy.SCAN_RIGHT_LINK,
            ErrorCode.UNSUPPORTED_URL_FORMAT to Remedy.SCAN_RIGHT_LINK,
        )
        assertThat(expected.keys).isEqualTo(ErrorCode.entries.toSet())
        for ((code, remedy) in expected) {
            assertThat(code.remedy, name = code.code).isEqualTo(remedy)
            assertThat(remedyFor(code.code), name = code.code).isEqualTo(remedy)
            assertThat(remedy == Remedy.RETRY, name = code.code).isEqualTo(userMayRetry(code.code))
        }
        assertThat(remedyFor("a_newer_code")).isEqualTo(Remedy.RETRY)
        assertThat(remedyFor(null)).isEqualTo(Remedy.RETRY)
    }
}
