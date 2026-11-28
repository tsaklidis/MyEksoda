package io.eksoda.core.data.repository

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import io.eksoda.core.model.IssueTime
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.model.ReceiptWarning
import io.eksoda.core.model.ReceiptWarning.Companion.STORED_DATA_UNREADABLE
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The stored-data contract of the receipt detail: an old, foreign or damaged `source_data` or
 * `validation_warnings` never stops the receipt from opening. What can be read shows; what
 * cannot is left out, and [STORED_DATA_UNREADABLE] says so. One condition per case.
 */
class StoredReceiptDataTest {
    private fun stored(source: String, warnings: String = "[]", day: String = "2026-11-21") =
        StoredReceiptData(source, warnings, day, currency = "EUR")

    private val damage = ReceiptWarning(STORED_DATA_UNREADABLE, lineNumber = null)

    /** Nothing from the source shows, and the damage is reported once. */
    private fun assertNothingRead(data: StoredReceiptData) {
        assertThat(data.payments).isEqualTo(emptyList())
        assertThat(data.vatBreakdown).isEqualTo(emptyList())
        assertThat(data.issueTime).isEqualTo(IssueTime.EXACT)
        assertThat(data.warnings).containsExactly(damage)
    }

    @Test
    fun `a day that is not a date is damage, and the receipt shows the day of its time`() {
        for (day in listOf("", "2026-13-01", "2026-02-30", "2026-1-05", "21/11/2026", "x")) {
            assertThat(stored("{}", day = day).warnings, name = day).containsExactly(damage)
            assertThat(storedLocalDate(day), name = day).isNull()
        }
        assertThat(stored("{}", day = "2024-02-29").warnings).isEqualTo(emptyList())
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
    fun `data that is not JSON, or not an object, shows nothing and says so`() {
        for (source in listOf("", "{", "not json", "[]", "\"text\"", "42", "null")) {
            assertNothingRead(stored(source))
        }
    }

    @Test
    fun `a section of the wrong type is left out, the others still show`() {
        val payment = """{"amount":"5.00","method":"card"}"""
        val cases = listOf(
            """{"payments":{"amount":"5.00"},"vat_breakdown":[{"net":"4.42","vat":"0.58"}]}""",
            """{"payments":"card","vat_breakdown":[{"net":"4.42","vat":"0.58"}]}""",
        )
        for (source in cases) {
            val data = stored(source)
            assertThat(data.payments, name = source).isEqualTo(emptyList())
            assertThat(data.vatBreakdown.single().net.amount).isEqualTo(BigDecimal("4.42"))
            assertThat(data.warnings).containsExactly(damage)
        }
        val badVat = stored("""{"payments":[$payment],"vat_breakdown":7}""")
        assertThat(badVat.payments.single().amount.amount).isEqualTo(BigDecimal("5.00"))
        assertThat(badVat.vatBreakdown).isEqualTo(emptyList())
        assertThat(badVat.warnings).containsExactly(damage)
    }

    @Test
    fun `an unreadable entry is left out, its neighbors kept`() {
        val bad = listOf(
            """"card"""",
            """{"amount":"","method":"card"}""",
            """{"amount":"five","method":"card"}""",
            """{"amount":{"value":"5"},"method":"card"}""",
            // The writer stores amounts as strings, with their printed scale.
            """{"amount":5,"method":"card"}""",
            """{"amount":true,"method":"card"}""",
            """{"method":"card"}""",
        )
        for (entry in bad) {
            val data = stored("""{"payments":[{"amount":"1.00","method":"cash"},$entry]}""")
            assertThat(data.payments.map { it.amount.amount }, name = entry)
                .containsExactly(BigDecimal("1.00"))
            assertThat(data.warnings, name = entry).containsExactly(damage)
        }
    }

    @Test
    fun `a payment's unreadable optional field keeps its default, the payment still shows`() {
        val cases = listOf(
            """{"amount":"5.00","method":{"code":"card"}}""",
            """{"amount":"5.00","method":123}""",
            """{"amount":"5.00","method_label":["VISA"]}""",
            """{"amount":"5.00","method_label":true}""",
            """{"amount":"5.00","derived":"yes"}""",
        )
        for (entry in cases) {
            val payment = stored("""{"payments":[$entry]}""").let { data ->
                assertThat(data.warnings, name = entry).containsExactly(damage)
                data.payments.single()
            }
            assertThat(payment.amount.amount, name = entry).isEqualTo(BigDecimal("5.00"))
            assertThat(payment.method, name = entry).isEqualTo(PaymentMethod.fromCode(null))
            assertThat(payment.label, name = entry).isNull()
            assertThat(payment.estimated, name = entry).isFalse()
        }
    }

    @Test
    fun `a VAT line needs its net and VAT, a garbled rate is dropped but the line kept`() {
        val bad = listOf(
            """{"rate":"24","vat":"0.24"}""",
            """{"rate":"24","net":"1.00"}""",
            """{"rate":"24","net":"1,00","vat":"0.24"}""",
            """{"rate":"24","net":1,"vat":"0.24"}""",
        )
        for (entry in bad) {
            val data = stored("""{"vat_breakdown":[$entry]}""")
            assertThat(data.vatBreakdown, name = entry).isEqualTo(emptyList())
            assertThat(data.warnings, name = entry).containsExactly(damage)
        }
        val noRate = stored("""{"vat_breakdown":[{"rate":null,"net":"1.00","vat":"0"}]}""")
        assertThat(noRate.vatBreakdown.single().rate).isNull()
        assertThat(noRate.warnings).isEqualTo(emptyList())
        for (rate in listOf("\"twenty\"", "24", "{\"value\":24}")) {
            val data = stored("""{"vat_breakdown":[{"rate":$rate,"net":"1.00","vat":"0.24"}]}""")
            val line = data.vatBreakdown.single()
            assertThat(line.rate, name = rate).isNull()
            assertThat(line.net.amount).isEqualTo(BigDecimal("1.00"))
            assertThat(line.vat.amount).isEqualTo(BigDecimal("0.24"))
            assertThat(data.warnings, name = rate).containsExactly(damage)
        }
    }

    @Test
    fun `a coverage of the wrong type is damage, an unknown issue time is not`() {
        for (source in listOf("""{"coverage":"date_only"}""", """{"coverage":[]}""")) {
            val data = stored(source)
            assertThat(data.issueTime, name = source).isEqualTo(IssueTime.EXACT)
            assertThat(data.hasLineItems).isEqualTo(true)
            assertThat(data.warnings).containsExactly(damage)
        }
        val garbledLines = stored("""{"coverage":{"issue_time":"date_only","line_items":"no"}}""")
        // What could be read still shows.
        assertThat(garbledLines.issueTime).isEqualTo(IssueTime.DATE_ONLY)
        assertThat(garbledLines.hasLineItems).isEqualTo(true)
        assertThat(garbledLines.warnings).containsExactly(damage)
        // A newer version's issue time, and an explicit null, read as an exact time.
        for (time in listOf("\"to_the_second\"", "null")) {
            val data = stored("""{"coverage":{"issue_time":$time,"line_items":false}}""")
            assertThat(data.issueTime, name = time).isEqualTo(IssueTime.EXACT)
            assertThat(data.hasLineItems).isFalse()
            assertThat(data.warnings).isEqualTo(emptyList())
        }
        // An issue time that is not a string is the wrong type, not a newer version's code.
        for (time in listOf("123", "true", "[\"date_only\"]")) {
            val data = stored("""{"coverage":{"issue_time":$time,"line_items":false}}""")
            assertThat(data.issueTime, name = time).isEqualTo(IssueTime.EXACT)
            assertThat(data.hasLineItems).isFalse()
            assertThat(data.warnings, name = time).containsExactly(damage)
        }
    }

    @Test
    fun `unreadable warnings are left out and reported, after the readable ones`() {
        val cases = listOf("not json", "{}", "\"total_mismatch\"")
        for (warnings in cases) {
            assertThat(stored("{}", warnings).warnings, name = warnings).containsExactly(damage)
        }
        val mixed = stored(
            "{}",
            """[{"code":"total_mismatch"},{"line_number":2},{"code":7},""" +
                """{"code":"x","line_number":"two"},7]""",
        )
        assertThat(mixed.warnings).containsExactly(ReceiptWarning("total_mismatch", null), damage)
    }

    @Test
    fun `damage is reported once, however many parts are unreadable`() {
        val data = stored(
            """{"payments":[{"method":"card"}],"vat_breakdown":"x","coverage":1}""",
            warnings = "{",
        )
        assertThat(data.warnings).containsExactly(damage)
    }

    @Test
    fun `amounts are kept exactly as stored, with their scale`() {
        val data = stored(
            """
            {"payments":[{"amount":"12.345","method":"card"},{"amount":"0.10","method":"cash"},
                         {"amount":"-4.50","method":"card"}],
             "vat_breakdown":[{"rate":"13.00","net":"100.005","vat":"13.0007"}]}
            """.trimIndent(),
        )
        // No rounding here: the screen formats money; a credit note's payment stays negative.
        assertThat(data.payments.map { it.amount.amount.toPlainString() })
            .containsExactly("12.345", "0.10", "-4.50")
        val vat = data.vatBreakdown.single()
        assertThat(vat.net.amount.toPlainString()).isEqualTo("100.005")
        assertThat(vat.vat.amount.toPlainString()).isEqualTo("13.0007")
        assertThat(vat.rate?.toPlainString()).isEqualTo("13.00")
        assertThat(data.warnings).isEqualTo(emptyList())
    }

    @Test
    fun `an empty receipt has nothing to show and nothing wrong`() {
        val data = stored("""{"payments":[],"vat_breakdown":[],"coverage":{"line_items":false}}""")
        assertThat(data.payments).isEqualTo(emptyList())
        assertThat(data.vatBreakdown).isEqualTo(emptyList())
        assertThat(data.hasLineItems).isFalse()
        assertThat(data.warnings).isEqualTo(emptyList())
    }
}
