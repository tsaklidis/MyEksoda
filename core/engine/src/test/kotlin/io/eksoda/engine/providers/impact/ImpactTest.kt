package io.eksoda.engine.providers.impact

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.TestData
import io.eksoda.engine.UnsupportedUrlFormat
import io.eksoda.engine.canonical.PriceBasis
import io.eksoda.engine.providers.REGISTRY
import io.eksoda.engine.validation.validate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class ImpactTest {
    private val directory = TestData.fixtures.resolve("impact")

    /** The identity of the link in fixture [name]'s meta file. */
    private fun identityOf(name: String) = REGISTRY.resolveUrl(
        Json.parseToJsonElement(directory.resolve("$name.meta.json").readText())
            .jsonObject.getValue("url").jsonPrimitive.content,
    ).second

    /** A receipt whose link id (2755C3…) is not its myDATA UID (7E7DCA…). */
    private val ownId = directory.resolve("kogimou_3_lines.html").readText()
    private val identity = identityOf("kogimou_3_lines")

    /** Line 7 is 1.918 kg × 7.69 = 14.75 with 7.38 off (50%), paid 7.37. */
    private val discounted = directory.resolve("mymarket_7_lines_discount.html").readText()
    private val discountedIdentity = identityOf("mymarket_7_lines_discount")

    /** Line 7's discount cell. */
    private val discountCell = "<span class=\"value\"> 7,38 </span> </span> </span></td>"

    @Test
    fun `a line discount is read, and the value before it is the total plus the discount`() {
        val receipt = parseHtml(discounted, discountedIdentity)
        val line = receipt.lines.single { it.lineNumber == 7 }
        assertThat(line.discount?.toPlainString()).isEqualTo("7.38")
        assertThat(line.grossBeforeDiscount?.toPlainString()).isEqualTo("14.75")
        assertThat(line.gross.toPlainString()).isEqualTo("7.37")
        // A line without a discount prints an empty cell.
        assertThat(receipt.lines.first().discount).isNull()
        assertThat(receipt.lines.first().grossBeforeDiscount).isNull()
        assertThat(receipt.totals.discount?.toPlainString()).isEqualTo("7.38")
        // Quantity × unit price now meets the value before the discount.
        assertThat(validate(receipt)).isEmpty()
    }

    @Test
    fun `a line discount that explains neither the unit price nor the total is a warning`() {
        assertThat(discounted).contains(discountCell)
        val page = discounted.replace(discountCell, discountCell.replace("7,38", "3,00"))
        val issues = validate(parseHtml(page, discountedIdentity))
        assertThat(issues.map { listOf(it.code, it.lineNumber, it.expected, it.actual) })
            .containsExactly(
                // 14.75 before the discount, but 7.37 + 3.00 = 10.37.
                listOf("unit_price_mismatch", 7, "14.75", "10.37"),
                // The summary still prints 7.38 off.
                listOf("line_discounts_mismatch", null, "3.00", "7.38"),
            )
    }

    @Test
    fun `a line discount that is not an amount in euros is reported, and the import goes on`() {
        // Negative, a percentage, text: a layout not seen yet. Zero: no discount.
        val cases = listOf("-7,38" to "-7,38", "50%" to "50%", "-" to "-", "0,00" to null)
        for ((printed, drift) in cases) {
            val page = discounted.replace(discountCell, discountCell.replace("7,38", printed))
            val receipt = parseHtml(page, discountedIdentity)
            val line = receipt.lines.single { it.lineNumber == 7 }
            assertThat(line.discount, name = printed).isNull()
            assertThat(line.grossBeforeDiscount, name = printed).isNull()
            assertThat(receipt.unknownFields["commercial.line.Amount"], name = printed)
                .isEqualTo(drift)
            // An unreadable discount is one warning: the unit price and the discount total it
            // would throw off are not checked. Zero leaves the unit price unexplained.
            val expected = if (drift != null) {
                listOf("discount_unreadable" to null)
            } else {
                listOf("unit_price_mismatch" to 7)
            }
            assertThat(validate(receipt).map { it.code to it.lineNumber }, name = printed)
                .isEqualTo(expected)
        }
    }

    @Test
    fun `a zero discount total is no discount, and an unreadable one is reported`() {
        val total = "<td class=\"value\">7,38</td>"
        assertThat(discounted).contains(total)
        fun printing(value: String) =
            parseHtml(discounted.replace(total, total.replace("7,38", value)), discountedIdentity)
        val zero = printing("0,00")
        assertThat(zero.totals.discount).isNull()
        assertThat(zero.unknownFields).isEmpty()
        assertThat(zero.notices).isEmpty()
        val text = printing("n/a")
        assertThat(text.totals.discount).isNull()
        assertThat(text.unknownFields)
            .isEqualTo(mapOf("commercial.summary.TotalAllowances" to "n/a"))
        assertThat(validate(text).map { it.code }).isEqualTo(listOf("discount_unreadable"))
    }

    @Test
    fun `a link id that is not the UID is accepted when the page prints that link`() {
        val receipt = parseHtml(ownId, identity)
        assertThat(identity.uid).isEqualTo("2755C3A08459698199D6E9ED8417127F681845AE")
        assertThat(receipt.identity.uid).isEqualTo("7E7DCAFD80708F40AD96C286483E14849B9DC564")
    }

    @Test
    fun `a link id that is not the UID is refused when the page does not print the link`() {
        val unlinked = ownId.replace(
            "Url με το οποίο ο λήπτης του παραστατικού θα μπορεί να το λαμβάνει",
            "Άλλο πεδίο",
        )
        assertFailure { parseHtml(unlinked, identity) }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `a page that prints another link is refused`() {
        val other = ownId.replace("/" + FAKE_GUID, "/" + "1".repeat(32))
        assertFailure { parseHtml(other, identity) }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `the printed link is compared in its canonical form`() {
        val printed = "https://einvoice.impact.gr/p/EL801810254/" +
            "2755C3A08459698199D6E9ED8417127F681845AE/$FAKE_GUID"
        assertThat(ownId).contains(printed)
        // Host case, the default port, hex case and a trailing slash are the same link.
        val equivalent = "https://EINVOICE.impact.gr:443/p/el801810254/" +
            "2755c3a08459698199d6e9ed8417127f681845ae/$FAKE_GUID/"
        assertThat(parseHtml(ownId.replace(printed, equivalent), identity).identity.mark)
            .isEqualTo("400016110662608")
        // A link that does not resolve (another port, another host) is another receipt's.
        for (other in listOf(
            printed.replace("impact.gr/", "impact.gr:8443/"),
            printed.replace("einvoice.impact.gr", "einvoice.impact.gr.example"),
            printed.replace("/p/", "/p%2F"),
        )) {
            assertFailure { parseHtml(ownId.replace(printed, other), identity) }
                .isInstanceOf<InconsistentSource>()
        }
    }

    @Test
    fun `a tip printed before the payment method belongs to that payment`() {
        val payment = parseHtml(ownId, identity).payments.single()
        assertThat(payment.methodLabel).isEqualTo("EPAY A80")
        assertThat(payment.amount.toPlainString()).isEqualTo("22.90")
        // The commercial amount is cross-checked again.
        val amount = "Ποσό Πληρωμής</td>\n               <td class=\"value\">22,90</td>"
        assertThat(ownId).contains(amount)
        val wrongAmount = ownId.replace(amount, amount.replace("22,90", "29,90"))
        assertFailure { parseHtml(wrongAmount, identity) }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `a commercial tip that differs from the tax view is refused`() {
        val tip = "<td class=\"label\">Φιλοδώρημα</td>\n" +
            "               <td class=\"value\">0,00</td>"
        assertThat(ownId).contains(tip)
        val wrongTip = ownId.replace(tip, tip.replace("0,00", "2,00"))
        assertFailure { parseHtml(wrongTip, identity) }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `sanitizing redacts the myDATA QR token wherever it is`() {
        val raw = ownId
            .replace("QRInfo?q=REDACTED", "QRInfo?q=FakeQrTokenXyz%2b456")
            .replace(
                "<fluent-anchor id=\"erpQrBtn\"",
                "<span data-url=\"https://mydatapi.aade.gr/myDATA/TimologioQR/QRInfo?q=" +
                    "FakeQrTokenAbc\">https://mydatapi.aade.gr/myDATA/TimologioQR/QRInfo?q=" +
                    "FakeQrTokenDef</span><fluent-anchor id=\"erpQrBtn\"",
            )
        val result = sanitizeHtml(raw)
        assertThat(result.html).doesNotContain("FakeQrToken")
        assertThat(result.html).contains(
            "<fluent-anchor id=\"erpQrBtn\" href=\"https://mydatapi.aade.gr/myDATA/" +
                "TimologioQR/QRInfo?q=REDACTED\"",
        )
        assertThat(result.replaced["mydata_qr_token"]).isEqualTo(3)
    }

    // --- An e-shop receipt with delivery (observed 2026-11-27) ----------------------------------

    /** 1 × 48.32 before VAT, 24%; the VAT column prints the category's name. */
    private val eshop = directory.resolve("eshop_1_line_net_prices.html").readText()
    private val eshopIdentity = identityOf("eshop_1_line_net_prices")
    private val categoryName = "ΦΠΑ Κανονικός (24/17)%"
    private val taxCategory = "<td b-a2eovsz6vx>Κατηγορία ΦΠΑ</td>\n" +
        "                <td b-a2eovsz6vx>1</td>"

    /** The page with the buyer's name and address (faked in the fixture) as a buyer's would be. */
    private val eshopWithBuyer = eshop
        .replace(">XXXXXXXX XXXXXXXXX<", ">ΟΝΟΜΑ ΠΕΛΑΤΗ<")
        .replace("XXXXX XXXXXX", "ΟΔΟΣ ΠΕΛΑΤΗ")
        .replace(">XXXXXX<", ">ΠΟΛΗΠΕΛΑΤΗ<")
    private val buyer = listOf("ΟΝΟΜΑ ΠΕΛΑΤΗ", "ΟΔΟΣ ΠΕΛΑΤΗ", "ΠΟΛΗΠΕΛΑΤΗ")

    @Test
    fun `the VAT column may print the category's name with its mainland and island rates`() {
        assertThat(eshop).contains(categoryName)
        val line = parseHtml(eshop, eshopIdentity).lines.single()
        assertThat(line.vatRate?.toPlainString()).isEqualTo("24")
        assertThat(line.vatCategoryCode).isEqualTo("1")
        // The plain rate, as other merchants print it, is read the same way.
        val plain = eshop.replace(categoryName, "24")
        assertThat(parseHtml(plain, eshopIdentity).lines.single().vatRate?.toPlainString())
            .isEqualTo("24")
    }

    @Test
    fun `a VAT column naming other rates than the tax view's category is refused`() {
        for (other in listOf("ΦΠΑ Μειωμένος (13/9)%", "13")) {
            val page = eshop.replace(categoryName, other)
            assertFailure { parseHtml(page, eshopIdentity) }.isInstanceOf<InconsistentSource>()
        }
        // A name without rates is a layout not seen yet.
        val unnamed = eshop.replace(categoryName, "ΦΠΑ Κανονικός")
        assertFailure { parseHtml(unnamed, eshopIdentity) }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `without a known tax category the VAT column gives the rate only when it names one`() {
        assertThat(eshop).contains(taxCategory)
        val unknown = eshop.replace(taxCategory, taxCategory.replace(">1<", ">99<"))
        // "(24/17)" cannot tell the mainland rate from the island one.
        assertThat(parseHtml(unknown, eshopIdentity).lines.single().vatRate).isNull()
        val plain = unknown.replace(categoryName, "24")
        assertThat(parseHtml(plain, eshopIdentity).lines.single().vatRate?.toPlainString())
            .isEqualTo("24")
    }

    @Test
    fun `unit prices before VAT are read as such, with VAT on other receipts`() {
        val receipt = parseHtml(eshop, eshopIdentity)
        assertThat(receipt.lines.single().unitPriceBasis).isEqualTo(PriceBasis.NET)
        assertThat(validate(receipt)).isEmpty()
        val supermarket = parseHtml(discounted, discountedIdentity)
        assertThat(supermarket.lines.map { it.unitPriceBasis }.toSet())
            .isEqualTo(setOf(PriceBasis.GROSS))
    }

    @Test
    fun `the buyer's address and the delivery address are never read`() {
        for (value in buyer) assertThat(eshopWithBuyer, name = value).contains(value)
        val receipt = parseHtml(eshopWithBuyer, eshopIdentity)
        val json = receipt.toJson().toString()
        for (value in buyer) assertThat(json, name = value).doesNotContain(value)
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("59.92")
        // The issuer's own address and where the goods left from are business data.
        assertThat(receipt.unknownFields["tax.issuer.Οδός"]).isEqualTo("ΚΑΤΣΙΜΙΔΗ")
        assertThat(receipt.unknownFields["tax.header.Οδός"]).isEqualTo("ΚΑΤΣΙΜΙΔΗ 68")
    }

    @Test
    fun `sanitizing replaces the buyer's address and the delivery address in both views`() {
        val result = sanitizeHtml(eshopWithBuyer)
        for (value in buyer) assertThat(result.html, name = value).doesNotContain(value)
        assertThat(result.html).contains("ΚΑΤΣΙΜΙΔΗ 68")
        assertThat(parseHtml(result.html, eshopIdentity).totals.gross.toPlainString())
            .isEqualTo("59.92")
    }

    // --- A pharmacy e-shop receipt (observed 2026-12-10) ---------------------------------------

    /** 3 × 12.07 = 36.21, paid 17.07: no line Total or discount column, 19.14 allowances. */
    private val pharmacy = directory.resolve("pharmacy_1_line_allowances.html").readText()
    private val pharmacyIdentity = identityOf("pharmacy_1_line_allowances")
    private val pharmacyLink = "https://einvoice.impact.gr/p/EL092633016/" +
        "BFD7CF7CDAD7E51406DB3ADFBAC4E76B894D133B/$FAKE_GUID"

    /** The line's "Τελικό" cell and the receipt's allowances cell. */
    private val finalCell =
        "order: 990;  \"> <span class=\"inner\"> <span class=\"value\"> 17,07 </span>"
    private val allowancesCell = "<td class=\"value\">19,14</td>"

    @Test
    fun `a link with the page title glued to its GUID is the receipt's link`() {
        val titles = listOf(
            "EL092633016_2026-12-09_ΑΛΠW1-2_1",
            // Percent-encoded, in another case, with a trailing slash.
            "el092633016_2026-12-09_%CE%91%CE%9B%CE%A0W1-2_1/",
            // An invoice names the buyer after the issuer.
            "EL092633016_EL000000000_2026-12-09_ΤΠΙ1_1",
        )
        for (title in titles) {
            val (provider, identity) = REGISTRY.resolveUrl(pharmacyLink + title)
            assertThat(provider.code, name = title).isEqualTo(PROVIDER_CODE)
            assertThat(identity.canonicalUrl, name = title).isEqualTo(pharmacyLink)
            assertThat(identity.issuerVat, name = title).isEqualTo("092633016")
        }
    }

    @Test
    fun `anything else glued to the GUID is not a receipt link`() {
        val suffixes = listOf(
            // Another issuer's title, a title without its date, any other text.
            "EL000000001_2026-12-09_ΑΛΠW1-2_1",
            "EL092633016_ΑΛΠW1-2_1",
            "EL092633016_2026-12-09_",
            "abc",
            "EL092633016_2026-12-09_A/B",
        )
        for (suffix in suffixes) {
            assertFailure { REGISTRY.resolveUrl(pharmacyLink + suffix) }
                .isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    @Test
    fun `without a Total column the line's final amount is its gross`() {
        assertThat(pharmacy).contains(finalCell)
        val line = parseHtml(pharmacy, pharmacyIdentity).lines.single()
        assertThat(line.gross.toPlainString()).isEqualTo("17.07")
        assertThat(line.net?.toPlainString()).isEqualTo("13.77")
        assertThat(line.vat?.toPlainString()).isEqualTo("3.30")
        // A final amount that is not the net plus the taxes means something not seen yet.
        val other = pharmacy.replace(finalCell, finalCell.replace("17,07", "13,77"))
        assertFailure { parseHtml(other, pharmacyIdentity) }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `beside a Total column the final amount is not read and is reported as drift`() {
        val finalKey = "commercial.line.${Labels.LINE_FINAL_ELISE}"
        // Read as the gross, it is a known field.
        assertThat(parseHtml(pharmacy, pharmacyIdentity).unknownFields.keys)
            .doesNotContain(finalKey)
        val finalTd = "<td class=\"text-right field-${Labels.LINE_FINAL_ELISE}\""
        assertThat(pharmacy).contains(finalTd)
        val totalTd =
            "<td class=\"text-right field-Total\"><span class=\"value\"> 17,07 </span></td>"
        val withTotal = pharmacy.replace(finalTd, totalTd + finalTd)
            .replace(finalCell, finalCell.replace("17,07", "99,99"))
        val receipt = parseHtml(withTotal, pharmacyIdentity)
        assertThat(receipt.lines.single().gross.toPlainString()).isEqualTo("17.07")
        assertThat(receipt.unknownFields[finalKey]).isEqualTo("99,99")
    }

    @Test
    fun `allowances that are exactly the lines' shortfall become the line discounts`() {
        val receipt = parseHtml(pharmacy, pharmacyIdentity)
        val line = receipt.lines.single()
        assertThat(line.discount?.toPlainString()).isEqualTo("19.14")
        assertThat(line.grossBeforeDiscount?.toPlainString()).isEqualTo("36.21")
        assertThat(line.unitPriceBasis).isEqualTo(PriceBasis.GROSS)
        assertThat(receipt.totals.discount?.toPlainString()).isEqualTo("19.14")
        assertThat(validate(receipt)).isEmpty()
    }

    @Test
    fun `allowances that do not explain the lines leave them as printed`() {
        assertThat(pharmacy).contains(allowancesCell)
        for (allowances in listOf("10,00", "0,00", "n/a")) {
            val page = pharmacy.replace(allowancesCell, allowancesCell.replace("19,14", allowances))
            val receipt = parseHtml(page, pharmacyIdentity)
            val line = receipt.lines.single()
            assertThat(line.discount, name = allowances).isNull()
            assertThat(line.grossBeforeDiscount, name = allowances).isNull()
        }
        // The unit price is then reported as not fitting the line.
        val page = pharmacy.replace(allowancesCell, allowancesCell.replace("19,14", "10,00"))
        assertThat(validate(parseHtml(page, pharmacyIdentity)).map { it.code to it.lineNumber })
            .containsExactly("unit_price_mismatch" to 1)
    }

    @Test
    fun `a page with a discount column is never given discounts from the allowances`() {
        // mymarket prints line 7's discount and the same total: nothing is derived.
        val receipt = parseHtml(discounted, discountedIdentity)
        assertThat(receipt.lines.mapNotNull { it.discount?.toPlainString() })
            .containsExactly("7.38")
        // Even printed as zero, line 7's 7.38 shortfall (the allowances) is not taken as one.
        assertThat(discounted).contains(discountCell)
        val zero = discounted.replace(discountCell, discountCell.replace("7,38", "0,00"))
        assertThat(parseHtml(zero, discountedIdentity).lines.mapNotNull { it.discount }).isEmpty()
    }

    @Test
    fun `sanitizing replaces the e-shop order number`() {
        val printed = "<span class=\"value\">000000-0000000</span>"
        assertThat(pharmacy).contains(printed)
        val raw = pharmacy.replace(printed, printed.replace("000000-0000000", "123456-7654321"))
        val result = sanitizeHtml(raw)
        assertThat(result.html).doesNotContain("123456-7654321")
        assertThat(result.html).contains(printed)
        assertThat(result.replaced["order"]).isEqualTo(1)
    }

    private fun titled(title: String) =
        "<html><head><title>$title</title></head><body></body></html>"

    @Test
    fun `sanitizing replaces the buyer's VAT number in the page title`() {
        // An invoice to a buyer is titled {issuer}_{buyer}_{date}_{series}_{number}.
        val result = sanitizeHtml(titled("EL094062259_EL123456789_2026-11-09_ΕΛΕ1_895148"))
        assertThat(
            result.html,
        ).contains("<title>EL094062259_EL000000000_2026-11-09_ΕΛΕ1_895148</title>")
        assertThat(result.replaced).isEqualTo(mapOf("counterparty" to 1))
        assertThat(sanitizeHtml(result.html).replaced).isEmpty()
        // A receipt without a buyer is titled from the issuer and the date: nothing to replace.
        assertThat(sanitizeHtml(titled("EL094062259_2026-11-09_ΕΛΕ1_895148")).replaced).isEmpty()
    }

    // --- A QR /v/ link on Impact's own host (observed 2026-12-14) -------------------------------

    /** 2 lines, picked up at the store; the tax view splits line 2 (a bag) into the bag and its fee. */
    private val kotsovolos = directory.resolve("kotsovolos_2_lines_view_link.html").readText()
    private val viewLink =
        "https://einvoice.impact.gr/v/EL094077783-00000000-$FAKE_AUTHENTICATION-$FAKE_GUID"
    private val printedLink = "https://einvoice.impact.gr/p/EL094077783/" +
        "8D3BE229518A81B1E2883FF440717A94D497F95B/$FAKE_GUID"

    /** The net of the bag's environmental fee: line 3 of the tax view. */
    private val feeNet = "<td b-a2eovsz6vx>0,07</td>"

    private fun parseLink(link: String, page: String = kotsovolos) =
        REGISTRY.resolveUrl(link).let { (provider, identity) -> provider.parseHtml(page, identity) }

    @Test
    fun `a QR link is recognized and canonicalized`() {
        val forms = listOf(
            viewLink,
            "https://EINVOICE.impact.gr:443/v/el094077783-00000000-" +
                "${FAKE_AUTHENTICATION.lowercase()}-${FAKE_GUID.lowercase()}/",
            // Shared with the page title glued to its GUID, as is or percent-encoded.
            viewLink + "EL094077783_EL000000000_2026-08-21_ΔΑΑΛ_06911000091308",
            viewLink + "EL094077783_EL000000000_2026-08-21_%CE%94%CE%91%CE%91%CE%9B_0691",
        )
        for (link in forms) {
            val (provider, identity) = REGISTRY.resolveUrl(link)
            assertThat(provider.code, name = link).isEqualTo(PROVIDER_CODE)
            assertThat(identity.canonicalUrl, name = link).isEqualTo(viewLink)
            assertThat(identity.issuerVat, name = link).isEqualTo("094077783")
            // The authentication code is not the myDATA UID.
            assertThat(identity.uid, name = link).isNull()
            assertThat(identity.identity, name = link)
                .isEqualTo("GR:094077783:$FAKE_AUTHENTICATION")
        }
    }

    @Test
    fun `other QR-like paths are not receipt links`() {
        for (link in listOf(
            "$viewLink?x=1",
            viewLink.replace("/v/EL", "/v/XX"),
            viewLink.replace("-$FAKE_GUID", ""),
            viewLink.replace("-00000000-", "-" + "0".repeat(20) + "-"),
            // Another issuer's title.
            viewLink + "EL000000001_2026-08-21_ΔΑΑΛ_1",
        )) {
            assertFailure { REGISTRY.resolveUrl(link) }.isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    @Test
    fun `the QR link and the link the page prints read the same receipt`() {
        for (link in listOf(viewLink, printedLink)) {
            val receipt = parseLink(link)
            assertThat(receipt.providerCode, name = link).isEqualTo(PROVIDER_CODE)
            assertThat(receipt.parserVersion, name = link).isEqualTo(PARSER_VERSION)
            assertThat(receipt.identity.uid, name = link)
                .isEqualTo("9AB1838824FCA9C2ED936F60497CA3998ABF5A43")
            assertThat(receipt.identity.mark, name = link).isEqualTo("400014944885912")
            assertThat(receipt.totals.gross.toPlainString(), name = link).isEqualTo("520.29")
        }
    }

    @Test
    fun `a QR link is refused for another GUID or a page that does not print its link`() {
        assertFailure { parseLink(viewLink.replace(FAKE_GUID, "1".repeat(32))) }
            .isInstanceOf<InconsistentSource>()
        val unlinked = kotsovolos.replace(
            "Url με το οποίο ο λήπτης του παραστατικού θα μπορεί να το λαμβάνει",
            "Άλλο πεδίο",
        )
        assertFailure { parseLink(viewLink, unlinked) }.isInstanceOf<InconsistentSource>()
        // The same path on another host of the platform is another receipt's.
        assertThat(kotsovolos).contains(printedLink)
        val elsewhere = kotsovolos.replace(
            printedLink,
            printedLink.replace("einvoice.impact.gr", "einvoice.s1ecos.gr"),
        )
        assertFailure { parseLink(viewLink, elsewhere) }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `an item the tax view splits in parts is one line, its amounts added up`() {
        val receipt = parseLink(viewLink)
        assertThat(receipt.lines.map { it.description })
            .containsExactly("CONSOLE NINTENDO SWITCH 2 RED&BLUE", "ΣΑΚΟΥΛΑ ΜΕΤΑΦΟΡΑΣ LARGE")
        val bag = receipt.lines[1]
        assertThat(bag.net?.toPlainString()).isEqualTo("0.24")
        assertThat(bag.vat?.toPlainString()).isEqualTo("0.06")
        assertThat(bag.gross.toPlainString()).isEqualTo("0.30")
        assertThat(bag.raw["tax.net"]).isEqualTo("0,17")
        assertThat(bag.raw["tax.part2.net"]).isEqualTo("0,07")
        // The lines meet the totals; only the page's own VAT breakdown counts the bag twice.
        assertThat(validate(receipt).map { it.code })
            .containsExactly("vat_breakdown_mismatch", "vat_breakdown_rate_mismatch")
    }

    @Test
    fun `a VAT column printed with a decimal point is read as the rate`() {
        val column = "<span class=\"value\"> 24.0 </span>"
        assertThat(kotsovolos).contains(column)
        assertThat(parseLink(viewLink).lines.map { it.vatRate?.toPlainString() })
            .containsExactly("24", "24")
        // Another rate than the tax view's category is refused.
        val other = kotsovolos.replaceFirst(column, column.replace("24.0", "13.0"))
        assertFailure { parseLink(viewLink, other) }.isInstanceOf<InconsistentSource>()
        // Without a known category the column gives the rate, as 24 (not 24.0), 20 (not 2E+1).
        for ((printed, rate) in listOf("24.0" to "24", "20.0" to "20", "6.5" to "6.5")) {
            val printing = kotsovolos.replaceFirst(column, column.replace("24.0", printed))
            val page = withTaxLine(printing, 0) {
                it["Κατηγορία ΦΠΑ"] = "99"
            }
            val read = parseLink(viewLink, page).lines.first().vatRate?.toPlainString()
            assertThat(read, name = printed).isEqualTo(rate)
        }
    }

    /** [page] with the tax view's line [index] (from 0) changed by [change] (label → value). */
    private fun withTaxLine(
        page: String,
        index: Int,
        change: (MutableMap<String, String>) -> Unit,
    ): String {
        val document = Jsoup.parse(page)
        // Each tax-view line is a div of its own.
        val line = document.select(".InvoicesDocDetailed div.InvoiceLines")[index].select("tr")
            .map { it.children() }.filter { it.size == 2 }
        val values = line.associate { it[0].text() to it[1].text() }.toMutableMap()
        change(values)
        line.forEach { it[1].text(values.getValue(it[0].text())) }
        return document.outerHtml()
    }

    @Test
    fun `parts that do not add up to the commercial line are refused`() {
        assertThat(kotsovolos).contains(feeNet)
        val other = kotsovolos.replace(feeNet, feeNet.replace("0,07", "0,08"))
        assertFailure { parseLink(viewLink, other) }.isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `lines after a split item are numbered in order`() {
        // The tax view numbers its lines 1, 2, 3; a gap-free 1, 2 whatever it prints.
        val renumbered = withTaxLine(kotsovolos, 2) { it["ΑΑ Γραμμής"] = "7" }
        assertThat(parseLink(viewLink, renumbered).lines.map { it.lineNumber })
            .containsExactly(1, 2)
    }

    private val bagPart = mapOf(
        "code" to "291937",
        "description" to "ΣΑΚΟΥΛΑ",
        "quantity" to "1,0",
        "vat_category" to "1",
        "net" to "0,17",
    )
    private val feePart = bagPart + ("net" to "0,07")
    private val consoleLine = bagPart + mapOf(
        "code" to "318910",
        "description" to "CONSOLE",
        "net" to "419,35",
    )

    /** A commercial line of [net]. */
    private fun commercialLine(net: String) = mapOf("NetTotal" to net)

    /** The sizes [itemParts] gives for [commercial] nets and [tax] lines. */
    private fun partSizes(commercial: List<String>, tax: List<Map<String, String>>) =
        itemParts(commercial.map(::commercialLine), tax) { text ->
            text?.replace(',', '.')?.let(::BigDecimal)
        }.map { it.size }

    @Test
    fun `a commercial line's parts are the tax lines of its item that add up to its net`() {
        assertThat(partSizes(listOf("419,35", "0,24"), listOf(consoleLine, bagPart, feePart)))
            .containsExactly(1, 2)
        // The same item bought twice: lines of their own, each its own net.
        assertThat(
            partSizes(
                listOf("419,35", "419,35", "0,24"),
                listOf(consoleLine, consoleLine, bagPart, feePart),
            ),
        ).containsExactly(1, 1, 2)
        // Two split bags: two items of two parts.
        assertThat(partSizes(listOf("0,24", "0,24"), listOf(bagPart, feePart, bagPart, feePart)))
            .containsExactly(2, 2)
    }

    @Test
    fun `tax lines that do not add up, or are not one coded item, are lines of their own`() {
        // Not adding up: the views then count different lines, which the parser refuses.
        assertThat(partSizes(listOf("0,30"), listOf(bagPart, feePart))).containsExactly(1, 1)
        // Another quantity, not consecutive, or without an item code.
        val otherQuantity = listOf(bagPart, feePart + ("quantity" to "2,0"))
        assertThat(partSizes(listOf("0,24"), otherQuantity)).containsExactly(1, 1)
        assertThat(partSizes(listOf("0,24", "419,35"), listOf(bagPart, consoleLine, feePart)))
            .containsExactly(1, 1, 1)
        val uncoded = listOf(bagPart - "code", feePart - "code")
        assertThat(partSizes(listOf("0,24"), uncoded)).containsExactly(1, 1)
    }

    /** The fixture with [origin] where the goods left from and [destination] where they went. */
    private fun withAddresses(origin: String, destination: String): String {
        val document = Jsoup.parse(kotsovolos)
        fun street(section: String) = document.selectFirst("$section .field-Street .value")!!
        fun taxStreet(cell: String) = document.select("td.$cell tr").map { it.children() }
            .single { it.size == 2 && it[0].text() == "Οδός" }[1]
        street(Labels.COMMERCIAL_ORIGIN).text(origin)
        taxStreet(Labels.TAX_LOADING_ADDRESS).text(origin)
        street(Labels.COMMERCIAL_DELIVERY).text(destination)
        taxStreet(Labels.TAX_DELIVERY_ADDRESS).text(destination)
        return document.outerHtml()
    }

    @Test
    fun `sanitizing fakes a pickup's store address, which tells where the buyer was`() {
        val store = "ΟΔΟΣ ΚΑΤΑΣΤΗΜΑΤΟΣ 1"
        val page = withAddresses(origin = store, destination = store)
        val result = sanitizeHtml(page)
        assertThat(result.html).doesNotContain(store)
        // The store's, faked in place: not a secret looked for in the rest of the page.
        assertThat(result.replaced).isEmpty()
        // Told by the tax view alone, without the commercial view's dispatch details.
        val taxOnly = Jsoup.parse(page)
        taxOnly.select(".section-distributiondetails").remove()
        assertThat(sanitizeHtml(taxOnly.outerHtml()).html).doesNotContain(store)
    }

    @Test
    fun `a pickup's store address is never read, a delivery's is`() {
        val store = "ΟΔΟΣ ΚΑΤΑΣΤΗΜΑΤΟΣ 1"
        val pickup = parseLink(viewLink, withAddresses(origin = store, destination = store))
        assertThat(pickup.toJson().toString()).doesNotContain(store)
        assertThat(pickup.unknownFields.keys).doesNotContain("tax.header.Οδός")
        val warehouse = "ΟΔΟΣ ΑΠΟΘΗΚΗΣ 1"
        val delivery =
            parseLink(viewLink, withAddresses(origin = warehouse, destination = "ΟΔΟΣ ΠΕΛΑΤΗ 9"))
        assertThat(delivery.unknownFields["tax.header.Οδός"]).isEqualTo(warehouse)
        assertThat(delivery.toJson().toString()).doesNotContain("ΟΔΟΣ ΠΕΛΑΤΗ 9")
    }

    @Test
    fun `sanitizing keeps where a delivery left from, the shop's, and fakes where it went`() {
        val warehouse = "ΟΔΟΣ ΑΠΟΘΗΚΗΣ 1"
        val buyer = "ΟΔΟΣ ΠΕΛΑΤΗ 9"
        val result = sanitizeHtml(withAddresses(origin = warehouse, destination = buyer))
        assertThat(result.html).contains(warehouse)
        assertThat(result.html).doesNotContain(buyer)
    }

    @Test
    fun `sanitizing fakes the recipient, the order code and the buyer's copy of a shop value`() {
        val document = Jsoup.parse(kotsovolos)
        document.selectFirst(".Recipient .field-RegisteredName .value")!!.text("ΟΝΟΜΑ ΠΑΡΑΛΗΠΤΗ")
        document.selectFirst(".field-OrderCode .value")!!.text("1234567890")
        // The buyer's country, which the shop's header prints too.
        document.selectFirst(".CounterParty .field-Country .value")!!.text("Ελλάδα")
        val result = sanitizeHtml(document.outerHtml())
        for (value in listOf("ΟΝΟΜΑ ΠΑΡΑΛΗΠΤΗ", "1234567890")) {
            assertThat(result.html, name = value).doesNotContain(value)
        }
        assertThat(result.replaced).isEqualTo(mapOf("counterparty" to 1, "order" to 1))
        // Faked in the buyer's data, kept in the shop's header (its only other place).
        assertThat(Regex("Ελλάδα").findAll(result.html).count()).isEqualTo(1)
        val country = Jsoup.parse(result.html).selectFirst(".CounterParty .field-Country .value")
        assertThat(country!!.text()).isEqualTo("XXXXXX")
        // A VAT number of zeros is no one's: kept.
        assertThat(result.html).contains("<span class=\"value\"> EL000000000 </span>")
    }

    @Test
    fun `an order code is faked in attributes only when it is long enough to be its own`() {
        fun sanitized(order: String): String {
            val document = Jsoup.parse(kotsovolos)
            document.selectFirst(".field-OrderCode .value")!!.text(order)
            document.body().appendElement("div").attr("id", "EL094062259-$order-1")
            document.body().appendElement("div").attr("data-width", "x120x")
            return sanitizeHtml(document.outerHtml()).html
        }
        // The receipt element's id repeats a long code: faked there too.
        val long = Jsoup.parse(sanitized("98765"))
        assertThat(long.html()).doesNotContain("98765")
        assertThat(long.getElementById("EL094062259-00000-1")).isNotNull()
        // A short one could be part of any number: faked where printed, attributes untouched.
        val short = Jsoup.parse(sanitized("12"))
        assertThat(short.selectFirst(".field-OrderCode .value")!!.text()).isEqualTo("00")
        assertThat(short.getElementById("EL094062259-12-1")).isNotNull()
        assertThat(short.selectFirst("[data-width]")!!.attr("data-width")).isEqualTo("x120x")
    }
}
