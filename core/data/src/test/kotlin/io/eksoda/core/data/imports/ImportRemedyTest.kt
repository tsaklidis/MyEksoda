package io.eksoda.core.data.imports

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.eksoda.core.data.imports.ImportService.Companion.remedyOf
import io.eksoda.core.model.ImportRemedy
import io.eksoda.engine.ErrorCode
import org.junit.Test

/** The one rule for the imports list, Retry and a resubmitted link. */
class ImportRemedyTest {
    private fun failed(code: String?) = remedyOf(ImportService.STATUS_FAILED, code)

    @Test
    fun `each error code has its remedy`() {
        val expected = mapOf(
            ErrorCode.PROVIDER_UNREACHABLE to ImportRemedy.RETRY,
            ErrorCode.PROVIDER_TIMEOUT to ImportRemedy.RETRY,
            ErrorCode.PROVIDER_ERROR to ImportRemedy.RETRY,
            ErrorCode.RECEIPT_NOT_FOUND to ImportRemedy.RETRY,
            ErrorCode.INTERNAL_ERROR to ImportRemedy.RETRY,
            ErrorCode.PROVIDER_FORMAT_CHANGED to ImportRemedy.AFTER_UPDATE,
            ErrorCode.INCONSISTENT_SOURCE to ImportRemedy.AFTER_UPDATE,
            ErrorCode.NOT_A_PURCHASE to ImportRemedy.SCAN_RIGHT_LINK,
            ErrorCode.UNEXPECTED_CONTENT_TYPE to ImportRemedy.SCAN_RIGHT_LINK,
            ErrorCode.RESPONSE_TOO_LARGE to ImportRemedy.SCAN_RIGHT_LINK,
            ErrorCode.BLOCKED_DESTINATION to ImportRemedy.SCAN_RIGHT_LINK,
        )
        for ((code, remedy) in expected) {
            assertThat(failed(code.code), name = code.code).isEqualTo(remedy)
        }
    }

    @Test
    fun `an unknown code is retried as an internal error, and only a failed job has a remedy`() {
        assertThat(failed("a_newer_code")).isEqualTo(ImportRemedy.RETRY)
        assertThat(failed(null)).isEqualTo(ImportRemedy.RETRY)
        assertThat(remedyOf(ImportService.STATUS_PENDING, "provider_unreachable")).isNull()
        assertThat(remedyOf(ImportService.STATUS_COMPLETED, null)).isNull()
    }
}
