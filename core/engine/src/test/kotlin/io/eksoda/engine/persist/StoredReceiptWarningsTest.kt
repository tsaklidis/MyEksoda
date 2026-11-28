package io.eksoda.engine.persist

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The stored warnings and day of a receipt, and whether the receipt screen shows any warning:
 * the rule behind `receipt.has_warnings`, the list's mark and its "has warnings" filter.
 */
class StoredReceiptWarningsTest {
    @Test
    fun `unreadable warnings are left out and reported, after the readable ones`() {
        val cases = listOf("not json", "{}", "\"total_mismatch\"")
        for (warnings in cases) {
            assertThat(stored("{}", warnings).reported(), name = warnings).containsExactly(DAMAGE)
        }
        val mixed = stored(
            "{}",
            """[{"code":"total_mismatch"},{"line_number":2},{"code":7},7]""",
        )
        assertThat(mixed.reported())
            .containsExactly(StoredWarning("total_mismatch", null), DAMAGE)
    }

    @Test
    fun `a warning whose line number cannot be read keeps its code, without the line`() {
        // A line number is a JSON number: the text "2" is the wrong type too.
        for (line in listOf("\"two\"", "\"2\"", "2.5", "true", "[2]", "{\"n\":2}")) {
            val data = stored(
                "{}",
                """[{"code":"line_total_mismatch","line_number":$line},""" +
                    """{"code":"x","line_number":3}]""",
            )
            assertThat(data.reported(), name = line).containsExactly(
                StoredWarning("line_total_mismatch", null),
                StoredWarning("x", 3),
                DAMAGE,
            )
        }
    }

    @Test
    fun `a day that is not a date is damage, and the receipt shows the day of its time`() {
        val bad = listOf(
            "", "2026-13-01", "2026-02-30", "2026-1-05", "21/11/2026", "x",
            // Not exactly YYYY-MM-DD, though a lenient reader might take them.
            "+2026-11-21", "2026-11-21 ", " 2026-11-21", "2026-11-21T10:00", "12026-11-21",
        )
        for (day in bad) {
            assertThat(stored("{}", day = day).reported(), name = day).containsExactly(DAMAGE)
            assertThat(storedLocalDate(day), name = day).isNull()
        }
        assertThat(stored("{}", day = "2024-02-29").reported()).isEqualTo(emptyList())
        assertThat(storedLocalDate("2024-02-29")).isEqualTo(LocalDate.of(2024, 2, 29))
        // 2026-11-20 23:30 UTC is already the 21st in Athens.
        val lateEvening = 1_795_217_400_000L
        val athens = ZoneId.of("Europe/Athens")
        assertThat(issuedDateOf("", lateEvening, athens)).isEqualTo(LocalDate.of(2026, 11, 21))
        assertThat(issuedDateOf("", lateEvening, ZoneOffset.UTC))
            .isEqualTo(LocalDate.of(2026, 11, 20))
        // A readable day is kept as stored, even when it is not the time's day in this zone.
        assertThat(issuedDateOf("2026-11-19", lateEvening, athens))
            .isEqualTo(LocalDate.of(2026, 11, 19))
    }

    @Test
    fun `the screen shows a warning for a stored warning or for damage anywhere`() {
        assertThat(stored("{}").hasWarnings).isFalse()
        assertThat(stored("{}", """[{"code":"total_mismatch"}]""").hasWarnings).isTrue()
        // The JSON beside the columns, inside valid JSON too, the warnings, the day.
        assertThat(stored("{").hasWarnings).isTrue()
        assertThat(stored("""{"payments":[{"method":"card"}]}""").hasWarnings).isTrue()
        assertThat(stored("{}", "{").hasWarnings).isTrue()
        assertThat(stored("{}", day = "2026-13-01").hasWarnings).isTrue()
    }
}
