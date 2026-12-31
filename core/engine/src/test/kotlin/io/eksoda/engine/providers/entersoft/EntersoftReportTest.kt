package io.eksoda.engine.providers.entersoft

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.NotAPurchase
import io.eksoda.engine.TestData
import io.eksoda.engine.canonical.CanonicalReceipt
import io.eksoda.engine.canonical.IssueTime
import io.eksoda.engine.mydata.PaymentMethod
import io.eksoda.engine.providers.REGISTRY
import io.eksoda.engine.providers.textOf
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

/** Receipt documents drawn as a report (2026-12-30): an A4 page and a receipt roll. */
class EntersoftReportTest {
    private val directory = TestData.fixtures.resolve("entersoft")
    private val pharmacy = directory.resolve("pharmacy_report_2_lines.html").readText()
    private val roll = directory.resolve("intersport_report_2_lines.html").readText()
    private val link = "https://e-invoicing.gr/edocuments/ViewInvoice/-1/" +
        "00000000-0000-4000-8000-000000000000_x000x00"

    private fun parse(page: String): CanonicalReceipt =
        REGISTRY.resolveUrl(link).let { (provider, identity) -> provider.parseHtml(page, identity) }

    /** [page] with the first cell whose text is [from] set to [to]. */
    private fun replaced(page: String, from: String, to: String): String {
        val document = Jsoup.parse(page)
        document.select("td").first { textOf(it) == from && it.select("td").size == 1 }.text(to)
        return document.outerHtml()
    }

    @Test
    fun `an A4 report page is read`() {
        val receipt = parse(pharmacy)
        assertThat(receipt.issuer.vatNumber).isEqualTo("801622292")
        assertThat(receipt.totals.gross).isEqualTo(BigDecimal("15.70"))
        assertThat(
            receipt.lines.map {
                it.gross
            },
        ).isEqualTo(listOf(BigDecimal("0.00"), BigDecimal("15.70")))
        assertThat(receipt.lines[1].discount).isEqualTo(BigDecimal("14.13"))
        assertThat(receipt.document.typeCode).isEqualTo("11.1")
        // Only the transmission time is printed, on the same day.
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.APPROXIMATE)
        // The rates with nothing on them are left out.
        assertThat(receipt.vatBreakdown.size).isEqualTo(1)
        assertThat(receipt.payments.single().method).isEqualTo(PaymentMethod.CASH)
    }

    @Test
    fun `a receipt roll is read`() {
        val receipt = parse(roll)
        assertThat(receipt.issuer.vatNumber).isEqualTo("099757685")
        assertThat(receipt.totals.gross).isEqualTo(BigDecimal("19.98"))
        assertThat(receipt.totals.net).isEqualTo(BigDecimal("16.12"))
        assertThat(receipt.lines.map { it.merchantProductCode })
            .isEqualTo(listOf("2210044029001", "2210044029003"))
        assertThat(receipt.lines.first().description).isEqualTo("3P TENNIS ΛΕΥΚΟ-35-38")
        assertThat(receipt.document.series).isEqualTo("ΛΝ-ΚΖ01")
        assertThat(receipt.document.number).isEqualTo("00288975")
        assertThat(receipt.document.issuedAt.toLocalTime()).isEqualTo(LocalTime.of(17, 19, 11))
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.EXACT)
        assertThat(receipt.vatBreakdown.single().rate).isEqualTo(BigDecimal("24.00"))
        assertThat(receipt.identity.mark).isEqualTo("400016449456886")
    }

    @Test
    fun `report numbers take a decimal comma or point`() {
        val cases = mapOf(
            "9.99" to "9.99",
            "19,98" to "19.98",
            "1,00000" to "1.00000",
            "15,70EUR" to "15.70",
            "3.86 €" to "3.86",
            "24 %" to "24",
            "1.234,56" to "1234.56",
            "1,234.56" to "1234.56",
            "1.234.567" to "1234567",
            "-2,50" to "-2.50",
        )
        for ((text, expected) in cases) {
            assertThat(reportNumber(text, "test"), name = text).isEqualTo(BigDecimal(expected))
        }
        assertThat(reportNumber("", "test")).isNull()
        assertThat(reportNumber(null, "test")).isNull()
        assertFailure { reportNumber("abc", "test") }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `totals that do not add up are refused`() {
        assertFailure {
            parse(replaced(roll, "19.98 €", "29.98 €"))
        }.isInstanceOf<InconsistentSource>()
        assertFailure {
            parse(replaced(roll, "16.12 €", "17.12 €"))
        }.isInstanceOf<InconsistentSource>()
        assertFailure {
            parse(replaced(pharmacy, "3,03EUR", "4,03EUR"))
        }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `a delivery note is refused`() {
        assertFailure { parse(replaced(roll, "ΑΠΟΔΕΙΞΗ ΛΙΑΝΙΚΗΣ ΠΩΛΗΣΗΣ", "Δελτίο Αποστολής")) }
            .isInstanceOf<NotAPurchase>()
    }

    @Test
    fun `a page without a document type or a nine-digit VAT is a format change`() {
        assertFailure { parse(replaced(roll, "ΑΠΟΔΕΙΞΗ ΛΙΑΝΙΚΗΣ ΠΩΛΗΣΗΣ", "ΚΑΤΙ ΑΛΛΟ")) }
            .isInstanceOf<FormatChanged>()
        assertFailure {
            parse(replaced(roll, "099757685", "0997576"))
        }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `the issuer VAT is the first nine digits of its value`() {
        for (printed in listOf("099757685 ΤΗΛ 2102806060", "EL 099 757 685")) {
            val receipt = parse(replaced(roll, "099757685", printed))
            assertThat(receipt.issuer.vatNumber, name = printed).isEqualTo("099757685")
        }
    }

    @Test
    fun `a VAT category column that holds no rate gives no rate`() {
        val receipt = parse(replaced(roll, "24.00", "1"))
        assertThat(receipt.vatBreakdown.single().rate).isNull()
        assertThat(receipt.vatBreakdown.single().net).isEqualTo(BigDecimal("16.12"))
    }

    @Test
    fun `without a printed time or a same-day transmission the receipt has its date only`() {
        val receipt = parse(replaced(pharmacy, "2026-12-21 10:07:26", "2026-12-22 10:07:26"))
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.DATE_ONLY)
        assertThat(receipt.document.issuedAt.toLocalTime()).isEqualTo(LocalTime.MIDNIGHT)
    }

    @Test
    fun `the customer block is never read and the sanitizer fakes it`() {
        val customer = "XX00000000 - *********** - ***********"
        val raw = replaced(
            replaced(roll, customer, "LC12345678 - ΠΑΠΑΔΟΠΟΥΛΟΣ - ΓΙΩΡΓΟΣ"),
            "X0000X00X000X00XX0000XX0X0X00X0XXX000X00",
            "B1435A26E781F69FE2189CA9B6F76F1CFF257E80",
        )
        assertThat(parse(raw).totals.gross).isEqualTo(BigDecimal("19.98"))
        val result = ENTERSOFT.sanitize(raw)
        assertThat(result.html).doesNotContain("ΠΑΠΑΔΟΠΟΥΛΟΣ")
        assertThat(result.html).doesNotContain("LC12345678")
        assertThat(result.html).doesNotContain("B1435A26E781F69FE2189CA9B6F76F1CFF257E80")
        assertThat(result.html).contains("099757685")
        assertThat(ENTERSOFT.sanitize(result.html).replaced).isEmpty()
    }

    @Test
    fun `the sanitizer fakes the remarks`() {
        val document = Jsoup.parse(pharmacy)
        val label = document.select("td").first { textOf(it) == "ΠΑΡΑΤΗΡΗΣΕΙΣ:" }
        label.nextElementSibling()!!.text("Skroutz 261225-1234567 Παπαδόπουλος")
        val raw = document.outerHtml()
        assertThat(parse(raw).totals.gross).isEqualTo(BigDecimal("15.70"))

        val result = ENTERSOFT.sanitize(raw)
        assertThat(result.html).doesNotContain("261225-1234567")
        assertThat(result.html).doesNotContain("Παπαδόπουλος")
        // The provider block after the remarks stays readable.
        assertThat(parse(result.html).identity.mark).isEqualTo("400016462636546")
        assertThat(ENTERSOFT.sanitize(result.html).replaced).isEmpty()
    }
}
