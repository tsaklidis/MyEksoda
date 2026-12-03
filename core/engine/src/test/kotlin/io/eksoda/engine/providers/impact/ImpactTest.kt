package io.eksoda.engine.providers.impact

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.TestData
import io.eksoda.engine.canonical.PriceBasis
import io.eksoda.engine.providers.REGISTRY
import io.eksoda.engine.validation.validate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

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
}
