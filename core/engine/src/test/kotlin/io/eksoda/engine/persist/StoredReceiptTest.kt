package io.eksoda.engine.persist

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import io.eksoda.engine.canonical.IssueTime
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** What the receipt screen lists: the stored warnings, then the damage notice when [damaged]. */
internal val DAMAGE = StoredWarning("<damaged>", lineNumber = null)

internal fun StoredReceipt.reported(): List<StoredWarning> =
    warnings + listOfNotNull(DAMAGE.takeIf { damaged })

internal fun stored(source: String, warnings: String = "[]", day: String = "2026-11-21") =
    StoredReceipt(source, warnings, day)

/**
 * The stored-data contract of the receipt detail, its `source_data`: old, foreign or damaged
 * data never stops the receipt from opening. What can be read shows; what cannot is left out,
 * and the receipt is [StoredReceipt.damaged]. One condition per case.
 */
class StoredReceiptTest {
    /** Nothing from the source shows, and the damage is reported once. */
    private fun assertNothingRead(data: StoredReceipt) {
        assertThat(data.payments).isEqualTo(emptyList())
        assertThat(data.vatBreakdown).isEqualTo(emptyList())
        assertThat(data.issueTime).isEqualTo(IssueTime.EXACT)
        assertThat(data.reported()).containsExactly(DAMAGE)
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
            assertThat(data.vatBreakdown.single().net).isEqualTo(BigDecimal("4.42"))
            assertThat(data.reported()).containsExactly(DAMAGE)
        }
        val badVat = stored("""{"payments":[$payment],"vat_breakdown":7}""")
        assertThat(badVat.payments.single().amount).isEqualTo(BigDecimal("5.00"))
        assertThat(badVat.vatBreakdown).isEqualTo(emptyList())
        assertThat(badVat.reported()).containsExactly(DAMAGE)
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
            assertThat(data.payments.map { it.amount }, name = entry)
                .containsExactly(BigDecimal("1.00"))
            assertThat(data.reported(), name = entry).containsExactly(DAMAGE)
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
            // A flag is a JSON boolean: the text "true" is the wrong type, not an estimate.
            """{"amount":"5.00","derived":"true"}""",
        )
        for (entry in cases) {
            val payment = stored("""{"payments":[$entry]}""").let { data ->
                assertThat(data.reported(), name = entry).containsExactly(DAMAGE)
                data.payments.single()
            }
            assertThat(payment.amount, name = entry).isEqualTo(BigDecimal("5.00"))
            assertThat(payment.method, name = entry).isNull()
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
            assertThat(data.reported(), name = entry).containsExactly(DAMAGE)
        }
        val noRate = stored("""{"vat_breakdown":[{"rate":null,"net":"1.00","vat":"0"}]}""")
        assertThat(noRate.vatBreakdown.single().rate).isNull()
        assertThat(noRate.reported()).isEqualTo(emptyList())
        for (rate in listOf("\"twenty\"", "24", "{\"value\":24}")) {
            val data = stored("""{"vat_breakdown":[{"rate":$rate,"net":"1.00","vat":"0.24"}]}""")
            val line = data.vatBreakdown.single()
            assertThat(line.rate, name = rate).isNull()
            assertThat(line.net).isEqualTo(BigDecimal("1.00"))
            assertThat(line.vat).isEqualTo(BigDecimal("0.24"))
            assertThat(data.reported(), name = rate).containsExactly(DAMAGE)
        }
    }

    @Test
    fun `a coverage of the wrong type is damage, an unknown issue time is not`() {
        for (source in listOf("""{"coverage":"date_only"}""", """{"coverage":[]}""")) {
            val data = stored(source)
            assertThat(data.issueTime, name = source).isEqualTo(IssueTime.EXACT)
            assertThat(data.hasLineItems).isEqualTo(true)
            assertThat(data.reported()).containsExactly(DAMAGE)
        }
        // The text "false" is not the JSON boolean false: it is the wrong type too.
        for (lines in listOf("\"no\"", "\"false\"", "0")) {
            val garbledLines =
                stored("""{"coverage":{"issue_time":"date_only","line_items":$lines}}""")
            // What could be read still shows.
            assertThat(garbledLines.issueTime, name = lines).isEqualTo(IssueTime.DATE_ONLY)
            assertThat(garbledLines.hasLineItems, name = lines).isEqualTo(true)
            assertThat(garbledLines.reported(), name = lines).containsExactly(DAMAGE)
        }
        // A newer version's issue time, and an explicit null, read as an exact time.
        for (time in listOf("\"to_the_second\"", "null")) {
            val data = stored("""{"coverage":{"issue_time":$time,"line_items":false}}""")
            assertThat(data.issueTime, name = time).isEqualTo(IssueTime.EXACT)
            assertThat(data.hasLineItems).isFalse()
            assertThat(data.reported()).isEqualTo(emptyList())
        }
        // An issue time that is not a string is the wrong type, not a newer version's code.
        for (time in listOf("123", "true", "[\"date_only\"]")) {
            val data = stored("""{"coverage":{"issue_time":$time,"line_items":false}}""")
            assertThat(data.issueTime, name = time).isEqualTo(IssueTime.EXACT)
            assertThat(data.hasLineItems).isFalse()
            assertThat(data.reported(), name = time).containsExactly(DAMAGE)
        }
        val approximate = stored("""{"coverage":{"issue_time":"approximate"}}""")
        assertThat(approximate.issueTime).isEqualTo(IssueTime.APPROXIMATE)
    }

    @Test
    fun `damage is reported once, however many parts are unreadable`() {
        val data = stored(
            """{"payments":[{"method":"card"}],"vat_breakdown":"x","coverage":1}""",
            warnings = "{",
            day = "",
        )
        assertThat(data.reported()).containsExactly(DAMAGE)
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
        assertThat(data.payments.map { it.amount.toPlainString() })
            .containsExactly("12.345", "0.10", "-4.50")
        assertThat(data.payments.map { it.method }).containsExactly("card", "cash", "card")
        val vat = data.vatBreakdown.single()
        assertThat(vat.net.toPlainString()).isEqualTo("100.005")
        assertThat(vat.vat.toPlainString()).isEqualTo("13.0007")
        assertThat(vat.rate?.toPlainString()).isEqualTo("13.00")
        assertThat(data.reported()).isEqualTo(emptyList())
    }

    @Test
    fun `an empty receipt has nothing to show and nothing wrong`() {
        val data = stored("""{"payments":[],"vat_breakdown":[],"coverage":{"line_items":false}}""")
        assertThat(data.payments).isEqualTo(emptyList())
        assertThat(data.vatBreakdown).isEqualTo(emptyList())
        assertThat(data.hasLineItems).isFalse()
        assertThat(data.reported()).isEqualTo(emptyList())
        assertThat(data.hasWarnings).isFalse()
    }
}
