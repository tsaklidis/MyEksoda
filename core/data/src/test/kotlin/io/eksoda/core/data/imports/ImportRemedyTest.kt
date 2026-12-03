package io.eksoda.core.data.imports

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.eksoda.core.data.imports.ImportService.Companion.remedyOf
import io.eksoda.core.model.ImportRemedy
import io.eksoda.engine.ErrorCode
import io.eksoda.engine.Remedy
import org.junit.Test

/**
 * The one rule for the imports list, Retry and a resubmitted link: the engine's
 * ([ErrorCode.remedy], tested there per code), for failed jobs only.
 */
class ImportRemedyTest {
    private fun failed(code: String?) = remedyOf(ImportService.STATUS_FAILED, code)

    @Test
    fun `a failed job has the engine's remedy for its code`() {
        for (code in ErrorCode.entries) {
            val expected = when (code.remedy) {
                Remedy.RETRY -> ImportRemedy.RETRY
                Remedy.AFTER_UPDATE -> ImportRemedy.AFTER_UPDATE
                Remedy.SCAN_RIGHT_LINK -> ImportRemedy.SCAN_RIGHT_LINK
            }
            assertThat(failed(code.code), name = code.code).isEqualTo(expected)
        }
        // The provider's answer, not the user's link: Retry, never "scan the right link".
        assertThat(failed("unexpected_content_type")).isEqualTo(ImportRemedy.RETRY)
        assertThat(failed("provider_refused")).isEqualTo(ImportRemedy.RETRY)
        assertThat(failed("not_a_purchase")).isEqualTo(ImportRemedy.SCAN_RIGHT_LINK)
        assertThat(failed("provider_format_changed")).isEqualTo(ImportRemedy.AFTER_UPDATE)
    }

    @Test
    fun `an unknown code is retried as an internal error, and only a failed job has a remedy`() {
        assertThat(failed("a_newer_code")).isEqualTo(ImportRemedy.RETRY)
        assertThat(failed(null)).isEqualTo(ImportRemedy.RETRY)
        assertThat(remedyOf(ImportService.STATUS_PENDING, "provider_unreachable")).isNull()
        assertThat(remedyOf(ImportService.STATUS_COMPLETED, null)).isNull()
    }
}
