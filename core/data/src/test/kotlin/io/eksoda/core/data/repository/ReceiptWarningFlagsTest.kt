package io.eksoda.core.data.repository

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test

/**
 * `receipt.has_warnings` is whether the receipt screen shows a warning ([StoredReceiptData]).
 * Where it is written (import, sync, restore, migration) is tested with each writer.
 */
class ReceiptWarningFlagsTest {
    private fun flag(source: String = "{}", warnings: String = "[]", day: String = "2026-11-21") =
        ReceiptWarningFlags.of(source, warnings, day)

    @Test
    fun `a readable receipt without stored warnings has none`() {
        assertThat(flag()).isFalse()
    }

    @Test
    fun `a stored warning is a warning`() {
        assertThat(flag(warnings = """[{"code":"total_mismatch"}]""")).isTrue()
    }

    @Test
    fun `damage anywhere is a warning`() {
        // The JSON beside the columns, inside valid JSON too, the warnings, the day.
        assertThat(flag(source = "{")).isTrue()
        assertThat(flag(source = """{"payments":[{"method":"card"}]}""")).isTrue()
        assertThat(flag(warnings = "{")).isTrue()
        assertThat(flag(day = "2026-13-01")).isTrue()
    }
}
