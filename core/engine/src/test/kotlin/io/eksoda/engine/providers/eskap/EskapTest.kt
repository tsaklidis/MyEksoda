package io.eksoda.engine.providers.eskap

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
import io.eksoda.engine.NotAPurchase
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.TestData
import io.eksoda.engine.UnsupportedProvider
import io.eksoda.engine.UnsupportedUrlFormat
import io.eksoda.engine.canonical.CanonicalReceipt
import io.eksoda.engine.canonical.IssueTime
import io.eksoda.engine.canonical.PriceBasis
import io.eksoda.engine.mydata.PaymentMethod
import io.eksoda.engine.providers.REGISTRY
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.junit.jupiter.api.Test

class EskapTest {
    private val fixtures = TestData.fixtures.resolve("eskap")
    private val page = fixtures.resolve("supermarket_4_lines.html").readText()
    private val token = "0".repeat(32)
    private val link = "https://www.eskap.gr/invoice/$token"

    private fun parse(html: String = page, url: String = link): CanonicalReceipt =
        REGISTRY.resolveUrl(url).let { (provider, identity) -> provider.parseHtml(html, identity) }

    /** The fixture changed with Jsoup ([change] edits its document). */
    private fun changed(change: (Document) -> Unit): String =
        Jsoup.parse(page).also(change).outerHtml()

    private fun Document.li(text: String): Element = select("li").first { it.text() == text }

    private fun Document.td(text: String): Element = select("td").first { it.text() == text }

    private fun Document.span(text: String): Element = select("span").first { it.text() == text }

    private fun Document.lineRows() = select("table#materialTable tbody > tr")

    /** The value list item of the label [label] in a list of labels beside a list of values. */
    private fun Document.valueOf(label: String): Element {
        val item = li(label)
        val list = checkNotNull(item.parent())
        return checkNotNull(list.nextElementSibling()).child(item.elementSiblingIndex())
    }

    /** Adds a label and its value to the lists of labels and values that hold [anyLabel]. */
    private fun Document.addPair(anyLabel: String, label: String, value: String) {
        val list = checkNotNull(li(anyLabel).parent())
        list.appendElement("li").text(label)
        checkNotNull(list.nextElementSibling()).appendElement("li").text(value)
    }

    // --- URLs -----------------------------------------------------------------------------------

    @Test
    fun `the QR link is recognized and canonicalized`() {
        val mixed = "aB12cD34eF56gH78iJ90kL12mN34oP56"
        val (provider, identity) =
            REGISTRY.resolveUrl("https://WWW.Eskap.GR:443/invoice/$mixed/")
        assertThat(provider.code).isEqualTo(PROVIDER_CODE)
        assertThat(identity.canonicalUrl)
            .isEqualTo("https://www.eskap.gr/invoice/AB12CD34EF56GH78IJ90KL12MN34OP56")
        assertThat(identity.identity).isEqualTo("eskap:AB12CD34EF56GH78IJ90KL12MN34OP56")
        assertThat(identity.issuerVat).isNull()
        assertThat(identity.uid).isNull()
    }

    @Test
    fun `other addresses are not receipt links`() {
        for (url in listOf(
            "$link?lang=en",
            "https://www.eskap.gr/invoice/${"0".repeat(31)}",
            "https://www.eskap.gr/invoice/${"0".repeat(33)}",
            "https://www.eskap.gr/invoice/${"0".repeat(31)}-",
            "https://www.eskap.gr/invoices/$token",
            "https://www.eskap.gr/invoice/$token/x",
            "https://www.eskap.gr/invoice_print.php?authentication_code=$token",
            "https://www.eskap.gr/",
        )) {
            assertFailure { REGISTRY.resolveUrl(url) }.isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    @Test
    fun `the bare host is not a receipt host`() {
        assertFailure { REGISTRY.resolveUrl("https://eskap.gr/invoice/$token") }
            .isInstanceOf<UnsupportedProvider>()
    }

    // --- Parsing --------------------------------------------------------------------------------

    @Test
    fun `the receipt is read`() {
        val receipt = parse()
        assertThat(receipt.providerCode).isEqualTo(PROVIDER_CODE)
        assertThat(receipt.parserVersion).isEqualTo(PARSER_VERSION)
        assertThat(receipt.identity.uid).isEqualTo("48C56F7C7B42D9ED95D0C6C22494A988A68CD380")
        assertThat(receipt.identity.mark).isEqualTo("400016383259216")
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("24.86")
        assertThat(receipt.document.issuedAt.toString()).isEqualTo("2026-12-14T18:04:43+02:00")
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.APPROXIMATE)
        assertThat(receipt.issuer.vatNumber).isEqualTo("998682076")
        assertThat(receipt.branch?.address?.city).isEqualTo("ΚΟΖΑΝΗ")
        val weighed = receipt.lines.last()
        assertThat(weighed.unitPrice?.toPlainString()).isEqualTo("0.7071")
        assertThat(weighed.unitPriceBasis).isEqualTo(PriceBasis.NET)
        val payment = receipt.payments.single()
        assertThat(payment.method).isEqualTo(PaymentMethod.CARD)
        assertThat(payment.amount.toPlainString()).isEqualTo("24.86")
    }

    @Test
    fun `an unknown token answers the not-found page`() {
        val missing = fixtures.resolve("not_found.html").readText()
        assertFailure { parse(missing) }.isInstanceOf<ReceiptNotFound>()
    }

    @Test
    fun `a page that is neither a receipt nor the not-found page is a format change`() {
        assertFailure { parse("<html><body>maintenance</body></html>") }
            .isInstanceOf<FormatChanged>()
    }

    @Test
    fun `a delivery note is not a purchase`() {
        val note = changed { it.li("ΑΛΠ").text("Δελτίο Αποστολής") }
        assertFailure { parse(note) }
            .isInstanceOf<NotAPurchase>()
            .hasMessage("not_a_purchase: document type 9.3")
    }

    @Test
    fun `missing parts are format changes`() {
        val cases = mapOf<String, (Document) -> Unit>(
            "no block Στοιχεία Εκδότη" to { it.span("Στοιχεία Εκδότη").text("Άλλο") },
            "no document block" to { it.select("div.invoice-wrapper").remove() },
            "the document block is not readable" to { it.li("151822").remove() },
            "missing required field number" to { it.li("151822").text("") },
            "missing required field issuer name" to { it.li("ΤΟΤΑΛ ΜΑΡΚΕΤ").remove() },
            "missing required field issuer VAT" to { it.span("998682076").text("99868207") },
            "the lines table has other columns" to {
                it.select("th").first { th -> th.text() == "Περιγραφή" }.text("Άλλο")
            },
            "no lines" to { it.lineRows().remove() },
            "line 1 has other columns" to { it.lineRows()[0].child(9).remove() },
            "missing required field line 1 description" to {
                it.select("td").first { td -> td.text().startsWith("ΣΙΔΕΡΗΣ") }.text("")
            },
            "missing required field line 1 VAT rate" to { it.td("13.00%").text("") },
            "missing required field line 1 total" to { it.td("2,99€").text("") },
            "missing required field line 1 net" to { it.td("2,65€").text("") },
            "missing required field total" to { it.li("Συνολική Αξία:").text("Άλλο:") },
            "the totals block is not readable" to { it.li("22,00€").remove() },
            "no provider block" to { it.li("Αναγνωριστικό Παραστατικού").parent()!!.remove() },
            "missing required field UID" to {
                it.li("48C56F7C7B42D9ED95D0C6C22494A988A68CD380").text("48C5")
            },
            "missing required field MARK" to { it.li("400016383259216").text("") },
        )
        for ((message, change) in cases) {
            assertFailure { parse(changed(change)) }
                .isInstanceOf<FormatChanged>()
                .hasMessage("provider_format_changed: $message")
        }
    }

    @Test
    fun `unreadable numbers and dates are format changes`() {
        val cases = listOf<(Document) -> Unit>(
            { it.td("1.00").text("1,00") },
            { it.td("2,99€").text("2.99€") },
            { it.li("14/12/2026").text("31/02/2026") },
            { it.valueOf("Ημερομηνία Διαβίβασης:").text("14/12/2026 25:04:43") },
        )
        for (change in cases) {
            assertFailure { parse(changed(change)) }.isInstanceOf<FormatChanged>()
        }
    }

    @Test
    fun `optional parts may be missing or unknown`() {
        val page = changed { document ->
            document.li("ΑΛΠ").text("Άγνωστο")
            document.addPair("Σειρά Παραστατικού:", "Ταμείο:", "3")
            document.li("08102").text("")
            document.valueOf("Ημερομηνία Διαβίβασης:").text("15/12/2026 00:00:01")
            val vat = checkNotNull(document.span("998682076").parent())
            vat.after("<li><span>Γ.Ε.ΜΗ.: </span><span>123</span></li>")
            document.li("ΔΗΜΟΚΡΑΤΙΑΣ 39: ΔΗΜΟΚΡΑΤΙΑΣ 39 - ΚΟΖΑΝΗ - 50100").remove()
            document.li("ΔΗΜΟΚΡΑΤΙΑΣ 39 - ΚΟΖΑΝΗ - 50100").text("ΔΗΜΟΚΡΑΤΙΑΣ 39 ΚΟΖΑΝΗ")
            document.selectFirst("thead tr")!!.appendElement("th").text("Παρτίδα")
            document.lineRows().forEach { it.appendElement("td").text("A1") }
            document.lineRows()[0].child(9).text("0.10")
            document.addPair("Πληρωτέο:", "Έκπτωση:", "0,10€")
            val marking = document.li("Αναγνωριστικό Παραστατικού").parent()!!
            marking.appendElement("li").addClass("fw-semibold").text("Άλλο")
            marking.appendElement("li").text("Y")
            document.td("POS / e-POS").text("Κουπόνι")
            document.td("Τρόπος Πληρωμής:").parent()!!
                .after("<tr><td>Τόπος Παράδοσης:</td><td>Οδός 1</td></tr>")
        }
        val receipt = parse(page)
        assertThat(receipt.document.typeCode).isNull()
        assertThat(receipt.document.series).isNull()
        assertThat(receipt.document.formattedNumber).isEqualTo("151822")
        assertThat(receipt.document.issuedAt.toString()).isEqualTo("2026-12-14T00:00+02:00")
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.DATE_ONLY)
        assertThat(receipt.branch).isNull()
        assertThat(receipt.issuer.address?.street).isEqualTo("ΔΗΜΟΚΡΑΤΙΑΣ 39 ΚΟΖΑΝΗ")
        assertThat(receipt.issuer.address?.postalCode).isNull()
        assertThat(receipt.issuer.activity)
            .isEqualTo("ΛΙΑΝΙΚΟ ΕΜΠΟΡΙΟ SUPER MARKET, ΜΕ ΕΜΦΑΣΗ ΣΤΟ ΕΜΠΟΡΙΟ ΤΡΟΦΙΜΩΝ")
        assertThat(receipt.lines.first().discount?.toPlainString()).isEqualTo("0.10")
        assertThat(receipt.lines.last().discount).isNull()
        assertThat(receipt.payments.single().method).isNull()
        assertThat(receipt.unknownFields).isEqualTo(
            mapOf(
                "document.Ταμείο" to "3",
                "document.type_label" to "Άγνωστο",
                "issuer.Γ.Ε.ΜΗ." to "123",
                "totals.Έκπτωση" to "0,10€",
                "marking.Άλλο" to "Y",
                "line1.Παρτίδα" to "A1",
                "line2.Παρτίδα" to "A1",
                "line3.Παρτίδα" to "A1",
                "line4.Παρτίδα" to "A1",
                // The value of an unknown row of "Πληροφορίες" may be the buyer's: never kept.
                "info.Τόπος Παράδοσης" to "",
                "payment_label.Κουπόνι" to "Κουπόνι",
            ),
        )
    }

    @Test
    fun `an address of another shape is not taken for the activity, nor the store's for it`() {
        val page = changed { document ->
            document.li("ΔΗΜΟΚΡΑΤΙΑΣ 39 - ΚΟΖΑΝΗ - 50100").text("ΔΗΜΟΚΡΑΤΙΑΣ 39 ΚΟΖΑΝΗ")
            document.li("ΔΗΜΟΚΡΑΤΙΑΣ 39: ΔΗΜΟΚΡΑΤΙΑΣ 39 - ΚΟΖΑΝΗ - 50100")
                .text("ΚΑΤΑΣΤΗΜΑ 1: ΟΔΟΣ 5 - ΚΟΖΑΝΗ - 50100")
        }
        val receipt = parse(page)
        assertThat(receipt.issuer.activity)
            .isEqualTo("ΛΙΑΝΙΚΟ ΕΜΠΟΡΙΟ SUPER MARKET, ΜΕ ΕΜΦΑΣΗ ΣΤΟ ΕΜΠΟΡΙΟ ΤΡΟΦΙΜΩΝ")
        assertThat(receipt.issuer.address?.street).isEqualTo("ΔΗΜΟΚΡΑΤΙΑΣ 39 ΚΟΖΑΝΗ")
        assertThat(receipt.branch?.address?.street).isEqualTo("ΟΔΟΣ 5")
        assertThat(receipt.branch?.address?.postalCode).isEqualTo("50100")
    }

    @Test
    fun `the address is the last unlabeled line, the activity the first before it`() {
        val noActivity = changed { document ->
            document.li("ΛΙΑΝΙΚΟ ΕΜΠΟΡΙΟ SUPER MARKET, ΜΕ ΕΜΦΑΣΗ ΣΤΟ ΕΜΠΟΡΙΟ ΤΡΟΦΙΜΩΝ").remove()
            document.li("ΔΗΜΟΚΡΑΤΙΑΣ 39: ΔΗΜΟΚΡΑΤΙΑΣ 39 - ΚΟΖΑΝΗ - 50100")
                .text("ΚΑΤΑΣΤΗΜΑ 1: ΟΔΟΣ 5")
        }
        val receipt = parse(noActivity)
        assertThat(receipt.issuer.activity).isNull()
        assertThat(receipt.issuer.address?.city).isEqualTo("ΚΟΖΑΝΗ")
        assertThat(receipt.branch?.address?.street).isEqualTo("ΟΔΟΣ 5")
        val extra = changed { document ->
            document.li("ΔΗΜΟΚΡΑΤΙΑΣ 39 - ΚΟΖΑΝΗ - 50100").before("<li>ΑΛΛΗ ΓΡΑΜΜΗ</li>")
        }
        assertThat(parse(extra).issuer.address?.postalCode).isEqualTo("50100")
        assertThat(parse(extra).unknownFields)
            .isEqualTo(mapOf("issuer.ΑΛΛΗ ΓΡΑΜΜΗ" to "ΑΛΛΗ ΓΡΑΜΜΗ"))
    }

    @Test
    fun `a discount is read with a decimal comma or point`() {
        for ((printed, read) in listOf(
            "0,50€" to "0.50",
            "0.5" to "0.5",
            "1.234,50€" to "1234.50",
        )) {
            val page = changed { it.lineRows()[0].child(9).text(printed) }
            assertThat(parse(page).lines.first().discount?.toPlainString()).isEqualTo(read)
        }
        val both = changed { it.lineRows()[0].child(9).text("1,234.50") }
        assertFailure { parse(both) }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `a blank total is absent`() {
        val page = changed { document ->
            document.valueOf("Πληρωτέο:").text("")
            document.valueOf("Καθαρή Αξία:").text("")
        }
        val receipt = parse(page)
        assertThat(receipt.totals.net).isNull()
        assertThat(receipt.payments.single().amount.toPlainString()).isEqualTo("24.86")
        val noGross = changed { it.valueOf("Συνολική Αξία:").text("") }
        assertFailure { parse(noGross) }
            .isInstanceOf<FormatChanged>()
            .hasMessage("provider_format_changed: missing required field total")
    }

    @Test
    fun `lines without their VAT amounts say so`() {
        assertThat(parse().coverage.lineTaxAmounts).isEqualTo(true)
        val page = changed { document ->
            document.select("th").first { it.text() == "Αξία Φ.Π.Α." }.remove()
            document.lineRows().forEach { it.child(7).remove() }
        }
        val receipt = parse(page)
        assertThat(receipt.lines.first().vat).isNull()
        assertThat(receipt.coverage.lineTaxAmounts).isEqualTo(false)
    }

    @Test
    fun `without a transmission time the receipt has its issue date only`() {
        val page = changed { it.valueOf("Ημερομηνία Διαβίβασης:").text("") }
        val receipt = parse(page)
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.DATE_ONLY)
        assertThat(receipt.document.issuedAt.toString()).isEqualTo("2026-12-14T00:00+02:00")
    }

    @Test
    fun `the payment is the amount payable, else the total`() {
        val payable = changed { it.valueOf("Πληρωτέο:").text("24,00€") }
        assertThat(parse(payable).payments.single().amount.toPlainString()).isEqualTo("24.00")
        val noPayable = changed { document ->
            document.valueOf("Συνολική Αξία:").text("25,00€")
            document.valueOf("Πληρωτέο:").remove()
            document.li("Πληρωτέο:").remove()
        }
        assertThat(parse(noPayable).payments.single().amount.toPlainString()).isEqualTo("25.00")
    }

    @Test
    fun `several payment methods or none give no payment`() {
        val several = changed { document ->
            val row = document.td("Τρόπος Πληρωμής:").parent()!!
            row.after(row.outerHtml())
        }
        val receipt = parse(several)
        assertThat(receipt.payments).isEmpty()
        assertThat(receipt.unknownFields)
            .isEqualTo(mapOf("payment_label.POS / e-POS" to "POS / e-POS"))
        val none = changed { it.span("Πληροφορίες").text("Άλλο") }
        assertThat(parse(none).payments).isEmpty()
    }

    // --- Sanitizing -----------------------------------------------------------------------------

    @Test
    fun `sanitizing fakes the buyer, remarks, card details, authentication code and token`() {
        val code = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        val access = "aB12cD34eF56gH78iJ90kL12mN34oP56"
        val page = changed { document ->
            document.td("Επωνυμία:").nextElementSibling()!!.text("Γιώργος Παππάς")
            document.td("Τρόπος Πληρωμής:").parent()!!
                .after("<tr><td>Τόπος Παράδοσης:</td><td>Οδός Πελάτη 12</td></tr>")
            document.selectFirst("td[colspan]")!!.text("Σχόλιο 6912345678")
            document.li("Μοναδική Ταυτότητα Πληρωμής").nextElementSibling()!!.text("98765432")
            document.li("Υπογραφή παρόχου:").nextElementSibling()!!.text("MEUCIQabcdefghijklmnop==")
            document.li("Συμβολοσειρά Αυθεντικοποίησης Παρόχου").nextElementSibling()!!
                .text(code)
            document.select("button").first()!!
                .attr("onclick", "printPage('/invoice_print.php?authentication_code=$code')")
            document.body().appendChild(Comment(" /invoice.php?authentication_code=$code "))
            document.head().appendElement("meta")
                .attr("property", "og:url").attr("content", "https://www.eskap.gr/invoice/$access")
        }
        val result = ESKAP.sanitize(page)
        for (secret in listOf(
            code,
            access,
            "Γιώργος Παππάς",
            "Οδός Πελάτη",
            "6912345678",
            "98765432",
            "MEUCIQ",
        )) {
            assertThat(result.html).doesNotContain(secret)
        }
        for (kept in listOf("POS / e-POS", "14/12/2026 18:04:42", "24,86€", "0,00€", "998682076")) {
            assertThat(result.html).contains(kept)
        }
        assertThat(result.replaced).isEqualTo(
            mapOf(
                "script" to 1,
                "party" to 1,
                "info" to 2,
                "authentication_code" to 1,
                "card_transaction" to 2,
                "token" to 1,
            ),
        )
        assertThat(ESKAP.sanitize(result.html).replaced).isEmpty()
        // The faked page still reads.
        assertThat(parse(result.html).totals.gross.toPlainString()).isEqualTo("24.86")
    }

    @Test
    fun `sanitizing removes the QR image and an authentication code in any link`() {
        // The QR image encodes the receipt link, a credential; the print view's address opens it.
        val qr = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4"
        val code = "0123456789abcdef0123456789ABCDEF01234567"
        val page = changed { document ->
            document.selectFirst("img[alt=qrcode]")!!.attr("src", qr)
            document.body().appendElement("a")
                .attr("href", "/invoice_print.php?authentication_code=$code").text("Εκτύπωση")
        }
        val result = ESKAP.sanitize(page)
        assertThat(result.html).doesNotContain("iVBORw0KGgo")
        assertThat(result.html).doesNotContain(code)
        assertThat(result.html).contains("authentication_code=${"0".repeat(10)}XXXXXX")
        // The logo is no one's and stays.
        assertThat(result.html).contains("/assets/v2/img/eskap_logo_eng.png")
        assertThat(result.replaced)
            .isEqualTo(mapOf("image" to 1, "authentication_code" to 1))
        assertThat(ESKAP.sanitize(result.html).replaced).isEmpty()
    }

    @Test
    fun `sanitizing fakes values in layouts not seen, and removes comments`() {
        val page = changed { document ->
            val buyer = document.td("Επωνυμία:").parents().first { it.hasClass("border") }
            buyer.appendElement("p").text("ΑΦΜ 123456789, Οδός Πελάτη 5")
            // A row of another shape: every cell is faked, none taken for a label.
            document.td("Επωνυμία:").parent()!!.after(
                "<tr><td>Παππάς Α.Ε.</td><td>Αθήνα</td><td>Οδός Πελάτη 8</td></tr>",
            )
            val info = document.td("Τρόπος Πληρωμής:").parents().first { it.hasClass("border") }
            info.appendElement("div").text("Παράδοση: Οδός Πελάτη 7")
            val card = document.li("Αξία").parents().first { it.hasClass("border") }
            card.appendElement("li").text("Κάρτα 4111")
            document.body().appendChild(Comment(" <td>Οδός Πελάτη 9</td> "))
        }
        val result = ESKAP.sanitize(page)
        for (secret in listOf("123456789", "Οδός Πελάτη", "Παππάς", "Αθήνα", "4111")) {
            assertThat(result.html).doesNotContain(secret)
        }
        assertThat(result.html).doesNotContain("<!--")
        for (kept in listOf("Επωνυμία:", "Στοιχεία Συναλλασσόμενου", "POS / e-POS", "Φιλοδώρημα")) {
            assertThat(result.html).contains(kept)
        }
        assertThat(result.replaced)
            .isEqualTo(mapOf("party" to 4, "info" to 1, "card_transaction" to 1))
        assertThat(ESKAP.sanitize(result.html).replaced).isEmpty()
    }
}
