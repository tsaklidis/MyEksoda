package io.eksoda.engine.providers.pegasus

import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.NotAPurchase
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
import io.eksoda.engine.canonical.Totals
import io.eksoda.engine.canonical.VatEntry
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
import io.eksoda.engine.text.pyLocalToOffset
import io.eksoda.engine.text.pyRegex
import io.eksoda.engine.vocabulary.documentType
import io.eksoda.engine.vocabulary.paymentMethod
import io.eksoda.engine.vocabulary.unit
import io.eksoda.engine.vocabulary.vatCategoryForRate
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.jsoup.nodes.Document as HtmlDocument

// Pegasus e-invoicing receipt page → CanonicalReceipt.
//
// The page (observed 2026-12-10, an e-shop's retail receipt) is one Bootstrap document
// (div.invoice.search-invoice): the issuer's block (name, address, phone and GEMI number, VAT
// number and tax office), a header row (type, series and number, issue date and time), the
// movement details, the loading and delivery addresses, the lines, the payments, the VAT
// breakdown and the totals, then the transmission time, the UID ("Αναγνωριστικό"), the MARK and
// the signature. Each line is rendered twice, as a desktop row and a mobile list of labeled
// values; the two must agree (cross-checked). Amounts have a decimal comma. The page never prints
// the link's token, so nothing on it can name another receipt than the link. The loading and
// delivery addresses (the delivery one is the buyer's) and the signature are never read.

public const val PARSER_VERSION: String = "pegasus/1"

private val CULTURE = Culture.EL
private val SOURCE_TZ: ZoneId = ZoneId.of("Europe/Athens")

/** The receipt document. */
internal const val INVOICE: String = "div.invoice.search-invoice"
private val NOT_FOUND = normalizeText("Το Παραστατικό που επιλέξατε δεν υπάρχει")
private val CANCELLED = normalizeText("Το δελτίο έχει ακυρωθεί")

private val LINE_COLUMNS: Map<String, String> = linkedMapOf(
    "Περιγραφή" to "description",
    "Ποσότητα" to "quantity",
    "ΜΜ" to "unit",
    "Αξία" to "net",
    "ΦΠΑ" to "vat_rate",
    "Αξία ΦΠΑ" to "vat",
    "Συνολική Αξία" to "gross",
)
private val LINE_INDEX = LINE_COLUMNS.entries.associate { (label, key) -> keyOf(label) to key }
private val REQUIRED_COLUMNS = setOf("description", "net", "vat_rate", "gross")

/** The labeled values under a line ("Κωδικός Είδους: 847299"). */
private val LINE_DETAILS: Map<String, String> = linkedMapOf("Κωδικός Είδους" to "item_code")

private val TOTAL_FIELDS: Map<String, String> = linkedMapOf(
    "Σύνολο Καθαρής Αξίας" to "net",
    "Σύνολο ΦΠΑ" to "vat",
    "Σύνολο Παρ.Φόρων" to "withheld",
    "Σύνολο Τελών" to "fees",
    "Σύνολο Χαρτοσήμου" to "stamp_duty",
    "Σύνολο Λοιπών Φόρων" to "other_taxes",
    "Σύνολο Κρατήσεων" to "deductions",
    "Συνολική Αξία" to "gross",
)
private val VAT_TITLE = keyOf("Ανάλυση ανά Κατηγορία ΦΠΑ")
private val VAT_COLUMNS = listOf("ΦΠΑ", "Καθαρή Αξία", "Αξία ΦΠΑ").map(::keyOf)

/** The title of the payments block. */
internal val PAYMENTS_TITLE: String = keyOf("Πληρωμές Παραστατικού")

/** A payment: its method's label, then its amount ("Επαγ. Λογαριασμός … 59,47"). */
private val PAYMENT = pyRegex("""^(.+?)\s+(-?\d{1,3}(?:\.\d{3})*,\d{2})$""")

private val VAT_NUMBER = pyRegex("""ΑΦΜ\s*:\s*(\d{9})""")
private val TAX_OFFICE = pyRegex("""ΔΟΥ\s*:\s*(.+)$""")
private val GEMI = pyRegex("""Γ\.\s*Ε\.\s*ΜΗ\.?\s*:\s*(\d+)""")

/** The phone line ("Τηλ. 2118001615 - …"), with or without a colon: never the address. */
private val PHONE = pyRegex("""^Τηλ\b""")

/** The issuer's address: street and town, then " - ΤΚ.<postal code>". */
private val ADDRESS = pyRegex("""^(?<street>.+?)\s*-\s*ΤΚ\.?\s*(?<postal>\d{5})$""")

private val ISSUED = pyRegex("""^(?<date>\d{2}/\d{2}/\d{4})\s+(?<hour>\d{2}):(?<minute>\d{2})$""")
private val SERIES = pyRegex("""Σειρά\s*:\s*(.*?)\s*Αριθμός""")
private val NUMBER = pyRegex("""Αριθμός\s*:\s*(\S+)""")
private val UID = pyRegex("""Αναγνωριστικό\s*:\s*([0-9A-F]{40})""")
private val MARK = pyRegex("""Μ\.\s*Αρ\.\s*Κ\.\s*:\s*(\d{1,20})""")

/** The page as observed 2026-12-10. */
internal object PegasusLayoutV1 : Layout {
    override val name: String = PARSER_VERSION

    override fun matches(document: HtmlDocument): Boolean = document.selectFirst(INVOICE) != null

    override fun parse(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt =
        build(checkNotNull(document.selectFirst(INVOICE)), identity)
}

public val LAYOUTS: List<Layout> = listOf(PegasusLayoutV1)

public fun parseHtml(html: String, identity: UrlIdentity): CanonicalReceipt {
    val document = io.eksoda.engine.providers.parseHtml(html)
    if (document.selectFirst(INVOICE) == null && NOT_FOUND in normalizeText(textOf(document))) {
        throw ReceiptNotFound("Pegasus has no document with this token")
    }
    return parseWithLayouts(document, identity, LAYOUTS)
}

private fun num(text: String?, where: String): BigDecimal =
    amount(text, CULTURE, where) ?: throw FormatChanged("missing required field $where")

private fun Regex.value(text: String, where: String): String =
    find(text)?.groupValues?.get(1) ?: throw FormatChanged("missing required field $where")

private fun build(invoice: Element, identity: UrlIdentity): CanonicalReceipt {
    val unknown = LinkedHashMap<String, String>()
    val header = Header.of(invoice)
    val (typeCode, kind) = documentType(header.typeLabel)
    // The page is the linked receipt (it never names another); a cancelled document or a
    // delivery note is refused before its amounts are read.
    if (isCancelled(invoice)) throw NotAPurchase("Pegasus marks the document as cancelled")
    requirePurchase(typeCode)

    val text = textOf(invoice)
    val issuer = issuer(invoice)
    val totals = totals(invoice, unknown)
    return CanonicalReceipt(
        providerCode = PROVIDER_CODE,
        parserVersion = PARSER_VERSION,
        culture = CULTURE.code,
        sourceUrl = identity.canonicalUrl,
        issuer = issuer.first,
        branch = issuer.second?.let { Branch(address = it) },
        document = Document(
            kind = kind,
            typeCode = typeCode,
            typeLabel = header.typeLabel,
            series = header.series,
            number = header.number,
            formattedNumber = header.series?.let { "$it-${header.number}" } ?: header.number,
            issuedAt = pyLocalToOffset(header.issuedDate.atTime(header.issuedTime), SOURCE_TZ),
            issuedDate = header.issuedDate,
            currency = "EUR",
        ),
        identity = Identity(uid = UID.value(text, "UID"), mark = MARK.value(text, "MARK")),
        totals = Totals(
            gross = num(totals["gross"], "total"),
            net = totals["net"]?.let { num(it, "net total") },
            vat = totals["vat"]?.let { num(it, "VAT total") },
            withheld = totals["withheld"]?.let { num(it, "withheld total") },
            fees = totals["fees"]?.let { num(it, "fees total") },
            otherTaxes = totals["other_taxes"]?.let { num(it, "other taxes total") },
            stampDuty = totals["stamp_duty"]?.let { num(it, "stamp duty total") },
            deductions = totals["deductions"]?.let { num(it, "deductions total") },
        ),
        lines = lines(invoice, unknown),
        vatBreakdown = vatBreakdown(invoice),
        payments = payments(invoice, unknown),
        coverage = Coverage(
            lineItems = true,
            lineTaxAmounts = true,
            officialCodes = false,
            mydataRegistered = true,
            issueTime = IssueTime.EXACT,
            crossChecked = true,
        ),
        unknownFields = unknown,
    )
}

/** The header row: the type, "Σειρά: K Αριθμός: 241575", and "08/12/2026 00:05". */
private class Header(
    val typeLabel: String,
    val series: String?,
    val number: String,
    val issuedDate: LocalDate,
    val issuedTime: LocalTime,
) {
    companion object {
        fun of(invoice: Element): Header {
            val cells = invoice.select("div.row").map(::childCells).firstOrNull { cells ->
                cells.size == HEADER_CELLS && ISSUED.matches(textOf(cells.last()))
            } ?: throw FormatChanged("no document header")
            val (type, numbering, issued) = cells.map(::textOf)
            val parts = checkNotNull(ISSUED.matchEntire(issued)).groups
            fun part(name: String) = checkNotNull(parts[name]).value
            val date = try {
                parseDate(part("date"), DateOrder.DMY)
            } catch (exception: DateFormatError) {
                throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
            }
            return Header(
                typeLabel = type.ifEmpty { throw FormatChanged("missing required field type") },
                series = SERIES.find(numbering)?.groupValues?.get(1)?.ifEmpty { null },
                number = NUMBER.value(numbering, "number"),
                issuedDate = date,
                issuedTime = time(part("hour"), part("minute")),
            )
        }

        private const val HEADER_CELLS = 3

        private fun time(hour: String, minute: String): LocalTime = try {
            LocalTime.of(hour.toInt(), minute.toInt())
        } catch (exception: DateTimeException) {
            throw FormatChanged("issue time: ${exception.message}").apply { initCause(exception) }
        }
    }
}

/**
 * The cancellation note is always on the page, hidden (`d-none`) unless the document is. Any note
 * with its wording counts, so one that goes on ("… με ΜΑΡΚ …") is not missed.
 */
private fun isCancelled(invoice: Element): Boolean = invoice.select("small")
    .filter { CANCELLED in normalizeText(textOf(it)) }
    .any { note -> note.parents().none { it.hasClass("d-none") } }

/** The issuer's block: its name, then its address, phone and GEMI number, VAT and tax office. */
private fun issuer(invoice: Element): Pair<Party, Address?> {
    val block = invoice.select("div.col-md-7")
        .firstOrNull { VAT_NUMBER.containsMatchIn(textOf(it)) }
        ?: throw FormatChanged("missing required field issuer VAT")
    val lines = block.select("div.mb-1").map(::textOf).filter { it.isNotEmpty() }
    val vatLine = lines.firstOrNull { VAT_NUMBER.containsMatchIn(it) }
        ?: throw FormatChanged("missing required field issuer VAT")
    // The name comes first and is never a labeled line; the address is the unlabeled line after.
    val name = lines.first().takeUnless { it == vatLine || PHONE.containsMatchIn(it) }
        ?: throw FormatChanged("missing required field issuer name")
    val addressLine = lines.drop(1).firstOrNull { ':' !in it && !PHONE.containsMatchIn(it) }
    val address = addressLine?.let { line ->
        val match = ADDRESS.matchEntire(line)
        if (match == null) {
            Address(street = line)
        } else {
            Address(
                street = checkNotNull(match.groups["street"]).value,
                postalCode = checkNotNull(match.groups["postal"]).value,
            )
        }
    }
    val party = Party(
        countryCode = "GR",
        vatNumber = VAT_NUMBER.value(vatLine, "issuer VAT"),
        legalName = name,
        taxOffice = TAX_OFFICE.find(vatLine)?.groupValues?.get(1)?.trim()?.ifEmpty { null },
        gemiNumber = lines.firstNotNullOfOrNull { GEMI.find(it)?.groupValues?.get(1) },
    )
    return party to address
}

/** A line's rows: the desktop row, the mobile list, and the rows of labeled details under them. */
private class LineRows(val desktop: Element) {
    var mobile: Element? = null
    val details: MutableList<Element> = mutableListOf()
}

/** The line heading row: every cell a known column, the required ones among them. */
private fun lineHeading(invoice: Element): Element? = invoice.select("div.row").firstOrNull { row ->
    val keys = childCells(row).map { LINE_INDEX[keyOf(textOf(it))] }
    keys.isNotEmpty() && null !in keys && keys.containsAll(REQUIRED_COLUMNS)
}

private fun lines(invoice: Element, unknown: MutableMap<String, String>): List<Line> {
    val heading = lineHeading(invoice) ?: throw FormatChanged("no lines table")
    val columns = childCells(heading).map { keyOf(textOf(it)) }
    val groups = mutableListOf<LineRows>()
    for (row in heading.nextElementSiblings()) {
        when {
            row.hasClass("d-md-none") -> groups.lastOrNull()?.mobile = row
            row.hasClass("d-md-flex") -> groups += LineRows(row)
            else -> groups.lastOrNull()?.details?.add(row)
        }
    }
    if (groups.isEmpty()) throw FormatChanged("no lines")
    return groups.mapIndexed { index, rows -> line(index + 1, columns, rows, unknown) }
}

private fun line(
    number: Int,
    columns: List<String>,
    rows: LineRows,
    unknown: MutableMap<String, String>,
): Line {
    val cells = childCells(rows.desktop)
    if (cells.size != columns.size) throw FormatChanged("line $number has other columns")
    val printed = columns.zip(cells.map(::textOf)).toMap()
    requireSameMobile(number, printed, rows.mobile)
    val values = printed.mapKeys { (label, _) -> checkNotNull(LINE_INDEX[label]) }
    val details = details(number, rows.details, unknown)
    val rate = num(values["vat_rate"], "line $number VAT rate")
    return Line(
        lineNumber = number,
        description = required(values, "description", "line $number description"),
        gross = num(values["gross"], "line $number total"),
        quantity = values["quantity"]?.let { num(it, "line $number quantity") },
        unit = unit(values["unit"]),
        unitLabel = values["unit"]?.ifEmpty { null },
        net = num(values["net"], "line $number net"),
        vatRate = rate,
        vatCategoryCode = vatCategoryForRate(rate),
        vat = values["vat"]?.let { num(it, "line $number VAT") },
        merchantProductCode = details["item_code"]?.ifEmpty { null },
        raw = values.filterKeys { it != "description" } + details,
    )
}

/** The mobile list (label, value, label, value, …) must print the desktop row's values. */
private fun requireSameMobile(number: Int, printed: Map<String, String>, mobile: Element?) {
    val cells = mobile?.let(::childCells) ?: throw FormatChanged("line $number has no mobile view")
    if (cells.size % 2 != 0) throw FormatChanged("line $number mobile view is not readable")
    val pairs = cells.chunked(2).associate { (label, value) ->
        keyOf(textOf(label)) to textOf(value)
    }
    if (pairs.keys != printed.keys) throw FormatChanged("line $number mobile view has other fields")
    if (pairs != printed) {
        throw InconsistentSource("line $number differs between the page's two renderings")
    }
}

/** The labeled values under a line, one per cell ("Κωδικός Είδους: 847299"), in any of its rows. */
private fun details(
    number: Int,
    rows: List<Element>,
    unknown: MutableMap<String, String>,
): Map<String, String> {
    val pairs = rows.flatMap(::childCells).map(::textOf).filter { ':' in it }
        .map { it.substringBefore(':') to it.substringAfter(':').trim() }
    val (values, others) = labelMap(pairs, LINE_DETAILS)
    others.forEach { (label, value) -> unknown["line$number.$label"] = value }
    return values
}

/** The totals: a bold label and its value in each row of two cells. */
private fun totals(invoice: Element, unknown: MutableMap<String, String>): Map<String, String> {
    val pairs = invoice.select("b").mapNotNull { label ->
        val cells = label.parent()?.parent()?.let(::childCells)
        if (cells?.size == 2) textOf(cells[0]) to textOf(cells[1]) else null
    }
    if (pairs.isEmpty()) throw FormatChanged("no totals")
    val (values, others) = labelMap(pairs, TOTAL_FIELDS)
    others.forEach { (label, value) -> unknown["totals.$label"] = value }
    return values
}

/**
 * The rows after a block's title row ([title] its key), in the title row's parent. The sanitizer
 * finds the payment rows with it too, so the two always agree on them.
 */
internal fun rowsAfterTitle(invoice: Element, title: String): List<Element>? {
    val heading = invoice.select("strong").firstOrNull { keyOf(textOf(it)) == title }
    val row = heading?.parents()?.firstOrNull { it.hasClass("row") } ?: return null
    return row.nextElementSiblings().filter { it.hasClass("row") }
}

/** The VAT breakdown: after its title, the column labels, then one row per rate. */
private fun vatBreakdown(invoice: Element): List<VatEntry> {
    val rows = rowsAfterTitle(invoice, VAT_TITLE)?.map(::childCells) ?: return emptyList()
    if (rows.firstOrNull()?.map { keyOf(textOf(it)) } != VAT_COLUMNS) {
        throw FormatChanged("the VAT breakdown has other columns")
    }
    return rows.drop(1).map { cells ->
        if (cells.size != VAT_COLUMNS.size) {
            throw FormatChanged("a VAT breakdown row is not readable")
        }
        val (rate, net, vat) = cells.map(::textOf)
        val percent = num(rate, "VAT breakdown rate")
        VatEntry(
            net = num(net, "VAT breakdown net"),
            vat = num(vat, "VAT breakdown VAT"),
            rate = percent,
            categoryCode = vatCategoryForRate(percent),
        )
    }
}

/** The payments block: one underlined "<method> <amount>" per payment. */
private fun payments(invoice: Element, unknown: MutableMap<String, String>): List<Payment> {
    val rows = rowsAfterTitle(invoice, PAYMENTS_TITLE).orEmpty()
    return rows.flatMap { it.select("u") }.map { element ->
        val text = textOf(element)
        val match = PAYMENT.matchEntire(text) ?: throw FormatChanged("payment is not readable")
        val label = match.groupValues[1]
        val method = paymentMethod(label)
        if (method == null) unknown["payment_label.$label"] = label
        Payment(
            amount = num(match.groupValues[2], "payment amount"),
            method = method,
            methodLabel = label,
        )
    }
}
