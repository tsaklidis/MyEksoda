package io.eksoda.engine.providers.rapidsign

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
import io.eksoda.engine.mydata.requirePurchase
import io.eksoda.engine.providers.Layout
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.providers.parseWithLayouts
import io.eksoda.engine.providers.textOf
import io.eksoda.engine.text.Culture
import io.eksoda.engine.text.DateFormatError
import io.eksoda.engine.text.DateOrder
import io.eksoda.engine.text.collapseWhitespace
import io.eksoda.engine.text.normalizeText
import io.eksoda.engine.text.parseDecimal
import io.eksoda.engine.text.parseLocalDatetime
import io.eksoda.engine.text.pyRegex
import io.eksoda.engine.vocabulary.documentType
import io.eksoda.engine.vocabulary.paymentMethod
import io.eksoda.engine.vocabulary.vatCategoryForRate
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.math.BigDecimal
import java.time.ZoneId
import kotlin.text.RegexOption.IGNORE_CASE
import org.jsoup.nodes.Document as HtmlDocument

// RapidSign receipt page → CanonicalReceipt.
//
// The page shows the receipt as the merchant's till printed it: 32 columns of monospaced text in
// div#RAWReceipt, one <br> per printed line (observed 2026-12-03, a mini market's retail
// receipt). Labels are Greek, amounts have a decimal comma and a trailing "€". A line prints its
// amount and VAT rate; a quantity other than one goes on a second line ("2,000 x 2,38€ 4,76€").
// No net or VAT amounts and no VAT breakdown are printed, so those stay unknown (coverage). The
// footer prints the MARK and the UID, then the provider's authentication code and signature,
// which are never read. The receipt's QR code, drawn by a script, holds its own link.

public const val PARSER_VERSION: String = "rapidsign/1"

private val CULTURE = Culture.EL
private val SOURCE_TZ: ZoneId = ZoneId.of("Europe/Athens")

/** The printed receipt. */
internal const val RECEIPT: String = "#RAWReceipt"

/** The page pads its columns with no-break spaces. */
internal val NO_BREAK_SPACE: Char = Char(0xA0)

/** RapidSign's answer for a document it does not hold (yet): "its synchronization is pending". */
private val PENDING = normalizeText("εκκρεμεί ο συγχρονισμός του παραστατικού")

/** The receipt's own link, in the script that draws its QR code. */
private val QR_LINK =
    Regex("""https://invoices\.rapidsign\.gr/invoices/preview/qr/[0-9a-f/-]+""", IGNORE_CASE)

private const val AMOUNT = """-?(?:\d{1,3}(?:\.\d{3})+|\d+),\d{2}"""
private const val QUANTITY = """-?(?:\d{1,3}(?:\.\d{3})+|\d+),\d{3}"""
private const val RATE = """\d{1,2}(?:,\d{1,2})?"""

// Header: the issuer's name first, then its address and these labeled lines.
private val VAT_LINE = pyRegex("""^Α\.Φ\.Μ\.\s*:\s*(\d{9})$""")
private val TAX_OFFICE_LINE = pyRegex("""^Δ\.Ο\.Υ\.\s*:\s*(.+)$""")
private val POSTAL_LINE = pyRegex("""^ΤΚ\s*:\s*(\d{5})(?:\D.*)?$""")
private val HEADER_LINES = listOf(VAT_LINE, TAX_OFFICE_LINE, POSTAL_LINE)

// The document type is the line before the date.
private val ISSUED_LINE = pyRegex("""^ΗΜΕΡ\.\s*ΩΡΑ\s+(.+)$""")
private val SERIES_LINE = pyRegex("""^ΣΕΙΡΑ\s+(\S+)$""")

// Items, between two separator lines under the column headings.
private val ITEMS_HEADER = pyRegex("""^Προϊόντα\s+Αξία\s+ΦΠΑ$""")
private val SEPARATOR = pyRegex("""^-(?:\s*-){3,}$""")
private val ITEM_LINE = pyRegex("""^(.+?)\s+($AMOUNT)€\s+($RATE)%$""")
private val ITEM_NAME_LINE = pyRegex("""^(.+?)\s+($RATE)%$""")
private val QUANTITY_LINE = pyRegex("""^($QUANTITY)\s+x\s+($AMOUNT)€\s+($AMOUNT)€$""")

// Then the total, the payments and the total quantity.
private val TOTAL_LINE = pyRegex("""^ΣΥΝΟΛΟ\s+($AMOUNT)€$""")
private val PAYMENT_LINE = pyRegex("""^(.+?)\s+($AMOUNT)€$""")
private val QUANTITY_TOTAL_LINE = pyRegex("""^ΣΥΝ\.\s*ΠΟΣΟΤΗΤΑ\s+($QUANTITY)$""")

// Footer. A value too long for its line goes on in the lines below.
private val MARK_LINE = pyRegex("""^Μ\.ΑΡ\.Κ\.\s*:\s*(\d{1,20})$""")
private val UID_LINE = pyRegex("""^Αναγνωριστικό\s*:\s*([0-9A-F]+)$""")
private val HEX_LINE = pyRegex("""^[0-9A-F]+$""")
private const val UID_LENGTH = 40

/** The page as observed 2026-12-03. */
internal object RapidSignLayoutV1 : Layout {
    override val name: String = PARSER_VERSION

    override fun matches(document: HtmlDocument): Boolean = document.selectFirst(RECEIPT) != null

    override fun parse(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt =
        build(document, identity)
}

public val LAYOUTS: List<Layout> = listOf(RapidSignLayoutV1)

public fun parseHtml(html: String, identity: UrlIdentity): CanonicalReceipt {
    val document = io.eksoda.engine.providers.parseHtml(html)
    if (document.selectFirst(RECEIPT) == null && PENDING in normalizeText(textOf(document))) {
        throw ReceiptNotFound("RapidSign does not hold this document (yet)")
    }
    return parseWithLayouts(document, identity, LAYOUTS)
}

/**
 * The printed lines of [receipt], whitespace collapsed, blank lines left out. Text nodes are
 * joined up to each <br>.
 */
internal fun printedLines(receipt: Element): List<String> {
    val lines = mutableListOf(StringBuilder())
    NodeTraversor.traverse(
        NodeVisitor { node, _ ->
            when {
                node is TextNode -> lines.last().append(node.wholeText)
                node is Element && node.normalName() == "br" -> lines += StringBuilder()
            }
        },
        receipt,
    )
    return lines.map { collapseWhitespace(it.toString().replace(NO_BREAK_SPACE, ' ')) }
        .filter { it.isNotEmpty() }
}

private fun num(text: String): BigDecimal = parseDecimal(text, CULTURE)

private fun build(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt {
    // The canonical URL was produced by recognize(), so it always splits.
    val link = checkNotNull(linkOf(identity.canonicalUrl))
    requirePrintedLink(document, link)
    val lines = printedLines(checkNotNull(document.selectFirst(RECEIPT)))

    val issuedIndex = lines.indexOfFirst { ISSUED_LINE.matches(it) }
    if (issuedIndex < 2) throw FormatChanged("no issuer and document type before the date")
    val header = header(lines.subList(0, issuedIndex - 1))
    if (header.vat != link.vat) {
        throw InconsistentSource("the receipt is another issuer's than the link's")
    }
    // The page is the linked receipt; a delivery note is refused before its amounts are read.
    val typeLabel = lines[issuedIndex - 1]
    val (typeCode, kind) = documentType(typeLabel)
    requirePurchase(typeCode)

    val issuedAt = try {
        parseLocalDatetime(
            checkNotNull(ISSUED_LINE.matchEntire(lines[issuedIndex])).groupValues[1],
            CULTURE,
            DateOrder.DMY,
            SOURCE_TZ,
        )
    } catch (exception: DateFormatError) {
        throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
    }
    val printedNumber =
        lines.getOrNull(issuedIndex + 1)?.let(SERIES_LINE::matchEntire)?.groupValues?.get(1)

    val itemsStart = lines.indexOfFirst { ITEMS_HEADER.matches(it) }
    if (itemsStart < issuedIndex || !SEPARATOR.matches(lines.getOrNull(itemsStart + 1).orEmpty())) {
        throw FormatChanged("no item list")
    }
    val itemsEnd = (itemsStart + 2 until lines.size).firstOrNull { SEPARATOR.matches(lines[it]) }
        ?: throw FormatChanged("the item list does not end")
    val items = items(lines.subList(itemsStart + 2, itemsEnd))

    val summary = summary(lines.subList(itemsEnd + 1, lines.size))
    val soldQuantity = items.fold(BigDecimal("0")) { sum, line ->
        sum + checkNotNull(line.quantity)
    }
    if (soldQuantity.compareTo(summary.quantity) != 0) {
        throw FormatChanged("the item quantities do not add up to the printed total quantity")
    }
    val footer = footer(summary.footer)

    return CanonicalReceipt(
        providerCode = PROVIDER_CODE,
        parserVersion = PARSER_VERSION,
        culture = CULTURE.code,
        sourceUrl = identity.canonicalUrl,
        issuer = Party(
            countryCode = "GR",
            vatNumber = header.vat,
            legalName = header.name,
            taxOffice = header.taxOffice,
        ),
        branch = header.address?.let { Branch(address = it) },
        document = Document(
            kind = kind,
            typeCode = typeCode,
            typeLabel = typeLabel,
            series = printedNumber?.substringBeforeLast('-', "")?.ifEmpty { null },
            number = printedNumber?.substringAfterLast('-'),
            formattedNumber = printedNumber,
            issuedAt = issuedAt,
            issuedDate = issuedAt.toLocalDate(),
            currency = "EUR",
        ),
        identity = Identity(uid = footer.uid, mark = footer.mark),
        totals = Totals(gross = summary.gross),
        lines = items,
        payments = summary.payments,
        coverage = Coverage(
            lineItems = true,
            lineTaxAmounts = false,
            officialCodes = false,
            mydataRegistered = true,
            issueTime = IssueTime.EXACT,
            crossChecked = false,
        ),
        providerPayload = buildJsonObject {
            put("quantity_total", JsonPrimitive(summary.quantityText))
        },
        unknownFields = summary.unknown,
    )
}

/** The page's QR code must hold the link's own receipt: the same issuer and document. */
private fun requirePrintedLink(document: HtmlDocument, link: RapidSignLink) {
    val printed = document.select("script")
        .firstNotNullOfOrNull { QR_LINK.find(it.data())?.value }
        ?: throw InconsistentSource("the page does not print the receipt's link")
    if (linkOf(printed) != link) throw InconsistentSource("the page prints another receipt's link")
}

private class Header(
    val name: String,
    val vat: String,
    val taxOffice: String?,
    val address: Address?,
)

/** The issuer: its name on the first line, then the labeled lines and its street. */
private fun header(lines: List<String>): Header {
    fun value(regex: Regex) =
        lines.firstNotNullOfOrNull { regex.matchEntire(it)?.groupValues?.get(1) }
    val vat = value(VAT_LINE) ?: throw FormatChanged("missing required field issuer VAT")
    val street = lines.drop(1)
        .filter { line -> HEADER_LINES.none { it.matches(line) } }
        .joinToString(", ")
        .ifEmpty { null }
    val postalCode = value(POSTAL_LINE)
    return Header(
        name = lines.first(),
        vat = vat,
        taxOffice = value(TAX_OFFICE_LINE),
        address = if (street == null && postalCode == null) {
            null
        } else {
            Address(street = street, postalCode = postalCode)
        },
    )
}

/** What a line sold: a quantity and unit price when printed (one line per unit otherwise). */
private class Sold(val amount: String, val quantity: String? = null, val unitPrice: String? = null)

private fun items(lines: List<String>): List<Line> {
    val items = mutableListOf<Line>()
    var index = 0
    while (index < lines.size) {
        val number = items.size + 1
        val single = ITEM_LINE.matchEntire(lines[index])
        if (single == null) {
            val named = ITEM_NAME_LINE.matchEntire(lines[index])
            val sold = lines.getOrNull(index + 1)?.let(QUANTITY_LINE::matchEntire)
            if (named == null || sold == null) throw FormatChanged("item $number is not readable")
            val (quantity, unitPrice, amount) = sold.destructured
            items +=
                item(
                    number,
                    named.groupValues[1],
                    named.groupValues[2],
                    Sold(amount, quantity, unitPrice),
                )
            index += 2
        } else {
            val (description, amount, rate) = single.destructured
            items += item(number, description, rate, Sold(amount))
            index += 1
        }
    }
    if (items.isEmpty()) throw FormatChanged("no items")
    return items
}

private fun item(number: Int, description: String, rate: String, sold: Sold): Line {
    val gross = num(sold.amount)
    val vatRate = num(rate)
    return Line(
        lineNumber = number,
        description = description,
        gross = gross,
        quantity = sold.quantity?.let(::num) ?: BigDecimal.ONE,
        unitPrice = sold.unitPrice?.let(::num) ?: gross,
        unitPriceBasis = PriceBasis.GROSS,
        vatRate = vatRate,
        vatCategoryCode = vatCategoryForRate(vatRate),
        raw = buildMap {
            put("amount", sold.amount)
            put("vat_rate", rate)
            sold.quantity?.let { put("quantity", it) }
            sold.unitPrice?.let { put("unit_price", it) }
        },
    )
}

private class Summary(
    val gross: BigDecimal,
    val payments: List<Payment>,
    val quantityText: String,
    val unknown: Map<String, String>,
    /** The lines after the total quantity. */
    val footer: List<String>,
) {
    val quantity: BigDecimal get() = num(quantityText)
}

/** The total, then one line per payment up to the total quantity. */
private fun summary(lines: List<String>): Summary {
    val total = lines.firstOrNull()?.let(TOTAL_LINE::matchEntire)
        ?: throw FormatChanged("missing required field total")
    val quantityIndex = lines.indexOfFirst { QUANTITY_TOTAL_LINE.matches(it) }
    if (quantityIndex < 1) throw FormatChanged("missing required field total quantity")
    val unknown = LinkedHashMap<String, String>()
    val payments = lines.subList(1, quantityIndex).map { line ->
        val match =
            PAYMENT_LINE.matchEntire(line) ?: throw FormatChanged("a payment is not readable")
        val label = match.groupValues[1]
        val method = paymentMethod(label)
        if (method == null) unknown["payment_label.$label"] = label
        Payment(amount = num(match.groupValues[2]), method = method, methodLabel = label)
    }
    return Summary(
        gross = num(total.groupValues[1]),
        payments = payments,
        quantityText = checkNotNull(
            QUANTITY_TOTAL_LINE.matchEntire(lines[quantityIndex]),
        ).groupValues[1],
        unknown = unknown,
        footer = lines.subList(quantityIndex + 1, lines.size),
    )
}

private class Footer(val mark: String?, val uid: String?)

/** The MARK and the UID; the UID goes on in the hex lines below its label. */
private fun footer(lines: List<String>): Footer {
    val mark = lines.firstNotNullOfOrNull { MARK_LINE.matchEntire(it)?.groupValues?.get(1) }
    val uidIndex = lines.indexOfFirst { UID_LINE.matches(it) }
    val uid = if (uidIndex < 0) {
        null
    } else {
        val first = checkNotNull(UID_LINE.matchEntire(lines[uidIndex])).groupValues[1]
        val rest = lines.drop(uidIndex + 1).takeWhile { HEX_LINE.matches(it) }
        (first + rest.joinToString("")).also {
            if (it.length !=
                UID_LENGTH
            ) {
                throw FormatChanged("the UID is not $UID_LENGTH hex digits")
            }
        }
    }
    return Footer(mark = mark, uid = uid)
}
