package io.eksoda.engine.providers.iview

import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.canonical.Address
import io.eksoda.engine.canonical.Branch
import io.eksoda.engine.canonical.CanonicalReceipt
import io.eksoda.engine.canonical.Coverage
import io.eksoda.engine.canonical.Document
import io.eksoda.engine.canonical.Identity
import io.eksoda.engine.canonical.IssueTime
import io.eksoda.engine.canonical.Line
import io.eksoda.engine.canonical.Party
import io.eksoda.engine.canonical.Payment
import io.eksoda.engine.canonical.PriceBasis
import io.eksoda.engine.canonical.Totals
import io.eksoda.engine.canonical.VatEntry
import io.eksoda.engine.mydata.requirePurchase
import io.eksoda.engine.providers.Layout
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.providers.amount
import io.eksoda.engine.providers.childCells
import io.eksoda.engine.providers.keyOf
import io.eksoda.engine.providers.labelMap
import io.eksoda.engine.providers.linesOf
import io.eksoda.engine.providers.parseWithLayouts
import io.eksoda.engine.providers.required
import io.eksoda.engine.providers.textOf
import io.eksoda.engine.text.Culture
import io.eksoda.engine.text.DateFormatError
import io.eksoda.engine.text.DateOrder
import io.eksoda.engine.text.normalizeText
import io.eksoda.engine.text.parseDate
import io.eksoda.engine.text.pyLocalToOffset
import io.eksoda.engine.text.pyRegex
import io.eksoda.engine.vocabulary.documentType
import io.eksoda.engine.vocabulary.paymentMethod
import io.eksoda.engine.vocabulary.unit
import io.eksoda.engine.vocabulary.vatCategoryForRate
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalTime
import java.time.ZoneId
import org.jsoup.nodes.Document as HtmlDocument

// iView receipt page → CanonicalReceipt.
//
// The page (observed 2026-12-03, an e-shop's retail receipt) has two renderings of the receipt:
// a summary card (issuer, buyer, totals, UID, MARK) and the printable document
// (#printable_html_pdf): the provider block with MARK and UID, a header cell of labeled lines
// (type, series, number, date, payment method), the issuer's and the buyer's cells, the lines
// table (unit price and value before VAT, VAT rate, total), the totals and the VAT breakdown, and
// the receipt's own link. The receipt is read from the printable document; the card must agree
// on issuer, UID, MARK and amounts (cross-checked). Amounts have a decimal point. The date has no
// time of day. The buyer, the delivery details and the remarks are never read.

public const val PARSER_VERSION: String = "iview/1"

private val CULTURE = Culture.EN
private val SOURCE_TZ: ZoneId = ZoneId.of("Europe/Athens")

/** The printable document. */
internal const val PRINTABLE: String = "#printable_html_pdf"
private val NOT_FOUND = normalizeText("Δεν βρέθηκε παραστατικό")

private val HEADER_FIELDS: Map<String, String> = linkedMapOf(
    "Σειρά" to "series",
    "Αριθμός" to "number",
    "Ημ/νια έκδοσης" to "issued_date",
    "Τρόπος πληρωμής" to "payment",
)
private val ISSUER_FIELDS: Map<String, String> = linkedMapOf(
    "ΑΦΜ" to "vat",
    "ΔΟΥ" to "tax_office",
    "ΤΗΛ" to "phone",
    "Email" to "email",
)
private val LINE_COLUMNS: Map<String, String> = linkedMapOf(
    "Περιγραφή" to "description",
    "ΜΜ" to "unit",
    "Ποσότ." to "quantity",
    "Τιμή μον." to "unit_price",
    "Αξία προ έκπτ." to "value_before_discount",
    "Εκπτ." to "discount",
    "Καθαρή αξία" to "net",
    "Συντ. ΦΠΑ%" to "vat_rate",
    "Συνολική Αξία" to "gross",
)
private val TOTAL_FIELDS: Map<String, String> = linkedMapOf(
    "ΣΥΝΟΛΙΚΗ ΚΑΘΑΡΗ ΑΞΙΑ" to "net",
    "ΣΥΝΟΛΟ ΦΠΑ" to "vat",
    "ΠΛΗΡΩΤΕΟ" to "payable",
    "ΣΥΝΟΛΙΚΗ ΑΞΙΑ" to "gross",
)
private val VAT_COLUMNS = listOf("ΚΑΘΑΡΗ ΑΞΙΑ €", "ΣΥΝ. ΦΠΑ % €", "ΠΟΣΟ ΦΠΑ €", "ΤΕΛΙΚΗ ΑΞΙΑ €")
    .map(::keyOf)
private val LINES_TOTAL = keyOf("ΣΥΝΟΛΟ")
private val VAT_TITLE = keyOf("ΑΝΑΛΥΣΗ ΦΠΑ")
private val PAYABLE = keyOf("ΠΛΗΡΩΤΕΟ")
private val VAT_LABEL = keyOf("ΑΦΜ")

/** The first line of the buyer's cell. */
internal const val BUYER_TITLE: String = "ΠΕΛΑΤΗΣ"

private val MARK = pyRegex("""ΜΑΡΚ\s*:?\s*(\d{1,20})""")
private val UID = pyRegex("""UID\s*:\s*([0-9A-F]{40})""")

/** A Greek address ending in its postal code and country: street and town, postal code. */
private val ADDRESS = pyRegex("""^(?<street>.+?)\s+(?<postal>\d{5})(?:\s+\S+)?$""")

/** The page as observed 2026-12-03. */
internal object IviewLayoutV1 : Layout {
    override val name: String = PARSER_VERSION

    override fun matches(document: HtmlDocument): Boolean = document.selectFirst(PRINTABLE) != null

    override fun parse(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt =
        build(document, identity)
}

/** Newest first. */
public val LAYOUTS: List<Layout> = listOf(IviewAppLayout, IviewLayoutV1)

public fun parseHtml(html: String, identity: UrlIdentity): CanonicalReceipt {
    val document = io.eksoda.engine.providers.parseHtml(html)
    val printable = document.selectFirst(PRINTABLE) != null
    if (!printable && (NOT_FOUND in normalizeText(textOf(document)) || appSaysNotFound(document))) {
        throw ReceiptNotFound("iView has no document with this code")
    }
    return parseWithLayouts(document, identity, LAYOUTS)
}

private fun num(text: String?, where: String): BigDecimal =
    amount(text, CULTURE, where) ?: throw FormatChanged("missing required field $where")

/** A line "label : value" split at its first colon; null without one. */
private fun labeled(line: String): Pair<String, String>? =
    if (':' in line) line.substringBefore(':') to line.substringAfter(':').trim() else null

private val ISSUED_LABEL = keyOf("Ημ/νια έκδοσης")

/**
 * The header cell: the first cell with a line labeled "Ημ/νια έκδοσης". Not every receipt has a
 * series ("Σειρά"), but every one has an issue date.
 */
private fun headerCell(printable: Element): Element? = printable.select("td").firstOrNull { cell ->
    linesOf(cell).any { line -> labeled(line)?.let { keyOf(it.first) } == ISSUED_LABEL }
}

private fun build(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt {
    val printable = checkNotNull(document.selectFirst(PRINTABLE))
    // The canonical URL was produced by recognize(), so it always has a code.
    requirePrintedLink(printable, checkNotNull(codeOf(identity.canonicalUrl)))
    val card = Card.of(document)
    val unknown = LinkedHashMap<String, String>()

    val issuer = issuer(printable, unknown)
    if (issuer.vatNumber != card.vat) {
        throw InconsistentSource("the summary names another issuer than the document")
    }
    val headerCell = headerCell(printable) ?: throw FormatChanged("no document header")
    val headerLines = linesOf(headerCell)
    val (header, headerUnknown) = labelMap(headerLines.mapNotNull(::labeled), HEADER_FIELDS)
    headerUnknown.forEach { (label, value) -> unknown["header.$label"] = value }
    // The page is the linked receipt; a delivery note is refused before its amounts are read.
    val typeLabel = headerLines.first()
    val (typeCode, kind) = documentType(typeLabel)
    requirePurchase(typeCode)

    val provider = provider(printable)
    if (provider.first != card.uid || provider.second != card.mark) {
        throw InconsistentSource("the summary's UID or MARK differs from the document's")
    }
    val totals = totals(printable, unknown)
    val gross = num(totals["gross"], "total")
    val payable = num(totals["payable"], "amount payable")
    if (gross.compareTo(card.gross) != 0 || payable.compareTo(card.payable) != 0) {
        throw InconsistentSource("the summary's amounts differ from the document's")
    }
    val issuedDate = try {
        parseDate(required(header, "issued_date", "issue date"), DateOrder.DMY)
    } catch (exception: DateFormatError) {
        throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
    }
    val paymentLabel = header["payment"]?.ifEmpty { null }
    val method = paymentLabel?.let(::paymentMethod)
    if (paymentLabel != null &&
        method == null
    ) {
        unknown["payment_label.$paymentLabel"] = paymentLabel
    }
    val series = header["series"]?.ifEmpty { null }
    val number = header["number"]?.ifEmpty { null }

    return CanonicalReceipt(
        providerCode = PROVIDER_CODE,
        parserVersion = PARSER_VERSION,
        culture = CULTURE.code,
        sourceUrl = identity.canonicalUrl,
        issuer = issuer.party,
        branch = issuer.address?.let { Branch(address = it) },
        document = Document(
            kind = kind,
            typeCode = typeCode,
            typeLabel = typeLabel,
            series = series,
            number = number,
            formattedNumber = if (series != null && number != null) "$series-$number" else number,
            issuedAt = pyLocalToOffset(issuedDate.atTime(LocalTime.MIDNIGHT), SOURCE_TZ),
            issuedDate = issuedDate,
            currency = "EUR",
        ),
        identity = Identity(uid = provider.first, mark = provider.second),
        totals = Totals(
            gross = gross,
            net = totals["net"]?.let { num(it, "net total") },
            vat = totals["vat"]?.let { num(it, "VAT total") },
        ),
        lines = lines(printable),
        vatBreakdown = vatBreakdown(printable),
        payments = paymentLabel?.let {
            listOf(Payment(amount = payable, method = method, methodLabel = it))
        }.orEmpty(),
        coverage = Coverage(
            lineItems = true,
            lineTaxAmounts = false,
            officialCodes = false,
            mydataRegistered = true,
            issueTime = IssueTime.DATE_ONLY,
            crossChecked = true,
        ),
        unknownFields = unknown,
    )
}

/** The printed link ("Online επιβεβαίωση αυθεντικότητας") must be the link's own code. */
private fun requirePrintedLink(printable: Element, code: String) {
    val printed = printable.select("a[href]").firstNotNullOfOrNull { codeOf(it.attr("href")) }
        ?: throw InconsistentSource("the page does not print the receipt's link")
    if (printed != code) throw InconsistentSource("the page prints another receipt's link")
}

/** The summary card's values, compared with the printable document's. */
private class Card(
    val vat: String,
    val uid: String,
    val mark: String,
    val gross: BigDecimal,
    val payable: BigDecimal,
) {
    companion object {
        fun of(document: HtmlDocument): Card {
            fun text(selector: String, where: String) =
                textOf(document.selectFirst(selector)).ifEmpty {
                    throw FormatChanged("missing required field summary $where")
                }
            // Two amounts share the id: the total, then the amount payable.
            val amounts = document.select("p#price_value").map(::textOf)
            return Card(
                vat = text("#company_afm", "issuer VAT"),
                uid = text("#uid_code", "UID"),
                mark = text("#mark_code", "MARK"),
                gross = num(amounts.getOrNull(0), "summary total"),
                payable = num(amounts.getOrNull(1), "summary amount payable"),
            )
        }
    }
}

/** UID and MARK from the provider block ("… ΜΑΡΚ <mark> UID: <uid> AUTH CODE: …"). */
private fun provider(printable: Element): Pair<String, String> {
    val block = printable.select("td").map(::textOf).firstOrNull { UID.containsMatchIn(it) }
        ?: throw FormatChanged("missing required field UID")
    val mark = MARK.find(block) ?: throw FormatChanged("missing required field MARK")
    return checkNotNull(UID.find(block)).groupValues[1] to mark.groupValues[1]
}

private class Issuer(val party: Party, val address: Address?) {
    val vatNumber: String get() = party.vatNumber
}

/**
 * The issuer's cell: its name, its activity, then labeled lines (VAT, tax office, phone, email)
 * and its address, the one unlabeled line among them.
 */
private fun issuer(printable: Element, unknown: MutableMap<String, String>): Issuer {
    val cell = printable.select("td")
        .firstOrNull { cell ->
            val lines = linesOf(cell)
            lines.firstOrNull() != BUYER_TITLE &&
                lines.any { labeled(it)?.first?.let(::keyOf) == VAT_LABEL }
        } ?: throw FormatChanged("missing required field issuer VAT")
    val lines = linesOf(cell)
    // The first line is the name, even when it has a colon ("X: Y IKE").
    val rest = lines.drop(1)
    val firstLabeled = rest.indexOfFirst { labeled(it) != null }.takeIf { it >= 0 } ?: rest.size
    val (values, others) = labelMap(rest.mapNotNull(::labeled), ISSUER_FIELDS)
    others.forEach { (label, value) -> unknown["issuer.$label"] = value }
    val address = rest.drop(firstLabeled).firstOrNull { labeled(it) == null }
    return Issuer(
        party = Party(
            countryCode = "GR",
            vatNumber = required(values, "vat", "issuer VAT"),
            legalName = lines.first(),
            activity = rest.subList(0, firstLabeled).joinToString(" ").ifEmpty { null },
            taxOffice = values["tax_office"]?.ifEmpty { null },
        ),
        address = address?.let(::address),
    )
}

private fun address(line: String): Address {
    val match = ADDRESS.matchEntire(line) ?: return Address(street = line)
    return Address(
        street = checkNotNull(match.groups["street"]).value,
        postalCode = checkNotNull(match.groups["postal"]).value,
    )
}

/** The lines table: a heading row, one row per line, then the "ΣΥΝΟΛΟ" row. */
private fun lines(printable: Element): List<Line> {
    val table = printable.select("table").firstOrNull { table ->
        val heading: Element? = table.selectFirst("tr")
        heading != null &&
            childCells(heading, "td").map { keyOf(textOf(it)) }
                .containsAll(LINE_COLUMNS.keys.map(::keyOf))
    } ?: throw FormatChanged("no lines table")
    val rows = table.select("tr").map { childCells(it, "td") }
    val columns = rows.first().map { keyOf(textOf(it)) }
    val keys = LINE_COLUMNS.entries.associate { (label, key) ->
        key to columns.indexOf(keyOf(label))
    }
    val lines = rows.drop(1)
        .takeWhile { cells -> cells.firstOrNull()?.let { keyOf(textOf(it)) } != LINES_TOTAL }
        .mapIndexed { index, cells ->
            if (cells.size !=
                columns.size
            ) {
                throw FormatChanged("line ${index + 1} has other columns")
            }
            line(index + 1, keys.mapValues { (_, column) -> textOf(cells[column]) })
        }
    if (lines.isEmpty()) throw FormatChanged("no lines")
    return lines
}

private fun line(number: Int, values: Map<String, String>): Line {
    val rate = num(values["vat_rate"], "line $number VAT rate")
    return Line(
        lineNumber = number,
        description = required(values, "description", "line $number description"),
        gross = num(values["gross"], "line $number total"),
        quantity = num(values["quantity"], "line $number quantity"),
        unit = unit(values["unit"]),
        unitLabel = values["unit"]?.ifEmpty { null },
        // Prices and values before the discount are before VAT.
        unitPrice = num(values["unit_price"], "line $number unit price"),
        unitPriceBasis = PriceBasis.NET,
        net = num(values["net"], "line $number net"),
        vatRate = rate,
        vatCategoryCode = vatCategoryForRate(rate),
        raw = values.filterKeys { it != "description" },
    )
}

/** The totals: label and value in each row's last two cells, after the heading row. */
private fun totals(printable: Element, unknown: MutableMap<String, String>): Map<String, String> {
    val table = printable.select("table").firstOrNull { table ->
        table.select("td").any { keyOf(textOf(it)) == PAYABLE }
    } ?: throw FormatChanged("no totals")
    val pairs = table.select("tr").drop(1)
        .map { childCells(it, "td") }
        .filter { it.size >= 2 }
        .map { cells -> textOf(cells[cells.size - 2]) to textOf(cells.last()) }
    val (values, others) = labelMap(pairs, TOTAL_FIELDS)
    others.forEach { (label, value) -> unknown["totals.$label"] = value }
    return values
}

/** The VAT breakdown: a title row, the column labels, then one row per rate. */
private fun vatBreakdown(printable: Element): List<VatEntry> {
    val table = printable.select("table").firstOrNull { table ->
        keyOf(textOf(table.selectFirst("tr"))) == VAT_TITLE
    } ?: return emptyList()
    val rows = table.select("tr").map { childCells(it, "td") }
    if (rows.getOrNull(1)?.map { keyOf(textOf(it)) } != VAT_COLUMNS) {
        throw FormatChanged("the VAT breakdown has other columns")
    }
    return rows.drop(2).map { cells ->
        if (cells.size !=
            VAT_COLUMNS.size
        ) {
            throw FormatChanged("a VAT breakdown row is not readable")
        }
        val (net, rate, vat) = cells.map(::textOf)
        val percent = num(rate.removeSuffix("%").trim(), "VAT breakdown rate")
        VatEntry(
            net = num(net, "VAT breakdown net"),
            vat = num(vat, "VAT breakdown VAT"),
            rate = percent,
            categoryCode = vatCategoryForRate(percent),
        )
    }
}
