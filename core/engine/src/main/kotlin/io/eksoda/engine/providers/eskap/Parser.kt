package io.eksoda.engine.providers.eskap

import io.eksoda.engine.FormatChanged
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
import io.eksoda.engine.mydata.DocumentKind
import io.eksoda.engine.mydata.requirePurchase
import io.eksoda.engine.providers.Layout
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.providers.amount
import io.eksoda.engine.providers.childCells
import io.eksoda.engine.providers.keyOf
import io.eksoda.engine.providers.labelMap
import io.eksoda.engine.providers.parseWithLayouts
import io.eksoda.engine.providers.required
import io.eksoda.engine.providers.textOf
import io.eksoda.engine.text.Culture
import io.eksoda.engine.text.DateFormatError
import io.eksoda.engine.text.DateOrder
import io.eksoda.engine.text.normalizeText
import io.eksoda.engine.text.parseDate
import io.eksoda.engine.text.parseLocalDatetime
import io.eksoda.engine.text.pyLocalToOffset
import io.eksoda.engine.text.pyRegex
import io.eksoda.engine.vocabulary.documentType
import io.eksoda.engine.vocabulary.paymentMethod
import io.eksoda.engine.vocabulary.unit
import io.eksoda.engine.vocabulary.vatCategoryForRate
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import org.jsoup.nodes.Document as HtmlDocument

// ESKAP receipt page → CanonicalReceipt.
//
// The page (observed 2026-12-14, a supermarket's retail receipt) is one Bootstrap document of
// titled boxes: the issuer ("Στοιχεία Εκδότη": name, activity, address, the store as
// "<name>: <address>", then labeled VAT number, tax office, phone and email), the document
// ("Στοιχεία Παραστατικού": a list of labels beside a list of values), the buyer
// ("Στοιχεία Συναλλασσόμενου", never read), other details ("Πληροφορίες": the payment method),
// the lines (table#materialTable), the totals, the provider block ("Σήμανση": UID, the provider's
// authentication code, MARK) and the card transactions ("Συναλλαγές EFT/POS", never read). The
// page prints only the issue date; the myDATA transmission time, on the same day, stands in for
// the time of purchase. Amounts have a decimal comma and a euro sign; quantities, unit prices
// (before VAT), VAT rates and discounts a decimal point. The page has one rendering and never
// prints the link's token, so nothing on it can name another receipt than the link.

public const val PARSER_VERSION: String = "eskap/1"

private val SOURCE_TZ: ZoneId = ZoneId.of("Europe/Athens")

/** The lines table: the receipt page's mark. */
internal const val LINES_TABLE: String = "table#materialTable"
private val NOT_FOUND = normalizeText("Το αρχείο δεν βρέθηκε")

internal const val ISSUER_TITLE: String = "Στοιχεία Εκδότη"
internal const val DOCUMENT_TITLE: String = "Στοιχεία Παραστατικού"
internal const val BUYER_TITLE: String = "Στοιχεία Συναλλασσόμενου"
internal const val INFO_TITLE: String = "Πληροφορίες"
internal const val TOTALS_TITLE: String = "Σύνολα Παραστατικού"
internal const val MARKING_TITLE: String = "Σήμανση"
internal const val CARD_TITLE: String = "Συναλλαγές EFT/POS"

private val ISSUER_FIELDS: Map<String, String> = linkedMapOf(
    "Α.Φ.Μ." to "vat_number",
    "Δ.Ο.Υ." to "tax_office",
    "ΤΗΛ." to "phone",
    "email" to "email",
)
private val DOCUMENT_FIELDS: Map<String, String> = linkedMapOf(
    "Είδος Παραστατικού" to "type",
    "Ημερομηνία Διαβίβασης" to "transmitted_at",
    "Ημερομηνία Έκδοσης" to "issue_date",
    "Σειρά Παραστατικού" to "series",
    "Α/Α Παραστατικού" to "number",
)

private val PAYMENT_METHOD = keyOf("Τρόπος Πληρωμής")

/** The rows of "Πληροφορίες" that are known (keys); every other row's value stays unread. */
internal val INFO_KEYS: Set<String> = setOf(PAYMENT_METHOD, keyOf("Έναρξης Αποστολής"))

/** The discount column's key: its separator decides its culture ([discountCulture]). */
private const val DISCOUNT = "discount"

/**
 * Line columns, each with the culture its numbers are printed in (null: text, or the discount).
 */
private val LINE_COLUMNS: Map<String, Pair<String, Culture?>> = linkedMapOf(
    "Κωδικός" to ("item_code" to null),
    "Περιγραφή" to ("description" to null),
    "Μ.Μ." to ("unit" to null),
    "Ποσότητα" to ("quantity" to Culture.EN),
    "Τιμή Μονάδος" to ("unit_price" to Culture.EN),
    "Καθαρή Αξία" to ("net" to Culture.EL),
    "% Φ.Π.Α." to ("vat_rate" to Culture.EN),
    "Αξία Φ.Π.Α." to ("vat" to Culture.EL),
    "Συνολική Αξία" to ("gross" to Culture.EL),
    "Αξία Έκπτωσης" to (DISCOUNT to null),
)
private val LINE_INDEX = LINE_COLUMNS.entries.associate { (label, column) ->
    keyOf(label) to column.first
}
private val LINE_CULTURE = LINE_COLUMNS.values.toMap()
private val REQUIRED_COLUMNS = setOf("description", "net", "vat_rate", "gross")

private val TOTAL_FIELDS: Map<String, String> = linkedMapOf(
    "Καθαρή Αξία" to "net",
    "Αξία Φ.Π.Α." to "vat",
    "Συνολική Αξία" to "gross",
    "Πληρωτέο" to "payable",
)
internal val MARKING_FIELDS: Map<String, String> = linkedMapOf(
    "Αναγνωριστικό Παραστατικού" to "uid",
    "Συμβολοσειρά Αυθεντικοποίησης Παρόχου" to "authentication_code",
    "Μοναδικός Αριθμός Καταχώρησης Παραστατικού" to "mark",
)

private val VAT_NUMBER = pyRegex("""^\d{9}$""")
private val UID = pyRegex("""^[0-9A-F]{40}$""")
private val MARK = pyRegex("""^\d{1,20}$""")

/** An address line: "<street> - <town> - <postal code>". */
private val ADDRESS = pyRegex("""^(?<street>.+?)\s+-\s+(?<city>.+?)\s+-\s+(?<postal>\d{5})$""")

/** The store's line: "<its name>: <address>" (no other unlabeled line has a colon). */
private val STORE = pyRegex("""^[^:]+:\s*(.+)$""")

/** The page as observed 2026-12-14. */
internal object EskapLayoutV1 : Layout {
    override val name: String = PARSER_VERSION

    override fun matches(document: HtmlDocument): Boolean =
        document.selectFirst(LINES_TABLE) != null && section(document, DOCUMENT_TITLE) != null

    override fun parse(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt =
        build(document, identity)
}

public val LAYOUTS: List<Layout> = listOf(EskapLayoutV1)

public fun parseHtml(html: String, identity: UrlIdentity): CanonicalReceipt {
    val document = io.eksoda.engine.providers.parseHtml(html)
    val receipt = document.selectFirst(LINES_TABLE) != null
    if (!receipt && NOT_FOUND in normalizeText(textOf(document))) {
        throw ReceiptNotFound("ESKAP has no document with this token")
    }
    return parseWithLayouts(document, identity, LAYOUTS)
}

/** A required amount (decimal comma, euro sign). */
private fun num(text: String?, where: String): BigDecimal =
    amount(text, Culture.EL, where) ?: throw FormatChanged("missing required field $where")

/** The box under the title [title]: the closest bordered ancestor of the title. */
internal fun section(document: Element, title: String): Element? = document
    .select("span.fw-semibold").firstOrNull { keyOf(textOf(it)) == keyOf(title) }
    ?.parents()?.firstOrNull { it.hasClass("border") }

/** Unknown labels and their values, under [block] and without the label's colon. */
private fun MutableMap<String, String>.record(block: String, others: Map<String, String>) {
    others.forEach { (label, value) -> this["$block.${label.trimEnd(':')}"] = value }
}

private fun requiredSection(document: Element, title: String): Element =
    section(document, title) ?: throw FormatChanged("no block $title")

/** A list of labels beside a list of values, paired in order. */
private fun listPairs(block: Element, where: String): List<Pair<String, String>> {
    val lists = block.select("ul")
    if (lists.size != 2) throw FormatChanged("the $where block is not readable")
    val (labels, values) = lists.map { list -> list.select("li").map(::textOf) }
    if (labels.size != values.size) throw FormatChanged("the $where block is not readable")
    return labels.zip(values)
}

/** One list of label and value items in turn (the label in bold). */
internal fun alternatingPairs(list: Element): List<Pair<Element, Element>> {
    val items = list.select("li")
    return items.withIndex()
        .filter { (index, item) -> item.hasClass("fw-semibold") && index + 1 < items.size }
        .map { (index, item) -> item to items[index + 1] }
}

/** The rows of a table of label and value cells; rows of another shape are left out. */
internal fun tableRows(block: Element): List<Pair<Element, Element>> = block.select("tr")
    .map { childCells(it, "td") }
    .filter { it.size == 2 }
    .map { (label, value) -> label to value }

private fun build(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt {
    val unknown = LinkedHashMap<String, String>()
    val header = header(requiredSection(document, DOCUMENT_TITLE), unknown)
    val (typeCode, kind) = documentType(header.typeLabel)
    if (typeCode == null) unknown["document.type_label"] = header.typeLabel
    // The page is the linked receipt (it never names another); a delivery note is refused before
    // its amounts are read.
    requirePurchase(typeCode)
    val (issuer, store) = issuer(requiredSection(document, ISSUER_TITLE), unknown)
    val totals = totals(requiredSection(document, TOTALS_TITLE), unknown)
    val marking = marking(requiredSection(document, MARKING_TITLE), unknown)
    val lines = lines(document, unknown)
    return CanonicalReceipt(
        providerCode = PROVIDER_CODE,
        parserVersion = PARSER_VERSION,
        culture = Culture.EL.code,
        sourceUrl = identity.canonicalUrl,
        issuer = issuer,
        branch = store?.let { Branch(address = it) },
        document = header.document(typeCode, kind),
        identity = marking,
        totals = Totals(
            gross = num(totals["gross"], "total"),
            net = totals["net"]?.let { num(it, "net total") },
            vat = totals["vat"]?.let { num(it, "VAT total") },
        ),
        lines = lines,
        payments = payments(document, totals["payable"] ?: totals.getValue("gross"), unknown),
        coverage = Coverage(
            lineItems = true,
            lineTaxAmounts = lines.all { it.vat != null },
            officialCodes = false,
            mydataRegistered = true,
            issueTime = header.issueTime,
            crossChecked = false,
        ),
        unknownFields = unknown,
    )
}

/** "Στοιχεία Παραστατικού": type, transmission time, issue date, series and number. */
private class Header(
    val typeLabel: String,
    val series: String?,
    val number: String,
    val issuedDate: LocalDate,
    val transmittedAt: OffsetDateTime?,
) {
    /** The transmission time stands in for the time of purchase when it is on the same day. */
    val issueTime: IssueTime
        get() = if (transmittedAt?.toLocalDate() == issuedDate) {
            IssueTime.APPROXIMATE
        } else {
            IssueTime.DATE_ONLY
        }

    fun document(typeCode: String?, kind: DocumentKind): Document = Document(
        kind = kind,
        typeCode = typeCode,
        typeLabel = typeLabel,
        series = series,
        number = number,
        formattedNumber = series?.let { "$it-$number" } ?: number,
        issuedAt = transmittedAt.takeIf { issueTime == IssueTime.APPROXIMATE }
            ?: pyLocalToOffset(issuedDate.atTime(LocalTime.MIDNIGHT), SOURCE_TZ),
        issuedDate = issuedDate,
        currency = "EUR",
    )
}

private fun header(block: Element, unknown: MutableMap<String, String>): Header {
    val wrapper = block.selectFirst("div.invoice-wrapper")
        ?: throw FormatChanged("no document block")
    val (values, others) = labelMap(listPairs(wrapper, "document"), DOCUMENT_FIELDS)
    unknown.record("document", others)
    return try {
        Header(
            typeLabel = required(values, "type", "type"),
            series = values["series"]?.ifEmpty { null },
            number = required(values, "number", "number"),
            issuedDate = parseDate(required(values, "issue_date", "issue date"), DateOrder.DMY),
            transmittedAt = values["transmitted_at"]?.ifEmpty { null }?.let {
                parseLocalDatetime(it, Culture.EL, DateOrder.DMY, SOURCE_TZ)
            },
        )
    } catch (exception: DateFormatError) {
        throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
    }
}

/** An address line, or null when the line is not one. */
private fun address(line: String): Address? = ADDRESS.matchEntire(line)?.let { match ->
    Address(
        street = checkNotNull(match.groups["street"]).value,
        city = checkNotNull(match.groups["city"]).value,
        postalCode = checkNotNull(match.groups["postal"]).value,
    )
}

/** An address line, read into its parts when it has them, else kept whole as the street. */
private fun addressOf(line: String): Address = address(line) ?: Address(street = line)

/**
 * "Στοιχεία Εκδότη": the name in bold, then unlabeled lines (the activity when printed, the
 * address, the store as "<name>: <address>") and labeled ones (VAT number, tax office, phone,
 * email). Returns the issuer and the store's address. The store's line is told by its colon, the
 * address by its place (the last other line), so an address of another shape is never taken for
 * the activity, nor the store's for the issuer's.
 */
private fun issuer(block: Element, unknown: MutableMap<String, String>): Pair<Party, Address?> {
    val items = block.select("ul > li")
    val name = items.firstOrNull { it.hasClass("fw-semibold") }?.let(::textOf)?.ifEmpty { null }
        ?: throw FormatChanged("missing required field issuer name")
    val (labeled, plain) = items.filterNot { it.hasClass("fw-semibold") }
        .partition { it.select("span").size == 2 }
    val pairs = labeled.map { item ->
        val (label, value) = item.select("span").map(::textOf)
        label to value
    }
    val (values, others) = labelMap(pairs, ISSUER_FIELDS)
    unknown.record("issuer", others)
    val vatNumber = values["vat_number"]?.takeIf { VAT_NUMBER.matches(it) }
        ?: throw FormatChanged("missing required field issuer VAT")
    val (stores, lines) = plain.map(::textOf).filter { it.isNotEmpty() }
        .partition { STORE.matches(it) }
    lines.drop(1).dropLast(1).forEach { unknown["issuer.$it"] = it }
    val party = Party(
        countryCode = "GR",
        vatNumber = vatNumber,
        legalName = name,
        activity = lines.dropLast(1).firstOrNull(),
        taxOffice = values["tax_office"]?.ifEmpty { null },
        address = lines.lastOrNull()?.let(::addressOf),
    )
    val store = stores.firstOrNull()?.let { checkNotNull(STORE.matchEntire(it)).groupValues[1] }
    return party to store?.let(::addressOf)
}

private fun lines(document: HtmlDocument, unknown: MutableMap<String, String>): List<Line> {
    val table = checkNotNull(document.selectFirst(LINES_TABLE))
    val columns = table.select("thead th").map(::textOf)
    if (!columns.mapNotNull { LINE_INDEX[keyOf(it)] }.containsAll(REQUIRED_COLUMNS)) {
        throw FormatChanged("the lines table has other columns")
    }
    val rows = table.select("tbody > tr")
    if (rows.isEmpty()) throw FormatChanged("no lines")
    return rows.mapIndexed { index, row ->
        val cells = childCells(row, "td").map(::textOf)
        if (cells.size != columns.size) throw FormatChanged("line ${index + 1} has other columns")
        line(index + 1, columns.zip(cells), unknown)
    }
}

private fun line(
    number: Int,
    printed: List<Pair<String, String>>,
    unknown: MutableMap<String, String>,
): Line {
    val values = LinkedHashMap<String, String>()
    for ((label, value) in printed) {
        val key = LINE_INDEX[keyOf(label)]
        if (key == null) unknown["line$number.$label"] = value else values[key] = value
    }
    fun decimal(key: String): BigDecimal? = values[key]?.let {
        val culture = if (key == DISCOUNT) discountCulture(it) else checkNotNull(LINE_CULTURE[key])
        amount(it, culture, "line $number $key")
    }
    fun need(key: String, what: String): BigDecimal =
        decimal(key) ?: throw FormatChanged("missing required field line $number $what")
    val rate = need("vat_rate", "VAT rate")
    return Line(
        lineNumber = number,
        description = required(values, "description", "line $number description"),
        gross = need("gross", "total"),
        quantity = decimal("quantity"),
        unit = unit(values["unit"]),
        unitLabel = values["unit"]?.ifEmpty { null },
        unitPrice = decimal("unit_price"),
        unitPriceBasis = PriceBasis.NET,
        discount = decimal(DISCOUNT)?.takeIf { it.signum() != 0 },
        net = need("net", "net"),
        vatRate = rate,
        vatCategoryCode = vatCategoryForRate(rate),
        vat = decimal("vat"),
        merchantProductCode = values["item_code"]?.ifEmpty { null },
        raw = values.filterKeys { it != "description" },
    )
}

/**
 * The discount column's culture: only "0" was seen, printed unlike the amounts (no euro sign,
 * no decimals). A comma is a decimal comma, as in the amounts; otherwise a decimal point, as in
 * the quantities. A number with both ("1,234.50") is read as Greek and refused.
 */
private fun discountCulture(text: String): Culture = if (',' in text) Culture.EL else Culture.EN

/** "Σύνολα Παραστατικού": a list of labels beside a list of values; a blank value is absent. */
private fun totals(block: Element, unknown: MutableMap<String, String>): Map<String, String> {
    val (printed, others) = labelMap(listPairs(block, "totals"), TOTAL_FIELDS)
    unknown.record("totals", others)
    val values = printed.filterValues { it.isNotEmpty() }
    if ("gross" !in values) throw FormatChanged("missing required field total")
    return values
}

/** "Σήμανση": UID, the provider's authentication code (not kept) and MARK. */
private fun marking(block: Element, unknown: MutableMap<String, String>): Identity {
    val list = block.selectFirst("ul") ?: throw FormatChanged("no provider block")
    val pairs = alternatingPairs(list).map { (label, value) -> textOf(label) to textOf(value) }
    val (values, others) = labelMap(pairs, MARKING_FIELDS)
    unknown.record("marking", others)
    return Identity(
        uid = values["uid"]?.takeIf { UID.matches(it) }
            ?: throw FormatChanged("missing required field UID"),
        mark = values["mark"]?.takeIf { MARK.matches(it) }
            ?: throw FormatChanged("missing required field MARK"),
    )
}

/**
 * The payment method ("Πληροφορίες"), paid the amount payable. With more than one method the
 * amounts are not printed apart, so no payment is read. Other rows of the block are only named in
 * the unknown fields: their values (a delivery address would be the buyer's) are never kept.
 */
private fun payments(
    document: HtmlDocument,
    payable: String,
    unknown: MutableMap<String, String>,
): List<Payment> {
    val rows = section(document, INFO_TITLE)?.let(::tableRows).orEmpty()
        .map { (label, value) -> textOf(label).trimEnd(':') to textOf(value) }
    for ((label, _) in rows) {
        if (keyOf(label) !in INFO_KEYS) unknown["info.$label"] = ""
    }
    val methods = rows.filter { (label, _) -> keyOf(label) == PAYMENT_METHOD }.map { it.second }
    val several = methods.size > 1
    val read = methods.associateWith(::paymentMethod)
    for ((label, method) in read) {
        if (several || method == null) unknown["payment_label.$label"] = label
    }
    return methods.singleOrNull()?.let { label ->
        listOf(
            Payment(
                amount = num(payable, "amount payable"),
                method = read[label],
                methodLabel = label,
            ),
        )
    }.orEmpty()
}
