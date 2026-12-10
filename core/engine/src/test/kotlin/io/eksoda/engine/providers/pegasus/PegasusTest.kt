package io.eksoda.engine.providers.pegasus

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
import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Document
import org.junit.jupiter.api.Test

class PegasusTest {
    private val fixtures = TestData.fixtures.resolve("pegasus")
    private val page = fixtures.resolve("eshop_1_line.html").readText()
    private val token = "0".repeat(29)
    private val link = "https://e-invoicing.pegcloud.io/d/$token"

    private fun parse(html: String = page, url: String = link): CanonicalReceipt =
        REGISTRY.resolveUrl(url).let { (provider, identity) -> provider.parseHtml(html, identity) }

    /** The fixture changed with Jsoup ([change] edits its document). */
    private fun changed(change: (Document) -> Unit): String =
        Jsoup.parse(page).also(change).outerHtml()

    private fun Document.invoice() = checkNotNull(selectFirst(INVOICE))

    // --- URLs -----------------------------------------------------------------------------------

    @Test
    fun `the QR link is recognized and canonicalized`() {
        val mixed = "aB12cD34eF56gH78iJ90kL12mN345"
        val (provider, identity) =
            REGISTRY.resolveUrl("https://E-Invoicing.PegCloud.io:443/d/$mixed/")
        assertThat(provider.code).isEqualTo(PROVIDER_CODE)
        assertThat(identity.canonicalUrl)
            .isEqualTo("https://e-invoicing.pegcloud.io/d/AB12CD34EF56GH78IJ90KL12MN345")
        assertThat(identity.identity).isEqualTo("pegasus:AB12CD34EF56GH78IJ90KL12MN345")
        assertThat(identity.issuerVat).isNull()
        assertThat(identity.uid).isNull()
    }

    @Test
    fun `other addresses are not receipt links`() {
        for (url in listOf(
            "$link?lang=en",
            "https://e-invoicing.pegcloud.io/d/${"0".repeat(28)}",
            "https://e-invoicing.pegcloud.io/d/${"0".repeat(30)}",
            "https://e-invoicing.pegcloud.io/d/${"0".repeat(28)}-",
            "https://e-invoicing.pegcloud.io/x/$token",
            "https://e-invoicing.pegcloud.io/d/$token/x",
            "https://e-invoicing.pegcloud.io/",
        )) {
            assertFailure { REGISTRY.resolveUrl(url) }
                .isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    // --- Parsing --------------------------------------------------------------------------------

    @Test
    fun `the receipt is read`() {
        val receipt = parse()
        assertThat(receipt.providerCode).isEqualTo(PROVIDER_CODE)
        assertThat(receipt.parserVersion).isEqualTo(PARSER_VERSION)
        assertThat(receipt.identity.uid).isEqualTo("DDBF73BCFD8279FB44D997C2D25F716315576E8F")
        assertThat(receipt.identity.mark).isEqualTo("400016303295578")
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("59.47")
        assertThat(receipt.document.issuedAt.toString()).isEqualTo("2026-12-08T00:05+02:00")
        assertThat(receipt.payments.single().method).isEqualTo(PaymentMethod.BANK)
    }

    @Test
    fun `an unknown token answers the search page`() {
        val missing = fixtures.resolve("not_found.html").readText()
        assertFailure { parse(missing) }.isInstanceOf<ReceiptNotFound>()
    }

    @Test
    fun `a page that is neither a receipt nor the search page is a format change`() {
        assertFailure { parse("<html><body>maintenance</body></html>") }
            .isInstanceOf<FormatChanged>()
    }

    @Test
    fun `a cancelled document is not a purchase`() {
        val cancelled = changed { document ->
            document.select("small").first { it.text() == "Το δελτίο έχει ακυρωθεί" }
                .parents().forEach { it.removeClass("d-none") }
        }
        assertFailure { parse(cancelled) }
            .isInstanceOf<NotAPurchase>()
            .hasMessage("not_a_purchase: Pegasus marks the document as cancelled")
    }

    @Test
    fun `a line the mobile view prints otherwise is refused`() {
        val differs = changed { document ->
            document.select("div.d-md-none div.col-7").last()!!.text("59,48")
        }
        assertFailure { parse(differs) }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `a line without a readable mobile view is a format change`() {
        val cases = mapOf<String, (Document) -> Unit>(
            "line 1 has no mobile view" to { it.select("div.d-md-none").remove() },
            "line 1 mobile view is not readable" to {
                it.select("div.d-md-none div.col-7").last()!!.remove()
            },
            "line 1 mobile view has other fields" to {
                it.select("div.d-md-none div.col-5 strong").last()!!.text("Άλλο")
            },
            "line 1 has other columns" to {
                it.select("div.d-md-flex.mt-2 > div").last()!!.remove()
            },
        )
        for ((message, change) in cases) {
            assertFailure { parse(changed(change)) }
                .isInstanceOf<FormatChanged>()
                .hasMessage("provider_format_changed: $message")
        }
    }

    @Test
    fun `missing blocks are format changes`() {
        val cases = mapOf<String, (Document) -> Unit>(
            "no document header" to {
                it.select("strong").first { s -> s.text() == "08/12/2026 00:05" }.text("08/12")
            },
            "missing required field issuer VAT" to {
                it.select("div.mb-1").first { d -> d.text().startsWith("ΑΦΜ") }.text("ΔΟΥ: Χ")
            },
            "no lines table" to { it.select("strong").first { s -> s.text() == "ΜΜ" }.text("X") },
            "no lines" to { it.select("div.d-md-flex.mt-2, div.d-md-none").remove() },
            "no totals" to { it.invoice().select("b").remove() },
            "missing required field total" to { it.invoice().select("b").last()!!.text("Άλλο") },
            "missing required field UID" to {
                it.select("div.col").first { d -> d.text().startsWith("Αναγνωριστικό") }.remove()
            },
            "missing required field number" to {
                it.select("strong").first { s -> s.text().startsWith("Σειρά") }.text("Σειρά: K")
            },
            "the VAT breakdown has other columns" to {
                it.select("strong").first { s -> s.text() == "Καθαρή Αξία" }.text("Άλλο")
            },
            "a VAT breakdown row is not readable" to {
                it.select("div.col-4").last()!!.remove()
            },
            "payment is not readable" to { it.select("u").first()!!.text("Μετρητά") },
        )
        for ((message, change) in cases) {
            assertFailure { parse(changed(change)) }
                .isInstanceOf<FormatChanged>()
                .hasMessage("provider_format_changed: $message")
        }
    }

    @Test
    fun `an impossible issue date or time is a format change`() {
        for (issued in listOf("31/02/2026 00:05", "08/12/2026 25:05")) {
            val page = changed { document ->
                document.select("strong").first { it.text() == "08/12/2026 00:05" }.text(issued)
            }
            assertFailure { parse(page) }.isInstanceOf<FormatChanged>()
        }
    }

    @Test
    fun `optional parts may be missing or unknown`() {
        val page = changed { document ->
            document.select("strong").first { it.text().startsWith("Σειρά") }
                .text("Σειρά: Αριθμός: 241575")
            document.select("div.mb-1").first { it.text().startsWith("Παναγή") }
                .text("Παναγή Τσαλδάρη 201, Καλλιθέα")
            document.selectFirst("u")!!.text("Κουπόνι 59,47")
            document.select("span").first { it.text() == "Κωδικός Είδους:" }.parent()!!
                .after("<div class=\"col-12\"><span>Παρτίδα:</span> <span>A1</span></div>")
            document.select("strong").first { it.text() == "Ανάλυση ανά Κατηγορία ΦΠΑ" }
                .text("Άλλο")
        }
        val receipt = parse(page)
        assertThat(receipt.document.series).isNull()
        assertThat(receipt.document.formattedNumber).isEqualTo("241575")
        assertThat(receipt.branch?.address?.street).isEqualTo("Παναγή Τσαλδάρη 201, Καλλιθέα")
        assertThat(receipt.branch?.address?.postalCode).isNull()
        assertThat(receipt.payments.single().method).isNull()
        assertThat(receipt.vatBreakdown).isEmpty()
        assertThat(receipt.unknownFields).isEqualTo(
            mapOf("payment_label.Κουπόνι" to "Κουπόνι", "line1.Παρτίδα" to "A1"),
        )
    }

    @Test
    fun `a cancellation note that goes on still marks the document cancelled`() {
        val cancelled = changed { document ->
            val note = document.select("small").first { it.text() == "Το δελτίο έχει ακυρωθεί" }
            note.text("Το δελτίο έχει ακυρωθεί με ΜΑΡΚ 400000000000001")
            note.parents().forEach { it.removeClass("d-none") }
        }
        assertFailure { parse(cancelled) }.isInstanceOf<NotAPurchase>()
    }

    @Test
    fun `a delivery note labeled with its abbreviation is not a purchase`() {
        val note = changed { document ->
            document.select("strong").first { it.text() == "Απόδειξη Λιανικής Πώλησης (ΑΛΠ)" }
                .text("Δελτίο Αποστολής (ΔΑ)")
        }
        assertFailure { parse(note) }
            .isInstanceOf<NotAPurchase>()
            .hasMessage("not_a_purchase: document type 9.3")
    }

    @Test
    fun `an issuer block without its name or VAT line is a format change`() {
        val cases = mapOf<String, (Document) -> Unit>(
            // The VAT number in the block, but not on one of its lines.
            "missing required field issuer VAT" to { document ->
                val line = document.select("div.mb-1").first { it.text().startsWith("ΑΦΜ") }
                line.after("<span>ΑΦΜ: 800152255</span>")
                line.remove()
            },
            // The phone line first: no name.
            "missing required field issuer name" to { document ->
                document.select("div.mb-1").first { it.text().startsWith("ΛΙΘΟΞΟΟΥ") }.remove()
                document.select("div.mb-1").first { it.text().startsWith("Παναγή") }.remove()
            },
        )
        for ((message, change) in cases) {
            assertFailure { parse(changed(change)) }
                .isInstanceOf<FormatChanged>()
                .hasMessage("provider_format_changed: $message")
        }
    }

    @Test
    fun `a phone line without a colon is not the issuer's address`() {
        val page = changed { document ->
            document.select("div.mb-1").first { it.text().startsWith("Παναγή") }.remove()
            document.select("div.mb-1").first { it.text().startsWith("Τηλ.") }
                .text("Τηλ. 2100000000")
        }
        val receipt = parse(page)
        assertThat(receipt.branch).isNull()
        assertThat(receipt.issuer.gemiNumber).isNull()
    }

    @Test
    fun `every details row under a line is read`() {
        val page = changed { document ->
            val details = document.select("span").first { it.text() == "Κωδικός Είδους:" }
                .parent()!!.parent()!!
            details.after(
                "<div class=\"row\"><div class=\"col-12\"><span>Παρτίδα:</span> <span>A1</span>" +
                    "</div></div><div class=\"row\"></div>",
            )
        }
        val line = parse(page).lines.single()
        assertThat(line.merchantProductCode).isEqualTo("847299")
        assertThat(parse(page).unknownFields).isEqualTo(mapOf("line1.Παρτίδα" to "A1"))
    }

    // --- Sanitizing -----------------------------------------------------------------------------

    @Test
    fun `sanitizing fakes payment details next to the method and amount`() {
        val page = changed { document ->
            document.selectFirst("u")!!.after(" Αρ. συναλλαγής 9876543210")
        }
        val result = PEGASUS.sanitize(page)
        assertThat(result.html).doesNotContain("9876543210")
        assertThat(result.html).contains("<u>Επαγ. Λογαριασμός Πληρωμών Ημεδαπής 59,47</u>")
        assertThat(result.replaced).isEqualTo(mapOf("payment_details" to 1))
        assertThat(PEGASUS.sanitize(result.html).replaced).isEmpty()
    }

    @Test
    fun `sanitizing fakes a signature of another case or length`() {
        val signature = "a1b2c3d4e5f60718293a4b5c6d7e8f90123456789abcdef0"
        val page = changed { document ->
            document.select("span").first { it.text().startsWith("Υπογραφή") }
                .text("Υπογραφή: $signature")
        }
        val result = PEGASUS.sanitize(page)
        assertThat(result.html).doesNotContain(signature)
        assertThat(result.replaced).isEqualTo(mapOf("signature" to 1))
        assertThat(PEGASUS.sanitize(result.html).replaced).isEmpty()
    }

    @Test
    fun `sanitizing fakes a buyer block and payment details, and keeps the movement details`() {
        val page = changed { document ->
            val loading = document.select("strong").first { it.text() == "Στοιχεία Φόρτωσης" }
            loading.text("Στοιχεία Πελάτη")
            loading.parent()!!.parent()!!.select("div.col-md-8").first()!!.text("Γιώργος Παππάς")
            document.selectFirst("u")!!.parent()!!
                .after("<div class=\"col-12\"><small>Αρ. συναλλαγής 9876543210</small></div>")
        }
        val result = PEGASUS.sanitize(page)
        assertThat(result.html).doesNotContain("Γιώργος Παππάς")
        assertThat(result.html).doesNotContain("9876543210")
        assertThat(result.html).contains("Σκοπός Διακίνησης")
        assertThat(result.html).contains("Πώληση")
        assertThat(result.replaced).isEqualTo(mapOf("party" to 1, "payment_details" to 1))
        // The faked page still reads.
        assertThat(parse(result.html).totals.gross.toPlainString()).isEqualTo("59.47")
    }

    @Test
    fun `sanitizing replaces the signature, the images, handlers and comments`() {
        val signature = "A1B2C3D4E5F60718293A4B5C6D7E8F9012345678"
        val page = changed { document ->
            document.select("span").first { it.text().startsWith("Υπογραφή") }
                .text("Υπογραφή: $signature")
            document.selectFirst("#print-btn")!!.attr("onclick", "invoice_print_pdf('$signature')")
            document.selectFirst("img")!!.attr("src", "data:image/png;base64,AAAA")
            document.invoice().appendChild(Comment("ΚΡΥΦΗ ΔΙΕΥΘΥΝΣΗ 1"))
        }
        val result = PEGASUS.sanitize(page)
        assertThat(result.html).doesNotContain(signature)
        assertThat(result.html).doesNotContain("base64")
        assertThat(result.html).doesNotContain("ΚΡΥΦΗ ΔΙΕΥΘΥΝΣΗ")
        assertThat(result.replaced)
            .isEqualTo(mapOf("image" to 1, "script" to 1, "signature" to 1))
    }
}
