package io.eksoda.engine.providers.iview

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.hasMessage
import assertk.assertions.isEmpty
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
import io.eksoda.engine.mydata.PaymentMethod
import io.eksoda.engine.providers.REGISTRY
import io.eksoda.engine.validation.validate
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.junit.jupiter.api.Test

class IviewTest {
    private val directory = TestData.fixtures.resolve("iview")
    private val page = directory.resolve("olympian_gods_1_line.html").readText()
    private val notFound = directory.resolve("not_found.html").readText()

    private val fakeCode = "0".repeat(20)
    private val link = "https://www.iview.gr/$fakeCode"

    private fun parse(page: String = this.page, link: String = this.link): CanonicalReceipt =
        REGISTRY.resolveUrl(link).let { (provider, identity) -> provider.parseHtml(page, identity) }

    /** The page after [change]. */
    private fun edited(change: (Document) -> Unit): String =
        Jsoup.parse(page).also(change).outerHtml()

    private fun Document.printable(): Element = selectFirst(PRINTABLE)!!

    /** The printable document's cell whose text contains [text]. */
    private fun Document.cell(text: String): Element =
        printable().select("td").first { text in it.text() && it.select("td").size == 1 }

    /** The text after the header's `<strong>` label containing [label]. */
    private fun Document.headerValue(label: String): TextNode =
        cell("Τρόπος πληρωμής").select("strong").first {
            label in it.text()
        }.nextSibling() as TextNode

    @Test
    fun `the printed link and its other forms are recognized and canonicalized`() {
        for (form in listOf(
            link,
            "https://iview.gr/$fakeCode",
            "https://WWW.iview.gr:443/$fakeCode/",
        )) {
            val (provider, identity) = REGISTRY.resolveUrl(form)
            assertThat(provider.code).isEqualTo(PROVIDER_CODE)
            assertThat(identity.canonicalUrl).isEqualTo(link)
            assertThat(identity.identity).isEqualTo("iview:$fakeCode")
            assertThat(identity.uid).isNull()
        }
    }

    @Test
    fun `other paths are not receipt links`() {
        for (other in listOf(
            "$link?x=1",
            "$link/pdf",
            "https://www.iview.gr/12345",
            "https://www.iview.gr/info",
            "https://www.iview.gr/",
        )) {
            assertFailure { REGISTRY.resolveUrl(other) }.isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    @Test
    fun `the page reads the receipt`() {
        val receipt = parse()
        assertThat(receipt.providerCode).isEqualTo(PROVIDER_CODE)
        assertThat(receipt.parserVersion).isEqualTo(PARSER_VERSION)
        assertThat(receipt.identity.uid).isEqualTo("7A5698C8E6987AA86D5705BD8552FF16640D0639")
        assertThat(receipt.identity.mark).isEqualTo("400014857582648")
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("59.90")
        assertThat(receipt.payments.single().method).isEqualTo(PaymentMethod.BANK)
        assertThat(validate(receipt)).isEmpty()
    }

    @Test
    fun `a receipt without a series is read`() {
        val receipt = parse(directory.resolve("glowberry_1_line.html").readText())
        assertThat(receipt.document.series).isNull()
        assertThat(receipt.document.number).isEqualTo("67641")
        assertThat(receipt.document.formattedNumber).isEqualTo("67641")
        assertThat(receipt.document.issuedDate.toString()).isEqualTo("2026-11-30")
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("15.33")
        // A marketplace's name is not a payment method.
        assertThat(receipt.payments.single().methodLabel).isEqualTo("Skroutz")
        assertThat(receipt.payments.single().method).isNull()
        assertThat(validate(receipt)).isEmpty()
    }

    @Test
    fun `a link with another code is refused`() {
        assertFailure { parse(link = "https://www.iview.gr/${"1".repeat(20)}") }
            .isInstanceOf<InconsistentSource>()
            .hasMessage("inconsistent_source: the page prints another receipt's link")
        val unlinked = edited { document ->
            document.printable().select("a[href*=iview.gr]").remove()
        }
        assertFailure { parse(unlinked) }
            .isInstanceOf<InconsistentSource>()
            .hasMessage("inconsistent_source: the page does not print the receipt's link")
    }

    @Test
    fun `the summary must agree with the document`() {
        val cases = mapOf(
            "the summary names another issuer than the document" to
                edited { it.selectFirst("#company_afm")!!.text("094014201") },
            "the summary's UID or MARK differs from the document's" to
                edited { it.selectFirst("#mark_code")!!.text("400014857582649") },
            "the summary's amounts differ from the document's" to
                edited { it.select("p#price_value")[1].text("59.80 €") },
        )
        for ((message, changed) in cases) {
            assertFailure { parse(changed) }
                .isInstanceOf<InconsistentSource>()
                .hasMessage("inconsistent_source: $message")
        }
    }

    @Test
    fun `a delivery note is refused`() {
        val note =
            edited { it.cell("Τρόπος πληρωμής").selectFirst("span")!!.text("ΔΕΛΤΙΟ ΑΠΟΣΤΟΛΗΣ") }
        assertFailure { parse(note) }.isInstanceOf<NotAPurchase>()
    }

    @Test
    fun `iView's answer for an unknown code is not found`() {
        assertFailure { parse(notFound) }.isInstanceOf<ReceiptNotFound>()
        val other = notFound.replace("Δεν βρέθηκε παραστατικό", "Κάτι άλλο")
        assertFailure { parse(other) }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `unknown labels are kept and reported`() {
        val receipt = parse(
            edited { document ->
                document.headerValue("Τρόπος πληρωμής").text(" Δωροεπιταγή ")
                document.cell("Τρόπος πληρωμής").appendElement("br").after("Παραγγελία : 12")
                document.cell("ΔΟΥ:").appendElement("br").after("ΓΕΜΗ: 123")
                val totals = document.printable().select("tr")
                    .first { row -> row.children().any { it.text() == "ΣΥΝΟΛΟ ΦΠΑ" } }
                totals.after("<tr><td>ΣΤΡΟΓΓΥΛΟΠΟΙΗΣΗ</td><td>0.00 €</td></tr>")
            },
        )
        assertThat(receipt.payments.single().method).isNull()
        assertThat(receipt.unknownFields).isEqualTo(
            mapOf(
                "issuer.ΓΕΜΗ" to "123",
                "header.Παραγγελία" to "12",
                "payment_label.Δωροεπιταγή" to "Δωροεπιταγή",
                "totals.ΣΤΡΟΓΓΥΛΟΠΟΙΗΣΗ" to "0.00 €",
            ),
        )
    }

    @Test
    fun `an issuer whose name has a colon is read`() {
        val receipt = parse(
            edited { document ->
                document.cell("ΔΟΥ:").selectFirst("span")!!.text("ΤΡΙΑΙΝΑ: OLYMPIAN GODS")
            },
        )
        assertThat(receipt.issuer.legalName).isEqualTo("ΤΡΙΑΙΝΑ: OLYMPIAN GODS")
        assertThat(receipt.issuer.activity)
            .isEqualTo("ΛΙΑΝΙΚΟ ΕΜΠΟΡΙΟ ΕΙΔΩΝ ΥΓΙΕΙΝΗΣ ΔΙΑΤΡΟΦΗΣ")
        assertThat(receipt.unknownFields).isEmpty()
    }

    @Test
    fun `optional fields may be missing`() {
        val receipt = parse(
            edited { document ->
                val header = document.cell("Τρόπος πληρωμής")
                header.select("strong").filter {
                    "Τρόπος πληρωμής" in it.text() ||
                        "Σειρά" in it.text()
                }
                    .forEach { strong ->
                        strong.nextSibling()?.remove()
                        strong.text(if ("Σειρά" in strong.text()) "Σειρά : " else "")
                    }
                val issuer = document.cell("ΔΟΥ:")
                issuer.select("span").last()!!.remove()
                issuer.textNodes().first { "ΜΑΡΑΘΩΝΑΣ" in it.text() }.text("ΜΑΡΑΘΩΝΑΣ")
                document.printable().select("table").first { "ΑΝΑΛΥΣΗ ΦΠΑ" in it.text() }.remove()
            },
        )
        assertThat(receipt.payments).isEmpty()
        assertThat(receipt.document.series).isNull()
        assertThat(receipt.document.formattedNumber).isEqualTo("72506")
        assertThat(receipt.issuer.activity).isNull()
        assertThat(receipt.branch?.address?.street).isEqualTo("ΜΑΡΑΘΩΝΑΣ")
        assertThat(receipt.branch?.address?.postalCode).isNull()
        assertThat(receipt.vatBreakdown).isEmpty()
        val unaddressed = parse(
            edited { document ->
                document.cell("ΔΟΥ:").textNodes().first { "ΜΑΡΑΘΩΝΑΣ" in it.text() }.remove()
            },
        )
        assertThat(unaddressed.branch).isNull()
    }

    @Test
    fun `a page whose parts cannot be read is a format change`() {
        val cases = listOf(
            "missing required field summary issuer VAT" to
                edited { it.selectFirst("#company_afm")!!.text("") },
            "missing required field summary amount payable" to
                edited { it.select("p#price_value")[1].remove() },
            "missing required field issuer VAT" to
                edited { it.cell("ΔΟΥ:").textNodes().first { n -> "ΑΦΜ" in n.text() }.text("Χ") },
            "no document header" to edited { it.cell("Τρόπος πληρωμής").remove() },
            // The header is found by its issue date label.
            "no document header" to edited { document ->
                document.cell("Τρόπος πληρωμής").select("strong")
                    .first { "Ημ/νια" in it.text() }.text("Άλλο :")
            },
            "missing required field issue date" to
                edited { it.headerValue("Ημ/νια").text(" ") },
            "'14/13/2026' is not a valid dmy date" to
                edited { it.headerValue("Ημ/νια").text(" 14/13/2026 ") },
            "missing required field UID" to edited { document ->
                document.printable().select("td").first { "AUTH CODE" in it.text() }.remove()
            },
            "missing required field MARK" to edited { document ->
                val block = document.printable().select("td").first { "AUTH CODE" in it.text() }
                block.select("strong").first { it.text() == "ΜΑΡΚ" }.remove()
            },
            "missing required field total" to edited { document ->
                document.printable().select("tr")
                    .first { row -> row.children().any { it.text() == "ΣΥΝΟΛΙΚΗ ΑΞΙΑ" } }.remove()
            },
            "no totals" to edited { document ->
                document.printable().select("table").first { "ΠΛΗΡΩΤΕΟ" in it.text() }.remove()
            },
            "no lines table" to edited { document ->
                document.printable().select("td").first { it.text() == "Περιγραφή" }.text("Είδος")
            },
            "no lines" to edited { document ->
                document.printable().select("tr").first { "Isolate" in it.text() }.remove()
            },
            "line 1 has other columns" to edited { document ->
                document.printable().select("tr").first { "Isolate" in it.text() }.child(0).remove()
            },
            "missing required field line 1 net" to edited { document ->
                val row = document.printable().select("tr").first { "Isolate" in it.text() }
                row.child(6).text("")
            },
            "the VAT breakdown has other columns" to edited { document ->
                document.printable().select("td").first { it.text() == "ΠΟΣΟ ΦΠΑ €" }.text("ΦΠΑ")
            },
            "a VAT breakdown row is not readable" to edited { document ->
                document.printable().select("tr").last { it.text().startsWith("48.31 24.00") }
                    .child(3).remove()
            },
        )
        for ((message, broken) in cases) {
            assertFailure { parse(broken) }
                .isInstanceOf<FormatChanged>()
                .hasMessage("provider_format_changed: $message")
        }
    }

    @Test
    fun `sanitizing replaces the code, the buyer, the authentication code and the remarks`() {
        val code = "12345678901234567890"
        // Made up, shaped like the page's 40-hex authentication code.
        val authCode = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        val raw = edited { document ->
            document.selectFirst("#customer_name")!!.text("Γιάννης Παπαδόπουλος")
            document.selectFirst("#authkey_code")!!.text(authCode)
            document.selectFirst("meta[name=csrf-token]")!!.attr("content", "csrf-secret-value")
            document.selectFirst("img.qr_svg")!!.attr("src", "data:image/png;base64,QRCODE")
            val buyer = document.cell("ΔΙΕΥΘΥΝΣΗ")
            buyer.selectFirst("b")!!.text("Γιάννης Παπαδόπουλος")
            buyer.textNodes().first { "ΔΙΕΥΘΥΝΣΗ" in it.text() }
                .text("ΔΙΕΥΘΥΝΣΗ: Οδός Ερμού 1 Αθήνα 10563")
            val block = document.printable().select("td").first { "AUTH CODE" in it.text() }
            (block.select("strong").first { "AUTH CODE" in it.text() }.nextSibling() as TextNode)
                .text(authCode)
            document.printable().selectFirst("td[rowspan]")!!.text("Αριθμός παραγγελίας 987654")
        }.replace(fakeCode, code)
        val secrets =
            listOf(code, authCode, "Παπαδόπουλος", "Ερμού", "987654", "csrf-secret-value", "QRCODE")
        for (value in secrets) assertThat(raw, name = value).contains(value)

        val result = IVIEW.sanitize(raw)
        for (value in secrets) assertThat(result.html, name = value).doesNotContain(value)
        assertThat(result.replaced).isEqualTo(
            mapOf(
                "document_code" to 1,
                "qr_code" to 1,
                "csrf_token" to 1,
                "authentication_code" to 1,
                "buyer" to 2,
                "remarks" to 1,
            ),
        )
        // The sanitized page still reads as the same receipt.
        assertThat(parse(result.html).totals.gross.toPlainString()).isEqualTo("59.90")
    }

    @Test
    fun `sanitizing replaces the comments note`() {
        val raw = edited { document ->
            document.printable().appendElement("p").text("Όροι πληρωμής & Σχόλια :")
            document.printable().appendElement("div").text("ΑΡΙΘΜΟΣ ΠΑΡΑΓΓΕΛΙΑΣ: 975310")
        }
        val result = IVIEW.sanitize(raw)
        assertThat(result.html).doesNotContain("975310")
        assertThat(result.html).contains("Όροι πληρωμής &amp; Σχόλια :")
        assertThat(result.replaced["remarks"]).isEqualTo(1)
        assertThat(IVIEW.sanitize(result.html).replaced).isEmpty()

        // A note written after the heading's colon, in the same paragraph.
        val inline = edited { document ->
            document.printable().appendElement("p").text("Όροι πληρωμής & Σχόλια : 864200")
        }
        val inlineResult = IVIEW.sanitize(inline)
        assertThat(inlineResult.html).doesNotContain("864200")
        assertThat(inlineResult.html).contains("Όροι πληρωμής &amp; Σχόλια :")

        // Bold parts of the note are values, not labels: in the heading and in the note.
        val bold = edited { document ->
            document.printable().appendElement("p")
                .html("<strong>Όροι πληρωμής</strong> & Σχόλια : <strong>531086</strong>")
            document.printable().appendElement("div")
                .html("Παραγγελία <strong>742913</strong>, <b>Μαρία Κωνσταντίνου</b>")
        }
        val boldResult = IVIEW.sanitize(bold)
        for (value in listOf("531086", "742913", "Κωνσταντίνου")) {
            assertThat(boldResult.html, name = value).doesNotContain(value)
        }
        assertThat(boldResult.html).contains("<strong>Όροι πληρωμής</strong>")
        assertThat(IVIEW.sanitize(boldResult.html).replaced).isEmpty()

        // Other paragraphs, and a heading followed by something other than the note, are kept.
        val unrelated = edited { document ->
            document.printable().appendElement("p").text("Σχόλια και ερωτήσεις στο κατάστημα")
            document.printable().appendElement("div").text("Ωράριο 09:00")
            document.printable().appendElement("p").text("Όροι πληρωμής & Σχόλια :")
            document.printable().appendElement("p").text("Ευχαριστούμε πολύ")
        }
        val kept = IVIEW.sanitize(unrelated)
        assertThat(kept.replaced["remarks"]).isNull()
        assertThat(kept.html).contains("Ωράριο 09:00")
        assertThat(kept.html).contains("Ευχαριστούμε πολύ")
    }

    @Test
    fun `document code length boundaries and URL variants are recognized`() {
        for (length in 12..30) {
            val code = "7".repeat(length)
            assertThat(codeOf("https://$HOST/$code")).isEqualTo(code)
            assertThat(codeOf("https://$BARE_HOST/$code/")).isEqualTo(code)
        }
        for (length in listOf(11, 31)) {
            assertThat(codeOf("https://$HOST/${"7".repeat(length)}")).isNull()
        }
        assertThat(codeOf("$link?download=1")).isNull()
        assertThat(codeOf("https://example.com/$fakeCode")).isNull()
    }

    @Test
    fun `malformed submitted URLs are not treated as iView links`() {
        assertThat(codeOf("https://[malformed/$fakeCode")).isNull()
        assertThat(codeOf("not a URL")).isNull()
    }
}
