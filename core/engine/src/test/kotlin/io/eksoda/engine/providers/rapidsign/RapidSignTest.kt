package io.eksoda.engine.providers.rapidsign

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.hasMessage
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.NotAPurchase
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.TestData
import io.eksoda.engine.UnsupportedUrlFormat
import io.eksoda.engine.canonical.CanonicalReceipt
import io.eksoda.engine.providers.REGISTRY
import io.eksoda.engine.validation.validate
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class RapidSignTest {
    private val directory = TestData.fixtures.resolve("rapidsign")
    private val page = directory.resolve("mlesna_9_lines.html").readText()
    private val notFound = directory.resolve("not_found.html").readText()

    private val fakeUuid = "00000000-0000-0000-0000-000000000000"
    private val link = "https://invoices.rapidsign.gr/invoices/preview/qr/800692260/$fakeUuid"

    private fun parse(page: String = this.page, link: String = this.link): CanonicalReceipt =
        REGISTRY.resolveUrl(link).let { (provider, identity) -> provider.parseHtml(page, identity) }

    /** The page with each printed line passed through [edit] (null removes the line). */
    private fun edited(edit: (String) -> String?): String {
        val document = Jsoup.parse(page)
        val receipt = document.selectFirst(RECEIPT)!!
        for (node in receipt.select("*").flatMap { it.textNodes() }) {
            val line = node.wholeText.replace(Char(0xA0), ' ').trim().replace(Regex("""\s+"""), " ")
            if (line.isEmpty()) continue
            val changed = edit(line)
            if (changed == null) {
                node.remove()
            } else if (changed != line) {
                node.text(changed)
            }
        }
        return document.outerHtml()
    }

    private fun replacing(from: String, to: String?) = edited { if (it == from) to else it }

    @Test
    fun `the QR link and its other forms are recognized and canonicalized`() {
        for (form in listOf(
            "HTTPS://INVOICES.RAPIDSIGN.GR/INVOICES/PREVIEW/QR/800692260/${fakeUuid.uppercase()}",
            "https://invoices.rapidsign.gr:443/invoices/preview/qr/800692260/$fakeUuid/",
            link,
        )) {
            val (provider, identity) = REGISTRY.resolveUrl(form)
            assertThat(provider.code).isEqualTo(PROVIDER_CODE)
            assertThat(identity.canonicalUrl).isEqualTo(link)
            assertThat(identity.identity).isEqualTo("rapidsign:$fakeUuid")
            assertThat(identity.issuerCountry).isEqualTo("GR")
            assertThat(identity.issuerVat).isEqualTo("800692260")
            // The UUID is the access token, not the myDATA UID.
            assertThat(identity.uid).isNull()
        }
    }

    @Test
    fun `other paths are not receipt links`() {
        for (other in listOf(
            "$link?x=1",
            link.replace("/qr/", "/pdf/"),
            link.replace("800692260", "80069226"),
            link.removeSuffix("-000000000000"),
            "https://invoices.rapidsign.gr/",
        )) {
            assertFailure { REGISTRY.resolveUrl(other) }.isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    @Test
    fun `the page reads the receipt`() {
        val receipt = parse()
        assertThat(receipt.providerCode).isEqualTo(PROVIDER_CODE)
        assertThat(receipt.parserVersion).isEqualTo(PARSER_VERSION)
        assertThat(receipt.identity.uid).isEqualTo("C5A7F658F28999FFA3B3F45B3C96615216A09565")
        assertThat(receipt.identity.mark).isEqualTo("400015469263602")
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("26.76")
        assertThat(receipt.lines.size).isEqualTo(9)
        assertThat(validate(receipt)).isEqualTo(emptyList())
    }

    @Test
    fun `a link to another document or issuer is refused`() {
        for (other in listOf(
            link.replace(fakeUuid, "11111111-1111-1111-1111-111111111111"),
            link.replace("800692260", "094014201"),
        )) {
            assertFailure { parse(link = other) }
                .isInstanceOf<InconsistentSource>()
                .hasMessage("inconsistent_source: the page prints another receipt's link")
        }
    }

    @Test
    fun `a page without its link is refused`() {
        val document = Jsoup.parse(page)
        document.select("script").remove()
        assertFailure { parse(document.outerHtml()) }
            .isInstanceOf<InconsistentSource>()
            .hasMessage("inconsistent_source: the page does not print the receipt's link")
    }

    @Test
    fun `a receipt printed for another issuer is refused`() {
        val other = replacing("Α.Φ.Μ.: 800692260", "Α.Φ.Μ.: 094014201")
        assertFailure { parse(other) }
            .isInstanceOf<InconsistentSource>()
            .hasMessage("inconsistent_source: the receipt is another issuer's than the link's")
    }

    @Test
    fun `items that do not add up to the printed total are refused`() {
        // One line read a cent off, and a total that disagrees with the lines.
        for (changed in listOf(
            replacing("ΕΙΔΗ 13% 1,94€ 13%", "ΕΙΔΗ 13% 1,95€ 13%"),
            replacing("ΣΥΝΟΛΟ 26,76€", "ΣΥΝΟΛΟ 27,76€"),
        )) {
            assertFailure { parse(changed) }
                .isInstanceOf<InconsistentSource>()
                .hasMessage(
                    "inconsistent_source: the item amounts do not add up to the printed total",
                )
        }
    }

    @Test
    fun `a delivery note is refused`() {
        assertFailure { parse(replacing("Απόδειξη λιανικής πώλησης", "Δελτίο Αποστολής")) }
            .isInstanceOf<NotAPurchase>()
    }

    @Test
    fun `RapidSign's pending answer is not found`() {
        assertFailure { parse(notFound) }.isInstanceOf<ReceiptNotFound>()
        // Any other page without a receipt is a format change.
        val blank = notFound.replace("εκκρεμεί ο συγχρονισμός", "κάτι άλλο")
        assertFailure { parse(blank) }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `an unknown payment label is kept and reported`() {
        val receipt = parse(replacing("WEB BANKING 26,76€", "ΔΩΡΟΚΑΡΤΑ 26,76€"))
        val payment = receipt.payments.single()
        assertThat(payment.method).isNull()
        assertThat(payment.methodLabel).isEqualTo("ΔΩΡΟΚΑΡΤΑ")
        assertThat(receipt.unknownFields).isEqualTo(mapOf("payment_label.ΔΩΡΟΚΑΡΤΑ" to "ΔΩΡΟΚΑΡΤΑ"))
    }

    @Test
    fun `a phone line of its own is not part of the address`() {
        val receipt = parse(replacing("Δ.Ο.Υ.: ΚΕΦΟΔΕ ΑΤΤΙΚΗΣ", "ΤΗΛ: 6900000000"))
        assertThat(receipt.branch?.address?.street).isEqualTo("Δ ΣΕΧΟΥ")
    }

    @Test
    fun `optional fields may be missing`() {
        val receipt = parse(
            edited { line ->
                when {
                    line.startsWith("Μ.ΑΡ.Κ.") || line.startsWith("Αναγνωριστικό") -> null
                    line == "Δ ΣΕΧΟΥ" || line.startsWith("ΤΚ:") || line.startsWith("Δ.Ο.Υ.") -> null
                    line.startsWith("ΣΕΙΡΑ") -> "ΣΕΙΡΑ 003616"
                    else -> line
                }
            },
        )
        assertThat(receipt.identity.mark).isNull()
        assertThat(receipt.identity.uid).isNull()
        assertThat(receipt.branch).isNull()
        assertThat(receipt.issuer.taxOffice).isNull()
        assertThat(receipt.document.series).isNull()
        assertThat(receipt.document.number).isEqualTo("003616")
        // Without its series line the number is unknown.
        val unnumbered = parse(edited { if (it.startsWith("ΣΕΙΡΑ")) null else it })
        assertThat(unnumbered.document.formattedNumber).isNull()
    }

    @Test
    fun `a page whose parts cannot be read is a format change`() {
        val cases = mapOf(
            "no issuer and document type before the date" to fromDateLine(),
            "missing required field issuer VAT" to replacing("Α.Φ.Μ.: 800692260", null),
            "'30-13-2026' is not a valid dmy date" to
                replacing("ΗΜΕΡ. ΩΡΑ 30-09-2026 10:15", "ΗΜΕΡ. ΩΡΑ 30-13-2026 10:15"),
            "no item list" to replacing("Προϊόντα Αξία ΦΠΑ", null),
            "the item list does not end" to onlyFirstSeparator(),
            "no items" to edited { line ->
                line.takeUnless { it.startsWith("ΕΙΔΗ") || it.startsWith("2,000") }
            },
            "item 4 is not readable" to
                edited { line -> line.takeUnless { it.startsWith("2,000") } },
            "missing required field total" to replacing("ΣΥΝΟΛΟ 26,76€", null),
            "a payment is not readable" to replacing("WEB BANKING 26,76€", "WEB BANKING"),
            "missing required field total quantity" to replacing("ΣΥΝ.ΠΟΣΟΤΗΤΑ 11,000", null),
            "the item quantities do not add up to the printed total quantity" to
                replacing("ΣΥΝ.ΠΟΣΟΤΗΤΑ 11,000", "ΣΥΝ.ΠΟΣΟΤΗΤΑ 12,000"),
            "the UID is not 40 hex digits" to
                edited { line -> line.takeUnless { it == "A3B3F45B3C96615216A09565" } },
        )
        for ((message, broken) in cases) {
            assertFailure { parse(broken) }
                .isInstanceOf<FormatChanged>()
                .hasMessage("provider_format_changed: $message")
        }
    }

    /** The page without the separator that ends the item list. */
    private fun onlyFirstSeparator(): String {
        var separators = 0
        return edited { line ->
            if (line.startsWith("- -") && ++separators == 2) null else line
        }
    }

    /** The page without the lines before the date: no issuer and no document type. */
    private fun fromDateLine(): String {
        var dated = false
        return edited { line ->
            if (line.startsWith("ΗΜΕΡ.")) dated = true
            line.takeIf { dated }
        }
    }

    @Test
    fun `sanitizing replaces the access UUID, phone, authentication code and signature`() {
        // Made-up values shaped like a real page's, in place of the fixture's fakes.
        val pageUuid = "12345678-abcd-4ef0-9876-0123456789ab"
        val printed = mapOf(
            "ΤΚ: 10445, ΤΗΛ: 0000000000" to "ΤΚ: 10445, ΤΗΛ: 6912345678",
            "Συμβολοσειρά : 0000000000000000" to "Συμβολοσειρά : 1A2B3C4D5E6F7A8B",
            "Υπογραφή : 0000000000000000" to "Υπογραφή : 9C8D7E6F5A4B3C2D",
        )
        // The two values' second lines, in page order.
        val continuations = listOf("ABCDEF0123456789ABCDEF01", "FEDCBA9876543210FEDCBA98")
        val continued = ArrayDeque(continuations)
        val raw = edited { line ->
            printed[line] ?: if (line == "0".repeat(24)) continued.removeFirst() else line
        }.replace(fakeUuid.uppercase(), pageUuid.uppercase())
        val secrets = printed.values.map { it.substringAfterLast(' ') } +
            continuations + pageUuid.uppercase()
        for (value in secrets) assertThat(raw, name = value).contains(value)

        val result = RAPIDSIGN.sanitize(raw)
        for (value in secrets) assertThat(result.html, name = value).doesNotContain(value)
        assertThat(result.replaced).isEqualTo(
            mapOf("phone" to 1, "authentication_code" to 2, "signature" to 2, "access_uuid" to 1),
        )
        // The sanitized page still reads as the same receipt.
        assertThat(parse(result.html).totals.gross.toPlainString()).isEqualTo("26.76")
    }
}
