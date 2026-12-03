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
        BlockedDestination() to RetryPolicy.NONE,
        ResponseTooLarge() to RetryPolicy.NONE,
        UnexpectedContentType() to RetryPolicy.NONE,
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
}
