package io.eksoda.engine.providers.s1ecos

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
import io.eksoda.engine.TestData
import io.eksoda.engine.UnsupportedUrlFormat
import io.eksoda.engine.mydata.NEGATIVE_VALUES_LINE_TYPE
import io.eksoda.engine.providers.REGISTRY
import io.eksoda.engine.providers.impact.FAKE_AUTHENTICATION
import io.eksoda.engine.providers.impact.FAKE_GUID
import io.eksoda.engine.providers.impact.Labels
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class S1ecosTest {
    private val page = TestData.fixtures.resolve("s1ecos/sephora_5_lines.html").readText()

    /** The QR's link and the /p/ link the page prints, for the same receipt. */
    private val viewLink =
        "https://einvoice.s1ecos.gr/v/EL094395700-000000000-$FAKE_AUTHENTICATION-$FAKE_GUID"
    private val pageLink = "https://einvoice.s1ecos.gr/p/EL094395700/" +
        "ED23F321F2052E734795A902F931E905155B01C7/$FAKE_GUID"

    private fun parse(link: String) = REGISTRY.resolveUrl(link).let { (provider, identity) ->
        provider.parseHtml(page, identity)
    }

    @Test
    fun `both link forms are recognized and canonicalized`() {
        val (provider, view) = REGISTRY.resolveUrl(
            "https://EINVOICE.s1ecos.gr:443/v/el094395700-000000000-" +
                "${FAKE_AUTHENTICATION.lowercase()}-${FAKE_GUID.lowercase()}/",
        )
        assertThat(provider.code).isEqualTo(PROVIDER_CODE)
        assertThat(view.canonicalUrl).isEqualTo(viewLink)
        assertThat(view.issuerVat).isEqualTo("094395700")
        assertThat(view.uid).isNull()

        val (_, printed) = REGISTRY.resolveUrl(pageLink)
        assertThat(printed.canonicalUrl).isEqualTo(pageLink)
        assertThat(printed.uid).isEqualTo("ED23F321F2052E734795A902F931E905155B01C7")
    }

    @Test
    fun `a link with the page title glued to its GUID is the receipt's link`() {
        // Either form: the platform shares a QR link with the title too (seen on Impact).
        for (link in listOf(pageLink, viewLink)) {
            val glued = link + "EL094395700_2026-12-09_ΑΛΠ1_1"
            assertThat(REGISTRY.resolveUrl(glued).second.canonicalUrl, name = link).isEqualTo(link)
            assertThat(parse(glued).totals.gross.toPlainString(), name = link).isEqualTo("135.90")
            // Another issuer's title is not a receipt link.
            assertFailure { REGISTRY.resolveUrl(link + "EL000000001_2026-12-09_ΑΛΠ1_1") }
                .isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    @Test
    fun `other paths are not receipt links`() {
        for (link in listOf(
            "$viewLink?x=1",
            viewLink.replace("/v/EL", "/v/XX"),
            viewLink.replace("-$FAKE_GUID", ""),
            "https://einvoice.s1ecos.gr/",
        )) {
            assertFailure { REGISTRY.resolveUrl(link) }.isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    @Test
    fun `either link reads the receipt`() {
        for (link in listOf(viewLink, pageLink)) {
            val receipt = parse(link)
            assertThat(receipt.providerCode).isEqualTo(PROVIDER_CODE)
            assertThat(receipt.parserVersion).isEqualTo(PARSER_VERSION)
            assertThat(receipt.identity.uid).isEqualTo("A315DCE215C219554E83637222BBF06B433AEEFE")
            assertThat(receipt.totals.gross.toPlainString()).isEqualTo("135.90")
        }
    }

    @Test
    fun `a link with another access GUID or document id is refused`() {
        for (link in listOf(
            viewLink.replace(FAKE_GUID, "1".repeat(32)),
            pageLink.replace(FAKE_GUID, "1".repeat(32)),
            pageLink.replace("ED23F321", "ED23F322"),
        )) {
            assertFailure { parse(link) }.isInstanceOf<InconsistentSource>()
        }
    }

    @Test
    fun `a QR link is refused when the page does not print its link`() {
        val unlinked = page.replace(
            "Url με το οποίο ο λήπτης του παραστατικού θα μπορεί να το λαμβάνει",
            "Άλλο πεδίο",
        )
        val (provider, identity) = REGISTRY.resolveUrl(viewLink)
        assertFailure { provider.parseHtml(unlinked, identity) }
            .isInstanceOf<InconsistentSource>()
    }

    /** An invoice whose discount line is of myDATA line type 7 (issue 52). */
    private val discountPage =
        TestData.fixtures.resolve("s1ecos/nespresso_2_lines_discount.html").readText()
    private val discountLink = "https://einvoice.s1ecos.gr/p/EL997669880/" +
        "C282E3031BBED26007C05AD252B87741521D6F38/$FAKE_GUID"

    private fun parseDiscount(page: String = discountPage) =
        REGISTRY.resolveUrl(discountLink).let { (provider, identity) ->
            provider.parseHtml(page, identity)
        }

    /** The tax view's discount line, as printed: amounts without their sign. */
    private val taxDiscountNet = ">4,42<"

    @Test
    fun `a negative-values line is negative though the tax view prints it unsigned`() {
        assertThat(discountPage).contains(taxDiscountNet)
        val receipt = parseDiscount()
        val discount = receipt.lines[1]
        assertThat(discount.lineTypeCode).isEqualTo(NEGATIVE_VALUES_LINE_TYPE)
        assertThat(discount.net?.toPlainString()).isEqualTo("-4.42")
        assertThat(discount.vat?.toPlainString()).isEqualTo("-0.58")
        assertThat(discount.gross.toPlainString()).isEqualTo("-5.00")
        assertThat(discount.quantity?.toPlainString()).isEqualTo("1")
        assertThat(discount.raw["tax.net"]).isEqualTo("4,42")
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("45.00")
    }

    @Test
    fun `without its line type the unsigned line disagrees with the commercial view`() {
        // The failure reported in issue 52, before line type 7 was read.
        val untyped = discountPage.replaceSecondLineType("7", "0")
        assertFailure { parseDiscount(untyped) }
            .isInstanceOf<InconsistentSource>()
            .hasMessage(
                "inconsistent_source: line 2 net differs between the commercial and tax views",
            )
    }

    @Test
    fun `a negative-values line printed with another amount is still refused`() {
        val changed = discountPage.replace(taxDiscountNet, ">4,43<")
        assertFailure { parseDiscount(changed) }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `a negative-values line printed with its sign is read the same`() {
        // A later page may print the sign the line type stands for: it is not applied twice.
        val signed = discountPage.replace(taxDiscountNet, ">-4,42<")
        val receipt = parseDiscount(signed)
        val discount = receipt.lines[1]
        assertThat(discount.raw["tax.net"]).isEqualTo("-4,42")
        assertThat(discount.net?.toPlainString()).isEqualTo("-4.42")
        assertThat(discount.vat?.toPlainString()).isEqualTo("-0.58")
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("45.00")
    }

    /** The delivery note of the same order (issue 52): no amounts in its commercial view. */
    private val deliveryNote =
        TestData.fixtures.resolve("s1ecos/nespresso_delivery_note.html").readText()
    private val deliveryNoteLink = "https://einvoice.s1ecos.gr/p/EL997669880/" +
        "85C524D38D44FD30A5DC09E504DC9D66A8F42711/$FAKE_GUID"

    private fun parseDeliveryNote(link: String = deliveryNoteLink, page: String = deliveryNote) =
        REGISTRY.resolveUrl(link).let { (provider, identity) -> provider.parseHtml(page, identity) }

    @Test
    fun `a delivery note is not a purchase`() {
        assertFailure { parseDeliveryNote() }
            .isInstanceOf<NotAPurchase>()
            .hasMessage("not_a_purchase: document type 9.3")
    }

    @Test
    fun `a delivery note is checked to be the linked document first`() {
        // Another receipt's page is inconsistent, whatever its type.
        val otherGuid = deliveryNoteLink.replace(FAKE_GUID, "1".repeat(32))
        assertFailure { parseDeliveryNote(link = otherGuid) }.isInstanceOf<InconsistentSource>()
        // Read as any other type, its missing amounts are a format change, as reported.
        val asInvoice = deliveryNote.replace(">9.3<", ">1.1<")
        assertFailure { parseDeliveryNote(page = asInvoice) }
            .isInstanceOf<FormatChanged>()
            .hasMessage("provider_format_changed: missing required field line 1 total")
    }

    @Test
    fun `sanitizing keeps the carrier, a business, and fakes the buyer`() {
        assertThat(deliveryNote).contains("SKROUTZ DELIVERY SERVICES SINGLE MEMBER")
        assertThat(deliveryNote).contains("<title>EL997669880_EL000000000_")
        assertThat(S1ECOS.sanitize(deliveryNote).replaced).isEmpty()
    }

    @Test
    fun `a related party that is not the named carrier is faked like the buyer`() {
        val carrier = "SKROUTZ DELIVERY SERVICES SINGLE MEMBER"
        val document = Jsoup.parse(deliveryNote)
        // No carrier named in the commercial view: the party may be a person.
        document.select(Labels.COMMERCIAL_CARRIER).remove()
        val party = document.select(".InvoicesDocDetailed table.Party")
            .first { it.selectFirst("h3")?.text() == Labels.RELATED_ENTITIES_PARTY_TITLE }
        // Its city, unlike the issuer's, so the check after sanitizing can tell them apart.
        val city = party.select("tr").map { it.children() }
            .single { it.size == 2 && it[0].text() == "Πόλη" }
        city[1].text("ΠΕΙΡΑΙΑΣ")
        val page = document.outerHtml()
        assertThat(page).contains(carrier)

        val result = S1ECOS.sanitize(page)
        for (value in listOf(carrier, "801238128", "ΠΕΙΡΑΙΑΣ")) {
            assertThat(result.html, name = value).doesNotContain(value)
        }
        // Only that party was left to fake: the buyer was faked before.
        assertThat(result.replaced.keys).isEqualTo(setOf("counterparty"))
    }

    @Test
    fun `the customer's order number is faked wherever the page repeats it`() {
        val document = Jsoup.parse(deliveryNote)
        document.selectFirst(".field-OrderNumber .value")!!.text("12345678")
        document.selectFirst("div.invoice")!!.attr("id", "EL997669880-12345678-1")
        val result = S1ECOS.sanitize(document.outerHtml())
        assertThat(result.html).doesNotContain("12345678")
        assertThat(result.html).contains("id=\"EL997669880-00000000-1\"")
        assertThat(result.replaced).isEqualTo(mapOf("order" to 1))
    }

    /** Replaces the tax view's line type of the discount line, the only line of type 7. */
    private fun String.replaceSecondLineType(from: String, to: String): String {
        val document = Jsoup.parse(this)
        val cell = document.select(".InvoicesDocDetailed tr").map { it.children() }
            .filter { it.size == 2 && it[1].text() == from }
            .single { Labels.TAX_LINE[it[0].text()] == "line_type_code" }[1]
        cell.text(to)
        return document.outerHtml()
    }

    @Test
    fun `a page printing an Impact link is not this receipt`() {
        val impact = page.replace(
            "https://einvoice.s1ecos.gr/p/",
            "https://einvoice.impact.gr/p/",
        )
        val (provider, identity) = REGISTRY.resolveUrl(viewLink)
        assertFailure { provider.parseHtml(impact, identity) }.isInstanceOf<InconsistentSource>()
    }
}
