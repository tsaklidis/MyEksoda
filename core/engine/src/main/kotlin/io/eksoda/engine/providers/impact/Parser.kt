package io.eksoda.engine.providers.impact

import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.canonical.Address
import io.eksoda.engine.canonical.Branch
import io.eksoda.engine.canonical.CanonicalReceipt
import io.eksoda.engine.canonical.Document
import io.eksoda.engine.canonical.Identity
import io.eksoda.engine.canonical.Line
import io.eksoda.engine.canonical.Notice
import io.eksoda.engine.canonical.Party
import io.eksoda.engine.canonical.Payment
import io.eksoda.engine.canonical.PriceBasis
import io.eksoda.engine.canonical.Totals
import io.eksoda.engine.canonical.VatEntry
import io.eksoda.engine.mydata.NEGATIVE_VALUES_LINE_TYPE
import io.eksoda.engine.mydata.documentKind
import io.eksoda.engine.mydata.isAbsent
import io.eksoda.engine.mydata.isKnownVatCategory
import io.eksoda.engine.mydata.measurementUnit
import io.eksoda.engine.mydata.normalizeCode
import io.eksoda.engine.mydata.requirePurchase
import io.eksoda.engine.mydata.vatRate
import io.eksoda.engine.providers.Layout
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.providers.amount
import io.eksoda.engine.providers.parseWithLayouts
import io.eksoda.engine.providers.required
import io.eksoda.engine.providers.textOf
import io.eksoda.engine.text.Culture
import io.eksoda.engine.text.DateFormatError
import io.eksoda.engine.text.DateOrder
import io.eksoda.engine.text.collapseWhitespace
import io.eksoda.engine.text.parseDate
import io.eksoda.engine.text.parseLocalDatetime
import io.eksoda.engine.text.pyIsAlpha
import io.eksoda.engine.text.pyIsDigit
import io.eksoda.engine.text.pyStrip
import io.eksoda.engine.validation.DISCOUNT_UNREADABLE
import io.eksoda.engine.validation.LINE_TOLERANCE
import io.eksoda.engine.validation.inferPriceBasis
import io.eksoda.engine.validation.lineExpectedGross
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId
import java.util.Locale
import io.eksoda.engine.mydata.paymentMethod as mydataPaymentMethod
import io.eksoda.engine.vocabulary.paymentMethod as labelPaymentMethod
import org.jsoup.nodes.Document as HtmlDocument

// Impact receipt page → CanonicalReceipt.
//
// Both views of the page are read and cross-checked. Identifiers, codes and amounts come from
// the tax (myDATA) view; unit price, unit label, VAT %, names, addresses and the time of day come
// from the commercial view. Any disagreement fails the import (InconsistentSource); a missing
// required field fails it as FormatChanged.
//
// Other hosts serve the same pages under their own name (s1ecos); each is a [Site] of its own,
// with its provider code, parser version and the rule for the link the page prints.

public const val PARSER_VERSION: String = "impact/1"
private val SOURCE_TZ: ZoneId = ZoneId.of("Europe/Athens")

/** A discount the page prints could not be read (once per receipt, whatever the count). */
internal val DISCOUNT_UNREADABLE_NOTICE: Notice = Notice(
    DISCOUNT_UNREADABLE,
    "A discount on the receipt could not be read and was left out.",
)

/**
 * Date order per (culture, view). With the "en" culture the tax view switches to month/day while
 * the commercial view stays day/month (observed 2026-11-14).
 */
private val DATE_ORDER = mapOf(
    (Culture.EL to "commercial") to DateOrder.DMY,
    (Culture.EL to "tax") to DateOrder.DMY,
    (Culture.EN to "commercial") to DateOrder.DMY,
    (Culture.EN to "tax") to DateOrder.MDY,
)

private const val CENT_SCALE = 2

/** The rates a VAT category's name ends with: "ΦΠΑ Κανονικός (24/17)%" → 24 and 17. */
private val VAT_CATEGORY_RATES = Regex("""\((\d{1,2}(?:/\d{1,2})*)\)\s*%?\s*$""")

/**
 * A rate printed with a decimal point in any culture: "24.0" (an electronics chain, observed
 * 2026-12-14). In Greek it cannot be a grouped number, whose groups have three digits.
 */
private val POINT_RATE = Regex("""^\s*(\d{1,2}\.\d{1,2})\s*%?\s*$""")

/** A host serving these receipt pages. */
internal class Site(
    val providerCode: String,
    val parserVersion: String,
    /** Whether `printed`, the link in the page's tax view, is the receipt of the submitted link. */
    val printsLink: (printed: String, submitted: UrlIdentity) -> Boolean,
)

private val IMPACT_SITE = Site(PROVIDER_CODE, PARSER_VERSION, ::printsLink)

internal enum class PageKind { RECEIPT, NOT_FOUND, UNKNOWN }

internal fun classifyPage(document: HtmlDocument): PageKind = when {
    document.selectFirst("div.invoice") != null &&
        document.selectFirst("div.InvoicesDocDetailed") != null -> PageKind.RECEIPT

    document.text().let { text -> Labels.NOT_FOUND_MARKERS.any { it in text } } ->
        PageKind.NOT_FOUND

    else -> PageKind.UNKNOWN
}

/** The page as observed 2026-11-13: commercial view + myDATA tax view. */
internal class ImpactLayoutV1(private val site: Site) : Layout {
    override val name: String = site.parserVersion

    override fun matches(document: HtmlDocument): Boolean =
        classifyPage(document) == PageKind.RECEIPT

    override fun parse(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt {
        val invoice = checkNotNull(document.selectFirst("div.invoice"))
        // s1ecos pages have only `lang` (observed 2026-11-21).
        val code = invoice.attr("data-culture").ifEmpty { invoice.attr("lang") }
        val culture = Culture.fromCode(code) ?: throw FormatChanged("unknown page culture '$code'")
        val commercial = extractCommercial(invoice)
        val tax = extractTaxView(
            checkNotNull(document.selectFirst("div.InvoicesDocDetailed")),
            pickup = isPickup(document),
        )
        return Builder(site, commercial, tax, culture, identity).build()
    }
}

/** Number of columns in the compact retail card's commercial line table. */
private const val RETAIL_CARD_LINE_COLUMNS: Int = 5
private const val RETAIL_CARD_TOTAL_COLUMN_INDEX: Int = 4

/**
 * A line total: an amount with two decimals, maybe negative (a return) and with thousands
 * separators ("1.299,00"). A row without one (an empty fee row) is no line.
 */
private val RETAIL_CARD_AMOUNT = Regex("""-?(?:\d{1,3}(?:[.,]\d{3})+|\d+)[,.]\d{2}""")

/** Retail exchange card with myDATA data and a compact commercial table (s1ecos). */
internal class RetailCardLayout(private val site: Site) : Layout {
    override val name: String = "${site.parserVersion}/retail-card"

    override fun matches(document: HtmlDocument): Boolean =
        document.selectFirst("div.invoice .lianikis-table") != null &&
            document.selectFirst("div.InvoicesDocDetailed") != null

    override fun parse(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt {
        val invoice = checkNotNull(document.selectFirst("div.invoice"))
        val code = invoice.attr("data-culture").ifEmpty { invoice.attr("lang") }
        val culture = Culture.fromCode(code) ?: throw FormatChanged("unknown page culture '$code'")
        val commercial = CommercialView()
        val tax =
            extractTaxView(checkNotNull(document.selectFirst("div.InvoicesDocDetailed")), false)
        val issuerName = invoice.selectFirst(
            ".section-issuer .font-weight-bold",
        )?.let(::textOf).orEmpty()
        if (issuerName.isEmpty()) throw FormatChanged("missing retail-card issuer name")
        commercial.issuer["RegisteredName"] = issuerName
        commercial.issuer["Vat"] = tax.issuer["vat"].orEmpty()
        commercial.summary["CurrencyCode"] = tax.header["currency"].orEmpty()
        commercial.certification["Uid"] =
            invoice.selectFirst(".field-Uid .value")?.let(::textOf).orEmpty()
        commercial.certification["Mark"] =
            invoice.selectFirst(".field-Mark .value")?.let(::textOf).orEmpty()
        val dateTime = invoice.select(".section-issuer span").asSequence().map(::textOf)
            .firstOrNull { it.matches(Regex("""\d{2}/\d{2}/\d{4}.*\d{1,2}:\d{2}.*""")) }
            ?: throw FormatChanged("missing retail-card issue time")
        commercial.identity["DateIssued"] = dateTime
        commercial.identity["IssuerFormatedInvoiceSeriesNumber"] =
            listOfNotNull(tax.header["series"], tax.header["number"]).filter {
                it.isNotEmpty()
            }.joinToString("-")
        val products = invoice.select(".lianikis-table tbody tr").mapNotNull { row ->
            val cells = row.select("td")
            if (
                cells.size != RETAIL_CARD_LINE_COLUMNS ||
                !textOf(cells[RETAIL_CARD_TOTAL_COLUMN_INDEX]).matches(RETAIL_CARD_AMOUNT)
            ) {
                return@mapNotNull null
            }
            linkedMapOf(
                "Description1" to textOf(cells[0]),
                "Quantity" to textOf(cells[1]),
                "UnitPrice" to textOf(cells[2]),
                "Total" to textOf(cells[RETAIL_CARD_TOTAL_COLUMN_INDEX]),
            )
        }
        if (products.isEmpty()) throw FormatChanged("missing retail-card line total")
        commercial.lines = products
        return Builder(site, commercial, tax, culture, identity).build()
    }
}

/** Newest first. A changed page format gets a new layout; old ones stay for old fixtures. */
public val LAYOUTS: List<Layout> = listOf(ImpactLayoutV1(IMPACT_SITE))

public fun parseHtml(html: String, identity: UrlIdentity): CanonicalReceipt =
    parsePage(html, identity, LAYOUTS)

/** Parses a page of any [Site] with that site's [layouts]. */
internal fun parsePage(
    html: String,
    identity: UrlIdentity,
    layouts: List<Layout>,
): CanonicalReceipt {
    val document = io.eksoda.engine.providers.parseHtml(html)
    // Only the not-found page is decided here; recognizing receipt structure is each layout's job
    // (matches()), so a new layout can handle a changed page.
    if (classifyPage(document) ==
        PageKind.NOT_FOUND
    ) {
        throw ReceiptNotFound("the provider shows its document-not-found page")
    }
    return parseWithLayouts(document, identity, layouts)
}

private class Builder(
    private val site: Site,
    private val c: CommercialView,
    private val t: TaxView,
    private val culture: Culture,
    private val url: UrlIdentity,
) {
    /** Conditions the user should see, as warnings (validation turns them into issues). */
    private val notices = LinkedHashSet<Notice>()

    /** "Σύνολο Εκπτώσεων" (commercial view only), read once for the lines and the totals. */
    private val allowances: BigDecimal? by lazy {
        discount(c.summary["TotalAllowances"], "commercial.summary.TotalAllowances")
    }

    // --- helpers --------------------------------------------------------------------------------
    fun num(text: String?, where: String): BigDecimal? = amount(text, culture, where)

    /** A value that is only a currency marker is a missing field. */
    fun requiredNum(mapping: Map<String, String>, key: String, where: String): BigDecimal =
        num(required(mapping, key, where), where)
            ?: throw FormatChanged("missing required field $where")

    /**
     * A discount in euros, or null: zero is no discount. A value that is not a positive amount
     * in euros (a percentage, text, a negative number) is a layout not seen yet: it is not read,
     * so the import still works, but it is reported under [key] in the unknown fields (format
     * drift) and shown as a warning (the receipt's discounts are incomplete).
     */
    fun discount(text: String?, key: String): BigDecimal? {
        if (text.isNullOrBlank()) return null
        val value = if ('%' in text) null else amountOrNull(text, key)
        if (value == null || value.signum() < 0) {
            c.unknown[key] = text
            notices += DISCOUNT_UNREADABLE_NOTICE
            return null
        }
        return value.takeIf { it.signum() > 0 }
    }

    /** [num], with a value that is not a number as null. */
    private fun amountOrNull(text: String, where: String): BigDecimal? = try {
        num(text, where)
    } catch (_: FormatChanged) {
        null
    }

    /** Both views must agree whenever both provide a value. */
    fun agree(a: String?, b: String?, what: String) {
        if (a != null && b != null &&
            a != b
        ) {
            throw InconsistentSource("$what differs between the commercial and tax views")
        }
    }

    fun agree(a: BigDecimal?, b: BigDecimal?, what: String) {
        if (a != null && b != null && a.compareTo(b) != 0) {
            throw InconsistentSource("$what differs between the commercial and tax views")
        }
    }

    // --- build ----------------------------------------------------------------------------------
    fun build(): CanonicalReceipt {
        val identity = identity()
        // The page is the linked document; a delivery note prints no amounts in its commercial
        // view (observed 2026-12-01), so it is refused before they are read.
        requirePurchase(t.header["type_code"])
        val document = document()
        val lines = lines()
        return CanonicalReceipt(
            providerCode = site.providerCode,
            parserVersion = site.parserVersion,
            culture = culture.code,
            sourceUrl = url.canonicalUrl,
            issuer = issuer(),
            branch = branch(),
            document = document,
            identity = identity,
            totals = totals(),
            lines = lines,
            vatBreakdown = vatBreakdown(lines),
            payments = payments(),
            providerPayload = payload(),
            unknownFields = c.unknown + t.unknown,
            // Last: the values above add to them.
            notices = notices.toList(),
        )
    }

    fun identity(): Identity {
        val uid = required(t.identifiers, "uid", "tax.uid").uppercase(Locale.ROOT)
        agree(c.certification["Uid"].orEmpty().uppercase(Locale.ROOT).ifEmpty { null }, uid, "UID")
        val pageUrl = t.identifiers["url"]?.ifEmpty { null }
        // Canonicalized the way the submitted link was (host case, port 443, a trailing slash,
        // hex case); a printed link that does not resolve is another receipt's.
        if (pageUrl != null && !site.printsLink(pageUrl, url)) {
            throw InconsistentSource("the receipt URL printed on the page differs")
        }
        // The link's 40-hex id is usually the myDATA UID (METRO), but some issuers use an id of
        // their own (observed 2026-11-20, VAT 801810254). Then the page must print this link.
        if (uid != url.uid && pageUrl == null) {
            throw InconsistentSource("the page UID differs from the URL")
        }

        val taxVat = required(t.issuer, "vat", "tax.issuer.vat")
        var commercialVat = c.issuer["Vat"].orEmpty().uppercase(Locale.ROOT)
        // The commercial view may print the VAT with its country prefix ("EL094062259").
        if (commercialVat.take(2).pyIsAlpha()) commercialVat = commercialVat.drop(2)
        agree(commercialVat.ifEmpty { null }, taxVat, "issuer VAT")
        if (taxVat !=
            url.issuerVat
        ) {
            throw InconsistentSource("the page issuer VAT differs from the URL")
        }
        val country = t.issuer["country"]
        if (!country.isNullOrEmpty() && country.uppercase(Locale.ROOT) != url.issuerCountry) {
            throw InconsistentSource("the page issuer country differs from the URL")
        }

        val failure =
            (t.identifiers["transmission_failure"]?.ifEmpty { null } ?: "0").pyStrip() == "1"
        val mark = if (isAbsent(t.identifiers["mark"])) null else t.identifiers["mark"]
        agree(c.certification["Mark"]?.ifEmpty { null }, mark, "MARK")
        if (mark == null &&
            !failure
        ) {
            throw FormatChanged("missing MARK without a transmission-failure flag")
        }
        val cancellation = t.identifiers["cancellation_mark"]
        return Identity(
            uid = uid,
            mark = mark,
            cancellationMark = if (isAbsent(cancellation)) null else cancellation,
            transmissionFailure = failure,
        )
    }

    fun document(): Document {
        val taxDateText = required(t.header, "issue_date", "tax.issue_date")
        val commercialText = required(c.identity, "DateIssued", "commercial.DateIssued")
        val (issuedDate, issuedAt) = try {
            parseDate(taxDateText, DATE_ORDER.getValue(culture to "tax")) to
                parseLocalDatetime(
                    commercialText,
                    culture,
                    DATE_ORDER.getValue(culture to "commercial"),
                    SOURCE_TZ,
                )
        } catch (exception: DateFormatError) {
            throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
        }
        if (issuedAt.toLocalDate() !=
            issuedDate
        ) {
            throw InconsistentSource("issue date differs between the commercial and tax views")
        }

        val currency = t.header["currency"]?.ifEmpty { null } ?: c.summary["CurrencyCode"]
        agree(c.summary["CurrencyCode"], t.header["currency"], "currency")
        if (currency.isNullOrEmpty()) throw FormatChanged("missing required field currency")
        val typeCode = required(t.header, "type_code", "tax.type_code")
        return Document(
            kind = documentKind(typeCode),
            typeCode = typeCode,
            typeLabel = c.identity["InvoiceType"]?.ifEmpty { null },
            series = t.header["series"]?.ifEmpty { null },
            number = t.header["number"]?.ifEmpty { null },
            formattedNumber = c.identity["IssuerFormatedInvoiceSeriesNumber"]?.ifEmpty { null },
            issuedAt = issuedAt,
            issuedDate = issuedDate,
            currency = currency.uppercase(Locale.ROOT),
        )
    }

    fun issuer(): Party = Party(
        countryCode = checkNotNull(url.issuerCountry),
        vatNumber = checkNotNull(url.issuerVat),
        legalName = required(c.issuer, "RegisteredName", "commercial.RegisteredName"),
        activity = c.issuer["Activities"]?.ifEmpty { null },
        taxOffice = c.issuer["TaxOffice"]?.ifEmpty { null },
        gemiNumber = c.issuer["GeneralCommercialRegistryNumber"]?.ifEmpty { null },
        address = address(c.headOffice),
    )

    fun branch(): Branch? {
        val number = t.issuer["branch"]?.ifEmpty { null }
        val address = address(c.branch)
        return if (number == null &&
            address == null
        ) {
            null
        } else {
            Branch(number = number, address = address)
        }
    }

    fun lines(): List<Line> {
        // Only when the views count different lines are a tax view's lines read as parts.
        val sameCount = c.lines.size == t.lines.size
        val taxLines = if (sameCount) {
            t.lines.map(::listOf)
        } else {
            itemParts(c.lines, t.lines) { num(it, "line net") }
        }
        if (c.lines.size != taxLines.size) {
            throw InconsistentSource(
                "${c.lines.size} commercial lines but ${t.lines.size} tax lines",
            )
        }
        if (t.lines.isEmpty()) throw FormatChanged("the receipt has no lines")
        val parsed = c.lines.zip(taxLines).mapIndexed { index, (commercial, parts) ->
            // Merged parts leave gaps in the tax view's numbering: lines are numbered in order.
            line(index + 1, commercial, parts, numberInOrder = !sameCount)
        }
        // A page with a discount column says per line what was taken off, even when it is nothing.
        val printsDiscounts = c.lines.any { Labels.LINE_DISCOUNT in it }
        val lines = if (printsDiscounts) parsed else withAllowances(parsed, allowances)
        // Most merchants print unit prices with VAT (0.622 kg × 7.21 = 4.48 gross); some print
        // them before VAT (an e-shop, 1 × 48.32 = the net, observed 2026-11-27). The page does
        // not say which: the basis more of the receipt's lines fit, with VAT on a tie.
        if (inferPriceBasis(lines) != PriceBasis.NET) return lines
        return lines.map { line ->
            line.unitPrice?.let { line.copy(unitPriceBasis = PriceBasis.NET) } ?: line
        }
    }

    /**
     * A commercial line [c] and its tax view [parts]: one line, or one item's ([itemParts]).
     * Numbered [index] when [numberInOrder], else as the tax view numbers it.
     */
    fun line(
        index: Int,
        c: Map<String, String>,
        parts: List<Map<String, String>>,
        numberInOrder: Boolean,
    ): Line {
        val where = "line $index"
        // The parts agree on everything but their amounts, which add up.
        val t = parts.first()
        val negative = normalizeCode(t["line_type_code"]) == NEGATIVE_VALUES_LINE_TYPE
        fun taxAmount(key: String): BigDecimal? = parts.mapNotNull { num(it[key], where) }
            .reduceOrNull(BigDecimal::add)?.let { signed(it, negative) }
        fun requiredTaxAmount(key: String, what: String): BigDecimal = signed(
            parts.map { requiredNum(it, key, "$where $what") }.reduce(BigDecimal::add),
            negative,
        )
        val net = requiredTaxAmount("net", "net")
        val vat = requiredTaxAmount("vat", "VAT")
        // Pages without a `Total` column print the line's final amount (checked below).
        val printsFinal = "Total" !in c && Labels.LINE_FINAL_ELISE in c
        val totalKey = if (printsFinal) Labels.LINE_FINAL_ELISE else "Total"
        val gross = requiredNum(c, totalKey, "$where total")
        agree(num(c["NetTotal"] ?: c[Labels.LINE_NET_TOTAL_ELISE], where), net, "$where net")
        agree(num(c["VATTotal"], where), vat, "$where VAT")

        val taxQuantity = num(t["quantity"], where)
        agree(num(c["Quantity"], where), taxQuantity, "$where quantity")
        val quantity = taxQuantity ?: num(c["Quantity"], where)

        val code = t["code"]?.ifEmpty { null }
        agree(c["Code"]?.ifEmpty { null }, code, "$where item code")
        val description = collapseWhitespace(t["description"].orEmpty())
        val commercialDescription = collapseWhitespace(c["Description1"].orEmpty())
        agree(
            commercialDescription.ifEmpty {
                null
            },
            description.ifEmpty { null },
            "$where description",
        )

        val category = normalizeCode(t["vat_category"])
        val rate = lineRate(category, c["VatCategory"], where)

        val unitPrice = num(c["UnitPrice"], where)
        // The line discount in euros, VAT included (column "Έκπτ. 1", observed 2026-11-21; fixture
        // mymarket_7_lines_discount line 7: 1.918 × 7.69 = 14.75, 7.38 off, 7.37 paid). The page
        // prints no value before the discount: it is the total plus the discount, and validation
        // checks it against quantity × unit price (R5) and the discount total (R17); R13 holds
        // by construction.
        val discount = discount(c[Labels.LINE_DISCOUNT], "commercial.line.${Labels.LINE_DISCOUNT}")
        val printedNumber = t["line_number"]?.ifEmpty { null }
        val lineNumber = printedNumber?.takeUnless { numberInOrder } ?: index.toString()
        if (!lineNumber.pyIsDigit()) throw FormatChanged("$where: line number '$lineNumber'")
        val raw = LinkedHashMap<String, String>()
        c.forEach { (key, value) -> raw["commercial.$key"] = value }
        parts.forEachIndexed { part, values ->
            val prefix = if (part == 0) "tax" else "tax.part${part + 1}"
            values.forEach { (key, value) -> raw["$prefix.$key"] = value }
        }
        return Line(
            lineNumber = lineNumber.toInt(),
            description = description.ifEmpty { commercialDescription },
            gross = gross,
            quantity = quantity,
            unit = measurementUnit(t["unit_code"]),
            unitCode = normalizeCode(t["unit_code"]),
            unitLabel = c["MeasurementUnit"]?.ifEmpty { null },
            unitPrice = unitPrice,
            // With VAT unless the receipt's lines show otherwise (lines()).
            unitPriceBasis = if (unitPrice != null) PriceBasis.GROSS else PriceBasis.UNKNOWN,
            grossBeforeDiscount = discount?.let { gross + it },
            discount = discount,
            net = net,
            vatCategoryCode = category,
            vatRate = rate,
            vat = vat,
            withheld = taxAmount("withheld"),
            fees = taxAmount("fees"),
            otherTaxes = taxAmount("other_taxes"),
            stampDuty = taxAmount("stamp_duty"),
            digitalFee = taxAmount("digital_fee"),
            deductions = taxAmount("deductions"),
            merchantProductCode = code ?: c["Code"]?.ifEmpty { null },
            lineTypeCode = normalizeCode(t["line_type_code"]),
            annotationCode = normalizeCode(t["detail_type"]),
            vatExemptionCode = normalizeCode(t["vat_exemption"]),
            raw = raw,
        ).also {
            if (printsFinal) {
                requireFinalIsGross(it, where)
                // Read as the line's gross; with a `Total` column it stays format drift.
                this.c.unknown.remove("commercial.line.${Labels.LINE_FINAL_ELISE}")
            }
        }
    }

    /**
     * [Labels.LINE_FINAL_ELISE] is named a net; it is read as the line's gross only when it is the
     * line's net plus its taxes. Anything else is a meaning not seen yet.
     */
    private fun requireFinalIsGross(line: Line, where: String) {
        if ((lineExpectedGross(line) - line.gross).abs() > LINE_TOLERANCE) {
            throw FormatChanged("$where: the final amount is not the line's net plus its taxes")
        }
    }

    /**
     * A tax-view amount of a line: on a [negative] line (type [NEGATIVE_VALUES_LINE_TYPE], a
     * discount) the tax view prints it without its minus sign, which the commercial view prints
     * (s1ecos, observed 2026-12-01: "4,42" in the tax view, "-4,42" in the commercial one). An
     * amount printed with its sign is read as printed. Quantities are never signed.
     */
    private fun signed(value: BigDecimal, negative: Boolean): BigDecimal =
        if (negative && value.signum() > 0) value.negate() else value

    /**
     * The line's VAT rate: the tax view's category decides it, and the commercial column must
     * allow it. That column prints the rate ("24") or, since 2026-11-27 on some merchants' pages,
     * the category's name with its mainland and island rates ("ΦΠΑ Κανονικός (24/17)%"), which
     * alone cannot tell the two apart.
     */
    fun lineRate(category: String?, commercial: String?, where: String): BigDecimal? {
        val rates = commercialRates(commercial, where)
        if (!isKnownVatCategory(category)) return rates?.singleOrNull()
        val official = vatRate(category)
        if (official != null && rates != null && rates.none { it.compareTo(official) == 0 }) {
            throw InconsistentSource("$where VAT rate differs between the commercial and tax views")
        }
        return official
    }

    /** The rates the commercial "Κατηγορία Φ.Π.Α" column allows, or null when it is empty. */
    fun commercialRates(text: String?, where: String): List<BigDecimal>? {
        val label = text?.let { VAT_CATEGORY_RATES.find(it) }
        // "24.0" is 24, as the other forms read it ("20.0" stays 20, not 2E+1).
        val pointRate = text?.let { POINT_RATE.matchEntire(it) }
            ?.let { BigDecimal(it.groupValues[1]).stripTrailingZeros() }
            ?.let { it.setScale(maxOf(it.scale(), 0)) }
        return when {
            label != null -> label.groupValues[1].split('/').map { BigDecimal(it) }
            pointRate != null -> listOf(pointRate)
            else -> num(text, where)?.let(::listOf)
        }
    }

    fun totals(): Totals {
        val s = t.summary
        val gross = requiredNum(s, "gross", "tax.summary.gross")
        val net = num(s["net"], "summary")
        val vat = num(s["vat"], "summary")
        agree(num(c.summary["TotalGrossValue"], "summary"), gross, "gross total")
        agree(num(c.summary["TotalNetAmount"], "summary"), net, "net total")
        agree(num(c.summary["TotalVATAmount"], "summary"), vat, "VAT total")
        return Totals(
            gross = gross,
            net = net,
            vat = vat,
            withheld = num(s["withheld"], "summary"),
            fees = num(s["fees"], "summary"),
            otherTaxes = num(s["other_taxes"], "summary"),
            stampDuty = num(s["stamp_duty"], "summary"),
            digitalFee = num(s["digital_fee"], "summary"),
            deductions = num(s["deductions"], "summary"),
            // "Σύνολο Εκπτώσεων" (commercial view only).
            discount = allowances,
        )
    }

    fun vatBreakdown(lines: List<Line>): List<VatEntry> {
        // Rates are keyed by value ("24" and "24.00" are one key).
        val codeByRate = lines.associate { it.vatRate?.stripTrailingZeros() to it.vatCategoryCode }
        return c.vatBreakdown.map { row ->
            val rate = num(row["Percentage"], "VAT breakdown")
            VatEntry(
                rate = rate,
                categoryCode = codeByRate[rate?.stripTrailingZeros()],
                net = requiredNum(row, "UnderlyingValue", "VAT breakdown net"),
                vat = requiredNum(row, "VatAmount", "VAT breakdown amount"),
            )
        }
    }

    fun payments(): List<Payment> {
        // Tax-view payments are authoritative. Commercial rows are paired with them by position,
        // and only when both views list the same number of payments.
        if (t.payments.isNotEmpty()) {
            val sameCount = c.payments.size == t.payments.size
            val commercialRows: List<Map<String, String>> = if (sameCount) {
                c.payments
            } else {
                List(
                    t.payments.size,
                ) {
                    emptyMap()
                }
            }
            return t.payments.zip(commercialRows).map { (row, commercial) ->
                val paid = requiredNum(row, "amount", "payment amount")
                agree(num(commercial["Amount"], "payment"), paid, "payment amount")
                agree(
                    num(commercial["TipAmount"], "payment tip"),
                    num(row["tip"], "payment tip"),
                    "payment tip",
                )
                // A missing or zero tip ("0,00") becomes "0".
                val tip =
                    num(row["tip"], "payment tip")?.takeIf { it.signum() != 0 } ?: BigDecimal("0")
                Payment(
                    amount = paid,
                    method = mydataPaymentMethod(row["method_code"]),
                    methodCode = normalizeCode(row["method_code"]),
                    methodLabel = commercial["PaymentMethodType"]?.ifEmpty { null },
                    tip = tip,
                )
            }
        }
        return c.payments.map { row ->
            Payment(
                amount = requiredNum(row, "Amount", "payment amount"),
                method = labelPaymentMethod(row["PaymentMethodType"]),
                methodLabel = row["PaymentMethodType"]?.ifEmpty { null },
                tip = num(row["TipAmount"], "payment tip")?.takeIf { it.signum() != 0 }
                    ?: BigDecimal("0"),
            )
        }
    }

    /**
     * Allowlisted, personal-data-free extraction kept with the receipt. Only known fields
     * are kept: an unknown field is reported by name in
     * `unknownFields`, never stored with its value. The free-text miscellaneous section is not kept.
     */
    fun payload(): JsonObject {
        fun only(section: String, values: Map<String, String>) =
            json(values.filterKeys { it in Labels.COMMERCIAL_KNOWN.getValue(section) })
        return buildJsonObject {
            put(
                "commercial",
                buildJsonObject {
                    put("issuer", only("header", c.issuer))
                    put("head_office", only("header", c.headOffice))
                    put("branch", only("header", c.branch))
                    put("identity", only("identity", c.identity))
                    put("summary", only("summary", c.summary))
                    put("certification", only("certification", c.certification))
                },
            )
            put(
                "tax",
                buildJsonObject {
                    put("header", json(t.header))
                    put("issuer", json(t.issuer))
                    put("summary", json(t.summary))
                    put("identifiers", json(t.identifiers.filterKeys { it != "url" }))
                },
            )
        }
    }
}

/**
 * Some pages print no line discount, only the receipt's [allowances] ("Σύνολο Εκπτώσεων"; a
 * pharmacy e-shop, observed 2026-12-10: 3 × 12,07 = 36,21, paid 17,07, 19,14 off). On such a page
 * (no discount column), when the lines that fall short of quantity × unit price fall short by
 * exactly that sum, each shortfall is its line's discount. Otherwise the lines stay as printed
 * (and validation reports a unit price that does not fit): a line paid more than its quantity ×
 * unit price, or a sum that differs, means the prices are not read the way assumed here.
 */
internal fun withAllowances(lines: List<Line>, allowances: BigDecimal?): List<Line> {
    if (allowances == null || allowances.signum() <= 0) return lines
    // Within a cent is rounding (0.622 kg × 7.21 = 4.4846, printed 4.48), not a discount.
    val shortfalls = lines.map { line -> shortfall(line)?.takeIf { it.abs() > LINE_TOLERANCE } }
    val sum = shortfalls.filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)
    val explained =
        shortfalls.all { it == null || it.signum() > 0 } && sum.compareTo(allowances) == 0
    return if (!explained) {
        lines
    } else {
        lines.zip(shortfalls).map { (line, off) ->
            off?.let { line.copy(grossBeforeDiscount = line.gross + it, discount = it) } ?: line
        }
    }
}

/** The tax-view fields that name an item: its lines' parts agree on all of them. */
private val ITEM_KEYS =
    listOf("line_type_code", "code", "description", "quantity", "unit_code", "vat_category")

/**
 * The tax view's lines of each [commercial] line, in order: the shortest run of consecutive tax
 * lines of one item (an item code, and the same [ITEM_KEYS]) whose nets, read with [amount], add
 * up to the commercial line's net; one tax line when there is none (or no net). An electronics
 * chain prints a carrier bag as one line of 0,30 while its tax view splits it into the bag (0,17
 * + 0,04 VAT) and its environmental fee (0,07 + 0,02 VAT), observed 2026-12-14. Read so only when
 * the views count different lines; each sum is still checked against the commercial line. Tax
 * lines left over are lines of their own, so the views then disagree.
 */
internal fun itemParts(
    commercial: List<Map<String, String>>,
    tax: List<Map<String, String>>,
    amount: (String?) -> BigDecimal?,
): List<List<Map<String, String>>> {
    val items = mutableListOf<List<Map<String, String>>>()
    var next = 0
    for (line in commercial.take(tax.size)) {
        if (next == tax.size) break
        val net = amount(line["NetTotal"] ?: line[Labels.LINE_NET_TOTAL_ELISE])
        val item = partsAt(tax.subList(next, tax.size), net, amount)
        items += item
        next += item.size
    }
    return items + tax.drop(next).map(::listOf)
}

/** The parts at the start of [tax] of a commercial line of [net] ([itemParts]). */
private fun partsAt(
    tax: List<Map<String, String>>,
    net: BigDecimal?,
    amount: (String?) -> BigDecimal?,
): List<Map<String, String>> {
    val first = tax.first()
    if (net == null || first["code"].isNullOrEmpty()) return listOf(first)
    val run = tax.takeWhile { line -> ITEM_KEYS.all { line[it] == first[it] } }
    // Unsigned: a discount line's tax view prints its amounts without their sign.
    val nets = run.map { amount(it["net"])?.abs() }
    val size = (1..run.size).firstOrNull { size ->
        val partNets = nets.take(size)
        val sum = partNets.filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)
        partNets.all { it != null } && sum.compareTo(net.abs()) == 0
    }
    return run.take(size ?: 1)
}

/** Quantity × unit price (to the cent) minus the line's gross, or null without either. */
private fun shortfall(line: Line): BigDecimal? {
    val price = line.unitPrice ?: return null
    val quantity = line.quantity ?: return null
    return (quantity * price).setScale(CENT_SCALE, RoundingMode.HALF_UP) - line.gross
}

private fun json(values: Map<String, String>): JsonObject = JsonObject(
    values.mapValues { (_, value) ->
        JsonPrimitive(value)
    },
)

private fun address(fields: Map<String, String>): Address? {
    if (fields.values.none { it.isNotEmpty() }) return null
    return Address(
        street = fields["Street"]?.ifEmpty { null },
        number = fields["Number"]?.ifEmpty { null },
        city = fields["City"]?.ifEmpty { null },
        postalCode = fields["Postal"]?.ifEmpty { null },
        country = fields["Country"]?.ifEmpty { null },
    )
}
