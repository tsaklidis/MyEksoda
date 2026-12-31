package io.eksoda.engine.providers.entersoft

import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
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
import io.eksoda.engine.mydata.Unit
import io.eksoda.engine.mydata.requirePurchase
import io.eksoda.engine.providers.Layout
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.providers.childCells
import io.eksoda.engine.providers.keyOf
import io.eksoda.engine.providers.labelMap
import io.eksoda.engine.providers.required
import io.eksoda.engine.providers.textOf
import io.eksoda.engine.text.Culture
import io.eksoda.engine.text.DateFormatError
import io.eksoda.engine.text.DateOrder
import io.eksoda.engine.text.parseDate
import io.eksoda.engine.text.parseLocalDatetime
import io.eksoda.engine.text.pyLocalToOffset
import io.eksoda.engine.vocabulary.documentType
import io.eksoda.engine.vocabulary.paymentMethod
import io.eksoda.engine.vocabulary.unit
import io.eksoda.engine.vocabulary.vatCategoryForRate
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import org.jsoup.nodes.Document as HtmlDocument

// Entersoft receipt document drawn as a report (observed 2026-12-30): instead of the Bootstrap
// page ([EntersoftLayoutV1]), the document is one table of absolutely sized cells, as a report
// designer exports it, one template per merchant. Two templates were seen: a pharmacy's A4
// invoice-like page (the lines in a table with column headings, totals and VAT analysis side by
// side) and a store's receipt roll (each line a "code - description" row, then "qty X price =
// total rate %"). The page is read as rows of non-empty cells and fields are found by their
// labels, never by position. The customer block (between its title and the lines) is never
// read; the sanitizer fakes it.

private val CULTURE = Culture.EL
private val SOURCE_TZ: ZoneId = ZoneId.of("Europe/Athens")
private val TOLERANCE = BigDecimal("0.02")
private val HUNDRED = BigDecimal(100)

private val FIELDS = mapOf(
    "Α.Φ.Μ" to "vat",
    "ΑΦΜ" to "vat",
    "Αρ. Παραστατικού" to "number",
    "Αριθ Παραστατικού" to "number",
    "Σειρά" to "series",
    "Ημ/νία έκδοσης" to "issue_date",
    "Ημερομηνία" to "issue_date",
    "Ώρα" to "time",
    "UID" to "uid",
    "M.AR.K" to "mark",
    "M.A.R.K" to "mark",
    "Ημ/νία διαβίβασης" to "transmitted_at",
    "ΤΕΛΙΚΗ ΑΞΙΑ" to "gross",
    "ΣΥΝΟΛΟ ΜΕΤΑ ΦΟΡΟΥ" to "gross",
    "Καθαρή Αξία" to "net",
    "ΣΥΝΟΛΟ ΠΡΟ ΦΟΡΟΥ" to "net",
    "Φ.Π.Α" to "vat_total",
    "ΑΞΙΑ ΦΠΑ" to "vat_total",
)

/** Lines table headings → key. */
private val LINE_HEADINGS = mapOf(
    "ΚΩΔΙΚΟΣ" to "code",
    "ΠΕΡΙΓΡΑΦΗ" to "description",
    "ΜΜ" to "unit",
    "ΠΟΣΟΤΗΤΑ" to "quantity",
    "ΤΙΜΗ ΜΟΝ." to "unit_price",
    "ΑΞΙΑ ΠΡΟ ΕΚΠΤ." to "before_discount",
    "ΕΚΠΤ." to "discount",
    "ΦΠΑ%" to "vat_rate",
    "ΣΥΝΟΛΙΚΗ ΑΞΙΑ" to "gross",
).mapKeys { keyOf(it.key) }

/** VAT analysis headings → role. */
private val VAT_HEADINGS = mapOf(
    "ΦΠΑ %" to "rate",
    "ΚΑΤΗΓΟΡΙΑ" to "rate",
    "ΚΑΘΑΡΟ ΠΟΣΟ ΑΝΑ ΦΠΑ" to "net",
    "ΑΞΙΑ ΒΑΣΗΣ" to "net",
    "ΑΞΙΑ ΦΠΑ" to "vat",
    "Φ.Π.Α." to "vat",
    "ΣΥΝΟΛΟ" to "gross",
).mapKeys { keyOf(it.key) }

/** The headings that open the payments: a two-column table, or a titled list. */
private val PAYMENT_HEADINGS = setOf(
    listOf("Τρόπος Πληρωμής", "Ποσό Πληρωμής").map(::keyOf),
    listOf(keyOf("Ανάλυση Πληρωμής")),
)

/** The customer block's title: the block runs from it to the lines. */
internal val REPORT_CUSTOMER_TITLES: Set<String> = setOf(keyOf("ΣΤΟΙΧΕΙΑ ΠΕΛΑΤΗ"))

/** Labels whose value is never read and is faked: the provider signature, the cashier. */
internal val REPORT_SECRET_LABELS: Set<String> =
    setOf("AuthenticationCode", "Authentication", "Χρήστης").map(::keyOf).toSet()

private val INLINE_FIELD = Regex("""^([^:]{2,40}):\s*(\S.*)$""")
private val NUMBER = Regex("""^-?\d+(?:\.\d+)?$""")
private val TIME = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""")
private val CODE_DESCRIPTION = Regex("""^(\d{4,20})\s+-\s+(.+)$""")
private val YEAR_FIRST = Regex("""^\d{4}\D""")

/** A roll's amounts row: qty, "X", price, "=", total, rate. */
private const val TICKET_CELLS = 6
private const val TICKET_TIMES = 1
private const val TICKET_PRICE = 2
private const val TICKET_EQUALS = 3
private const val TICKET_GROSS = 4
private const val TICKET_RATE = 5

/** Headings a lines table names at least (with "ΠΕΡΙΓΡΑΦΗ"). */
private const val MIN_LINE_HEADINGS = 3
private const val ISSUER_VAT_DIGITS = 9

/** The report's rows: each `<tr>`'s non-empty cells, in page order. */
internal fun reportRows(document: HtmlDocument): List<List<Element>> =
    document.select("tr").map { row -> childCells(row, "td").filter { textOf(it).isNotEmpty() } }
        .filter { it.isNotEmpty() }

private fun texts(rows: List<List<Element>>): List<List<String>> =
    rows.map { row -> row.map(::textOf) }

/**
 * The index of the customer block's title row (alone, or beside the delivery block's title), or
 * -1. The block runs from there to the lines.
 */
internal fun customerTitleIndex(rows: List<List<String>>): Int =
    rows.indexOfFirst { row -> keyOf(row.first()) in REPORT_CUSTOMER_TITLES }

/** The index of the lines table's heading row, or -1. */
internal fun linesHeadingIndex(rows: List<List<String>>): Int = rows.indexOfFirst { row ->
    val keys = row.map(::keyOf)
    keyOf("ΠΕΡΙΓΡΑΦΗ") in keys && keys.count { it in LINE_HEADINGS } >= MIN_LINE_HEADINGS
}

/** Whether a row is a receipt roll's amounts row: "qty X price = total rate %". */
internal fun isTicketAmounts(row: List<String>): Boolean =
    row.size == TICKET_CELLS && row[TICKET_TIMES].equals("X", ignoreCase = true) &&
        row[TICKET_EQUALS] == "="

/** The index of the first row that starts the lines (the heading, or a roll's first line). */
internal fun linesStartIndex(rows: List<List<String>>): Int {
    val heading = linesHeadingIndex(rows)
    if (heading >= 0) return heading
    val amounts = rows.indexOfFirst(::isTicketAmounts)
    return if (amounts > 0) amounts - 1 else -1
}

/**
 * A number as these reports print it: a decimal comma or point (both appear on one page), a
 * trailing currency or percent sign. One kind of separator is the decimal one; with both, the
 * last is.
 */
internal fun reportNumber(text: String?, where: String): BigDecimal? {
    val value = text.orEmpty().replace(Regex("""(?i)EUR|€|%|\s"""), "")
    if (value.isEmpty()) return null
    val decimal = value.lastIndexOfAny(charArrayOf('.', ','))
    val normalized = if (decimal < 0) {
        value
    } else {
        val separator = value[decimal]
        val repeats = value.count { it == separator } > 1
        if (repeats) {
            value.replace(separator.toString(), "")
        } else {
            value.substring(0, decimal).replace(".", "").replace(",", "") + "." +
                value.substring(decimal + 1)
        }
    }
    if (!NUMBER.matches(normalized)) throw FormatChanged("$where: '$text' is not a number")
    return BigDecimal(normalized)
}

private fun requiredNumber(text: String?, where: String): BigDecimal =
    reportNumber(text, where) ?: throw FormatChanged("missing required field $where")

private fun isNumber(text: String): Boolean = try {
    reportNumber(text, "") != null
} catch (_: FormatChanged) {
    false
}

/** Receipt documents drawn as a report (2026-12-30). */
internal object EntersoftReportLayout : Layout {
    override val name: String = "$PARSER_VERSION/report"

    override fun matches(document: HtmlDocument): Boolean =
        document.select("td[data-title]").isEmpty() &&
            texts(reportRows(document)).any { row ->
                row.size >= 2 && keyOf(row[0]) == keyOf("UID")
            }

    override fun parse(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt =
        Report(texts(reportRows(document)), identity).build()
}

private class Report(private val rows: List<List<String>>, private val url: UrlIdentity) {
    private val unknown = LinkedHashMap<String, String>()
    private val linesStart = linesStartIndex(rows)
    private val customerStart = customerTitleIndex(rows)

    /** The rows that may be read: all but the customer block. */
    private fun readable(): List<List<String>> = if (customerStart in 0 until linesStart) {
        rows.subList(0, customerStart) + rows.subList(linesStart, rows.size)
    } else {
        rows
    }

    /**
     * (label, value) pairs: a cell ending in a colon and the next cell (or, at the row's end, the
     * next row when it is a single value: a date under its label), a "label: value" cell, and a
     * row of two cells.
     */
    private fun pairs(): List<Pair<String, String>> {
        val readable = readable()
        val result = mutableListOf<Pair<String, String>>()
        readable.forEachIndexed { index, row ->
            var i = 0
            while (i < row.size) {
                val cell = row[i]
                val inline = INLINE_FIELD.matchEntire(cell)
                when {
                    cell.endsWith(":") -> {
                        val below = readable.getOrNull(index + 1)
                        val value = row.getOrNull(i + 1)
                            ?: below?.singleOrNull()?.takeUnless { it.endsWith(":") }
                                .orEmpty()
                        result += cell to value
                        i += 2
                    }

                    inline != null -> {
                        result += inline.groupValues[1] to inline.groupValues[2]
                        i += 1
                    }

                    row.size == 2 && i == 0 -> {
                        result += cell to row[1]
                        i += 2
                    }

                    else -> i += 1
                }
            }
        }
        return result.filter { keyOf(it.first) !in REPORT_SECRET_LABELS }
    }

    fun build(): CanonicalReceipt {
        val fields = labelMap(pairs(), FIELDS).first
        // The page is the linked receipt (its frame named it: framedBy); a delivery note is
        // refused before its amounts are read.
        val title = rows.take(maxOf(linesStart, 0)).map { it.singleOrNull().orEmpty() }
            .firstOrNull { it.isNotEmpty() && documentType(it).first != null }
            ?: throw FormatChanged("no document type on the page")
        val (typeCode, kind) = documentType(title)
        requirePurchase(typeCode)
        val vatNumber = required(fields, "vat", "issuer VAT").filter(Char::isDigit)
        if (vatNumber.length != ISSUER_VAT_DIGITS) {
            throw FormatChanged("the issuer VAT is not a nine-digit number")
        }
        val uid = fields["uid"]?.uppercase(Locale.ROOT)?.ifEmpty { null }
        val mark = fields["mark"]?.ifEmpty { null }
        if (uid == null && mark == null) throw FormatChanged("neither UID nor MARK on the page")

        val lines = lines(vatNumber)
        val totals = Totals(
            gross = requiredNumber(fields["gross"], "total"),
            net = reportNumber(fields["net"], "net total"),
            vat = reportNumber(fields["vat_total"], "VAT total"),
        )
        val breakdown = vatBreakdown()
        checkConsistency(lines, totals, breakdown)
        val (issuedAt, issueTime) = issuedAt(fields)
        val series = fields["series"]?.ifEmpty { null }
        val numberText = fields["number"].orEmpty()
        val number = if (series != null && numberText.startsWith(series)) {
            numberText.removePrefix(series).trimStart('-', '_', ' ').ifEmpty { numberText }
        } else {
            numberText
        }
        return CanonicalReceipt(
            providerCode = PROVIDER_CODE,
            parserVersion = PARSER_VERSION,
            culture = CULTURE.code,
            sourceUrl = url.canonicalUrl,
            issuer = Party(
                countryCode = "GR",
                vatNumber = vatNumber,
                legalName = rows.first().singleOrNull()
                    ?: throw FormatChanged("missing required field merchant name"),
            ),
            document = Document(
                kind = kind,
                typeCode = typeCode,
                typeLabel = title,
                series = series,
                number = number.ifEmpty { null },
                formattedNumber = numberText.ifEmpty { null },
                issuedAt = issuedAt,
                issuedDate = issuedAt.toLocalDate(),
                currency = "EUR",
            ),
            identity = Identity(uid = uid, mark = mark),
            totals = totals,
            lines = lines,
            vatBreakdown = breakdown,
            payments = payments(),
            coverage = Coverage(
                lineItems = true,
                lineTaxAmounts = false,
                officialCodes = false,
                mydataRegistered = true,
                issueTime = issueTime,
                crossChecked = false,
            ),
            unknownFields = unknown,
        )
    }

    /** The issue date with its time when printed, else the same-day transmission time. */
    private fun issuedAt(fields: Map<String, String>): Pair<java.time.OffsetDateTime, IssueTime> {
        val date = try {
            parseDate(required(fields, "issue_date", "issue date"), DateOrder.DMY)
        } catch (exception: DateFormatError) {
            throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
        }
        val time = fields["time"]?.let { TIME.matchEntire(it.trim()) }?.let { match ->
            val (hour, minute, second) = match.destructured
            try {
                LocalTime.of(hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt())
            } catch (exception: DateTimeException) {
                throw FormatChanged("unreadable time '${match.value}'").apply {
                    initCause(exception)
                }
            }
        }
        if (time != null) return pyLocalToOffset(date.atTime(time), SOURCE_TZ) to IssueTime.EXACT
        val transmitted = try {
            fields["transmitted_at"]?.ifEmpty { null }
                ?.let {
                    // Printed year first ("2026-12-21 10:07:26") or day first.
                    val order = if (YEAR_FIRST.containsMatchIn(it)) DateOrder.YMD else DateOrder.DMY
                    parseLocalDatetime(it, CULTURE, order, SOURCE_TZ)
                }
        } catch (exception: DateFormatError) {
            throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
        }
        if (transmitted != null && transmitted.toLocalDate() == date) {
            return transmitted to IssueTime.APPROXIMATE
        }
        return pyLocalToOffset(date.atTime(LocalTime.MIDNIGHT), SOURCE_TZ) to IssueTime.DATE_ONLY
    }

    private fun lines(issuerVat: String): List<Line> {
        val printed = if (linesHeadingIndex(rows) >= 0) tableLines() else ticketLines()
        if (printed.isEmpty()) throw FormatChanged("the receipt has no item rows")
        val basis = unitPriceBasis(issuerVat, printed)
        if (basis == PriceBasis.GROSS) return printed
        return printed.map { if (it.unitPrice != null) it.copy(unitPriceBasis = basis) else it }
    }

    /** A lines table: its heading row, then one row per line with as many cells. */
    private fun tableLines(): List<Line> {
        val heading = linesHeadingIndex(rows)
        val keys = rows[heading].map { LINE_HEADINGS[keyOf(it)] }
        return rows.drop(heading + 1).takeWhile {
            it.size == keys.size
        }.mapIndexed { offset, cells ->
            val row = LinkedHashMap<String, String>()
            cells.forEachIndexed { position, text ->
                val key = keys[position]
                if (key == null) unknown["item.$position"] = text else row[key] = text
            }
            line(offset + 1, row)
        }
    }

    /** A receipt roll: a "code - description" row, then its amounts row. */
    private fun ticketLines(): List<Line> = rows.indices
        .filter { it > 0 && isTicketAmounts(rows[it]) }
        .mapIndexed { offset, index ->
            val text = rows[index - 1].joinToString(" ")
            val match = CODE_DESCRIPTION.matchEntire(text)
            val amounts = rows[index]
            line(
                offset + 1,
                mapOf(
                    "code" to match?.groupValues?.get(1).orEmpty(),
                    "description" to (match?.groupValues?.get(2) ?: text),
                    "quantity" to amounts[0],
                    "unit_price" to amounts[TICKET_PRICE],
                    "gross" to amounts[TICKET_GROSS],
                    "vat_rate" to amounts[TICKET_RATE],
                ),
            )
        }

    private fun line(index: Int, row: Map<String, String>): Line {
        val where = "line $index"
        val unitLabel = row["unit"]?.ifEmpty { null }
        var unit = unit(unitLabel)
        if (unit == null && unitLabel != null) {
            unknown["unit_label.$unitLabel"] = unitLabel
            unit = Unit.OTHER
        }
        val rate = reportNumber(row["vat_rate"], "$where VAT rate")
        val unitPrice = reportNumber(row["unit_price"], "$where unit price")
        return Line(
            lineNumber = index,
            description = row["description"].orEmpty(),
            gross = requiredNumber(row["gross"], "$where total"),
            quantity = reportNumber(row["quantity"], "$where quantity"),
            unit = unit,
            unitLabel = unitLabel,
            unitPrice = unitPrice,
            unitPriceBasis = if (unitPrice != null) PriceBasis.GROSS else PriceBasis.UNKNOWN,
            grossBeforeDiscount = reportNumber(row["before_discount"], "$where before discount"),
            discount = reportNumber(row["discount"], "$where discount"),
            vatRate = rate,
            vatCategoryCode = vatCategoryForRate(rate),
            merchantProductCode = row["code"]?.ifEmpty { null },
            raw = row.entries.associate { (key, value) -> "item.$key" to value },
        )
    }

    /**
     * The VAT analysis: a heading row (rate, net, VAT, maybe gross), then rows of as many
     * numbers; other rows between them (the totals beside the analysis) are passed over. Rates
     * with nothing on them are left out.
     */
    private fun vatBreakdown(): List<VatEntry> {
        val heading = rows.indexOfFirst { row ->
            row.size >= 3 && row.all { keyOf(it) in VAT_HEADINGS } &&
                row.map { VAT_HEADINGS[keyOf(it)] }.containsAll(listOf("rate", "net", "vat"))
        }
        if (heading < 0) return emptyList()
        val roles = rows[heading].map { checkNotNull(VAT_HEADINGS[keyOf(it)]) }
        // Rows as wide as the heading, up to the first that is not all numbers.
        val tableRows = rows.drop(heading + 1).filter { it.size == roles.size }
            .takeWhile { row -> row.all(::isNumber) }
        val entries = mutableListOf<VatEntry>()
        for (row in tableRows) {
            val values = roles.zip(row).toMap()
            val net = requiredNumber(values["net"], "VAT analysis net")
            val vat = requiredNumber(values["vat"], "VAT analysis VAT")
            if (net.signum() == 0 && vat.signum() == 0) continue
            val printed = reportNumber(values["rate"], "VAT analysis rate")
            // A "category" column may hold myDATA's category code instead of the rate.
            val fits = printed != null &&
                (net.multiply(printed).divide(HUNDRED, 2, RoundingMode.HALF_UP) - vat).abs() <=
                TOLERANCE
            val rate = if (fits) printed else null
            entries +=
                VatEntry(net = net, vat = vat, rate = rate, categoryCode = vatCategoryForRate(rate))
        }
        return entries
    }

    /** The payments: after their heading, rows of a method and an amount. */
    private fun payments(): List<Payment> {
        val heading = rows.indexOfFirst { row -> row.map(::keyOf) in PAYMENT_HEADINGS }
        if (heading < 0) return emptyList()
        return rows.drop(heading + 1)
            .takeWhile { it.size == 2 && !it[0].endsWith(":") && isNumber(it[1]) }
            .map { (label, amountText) ->
                val method = paymentMethod(label)
                if (method == null) unknown["payment_label.$label"] = label
                Payment(
                    amount = requiredNumber(amountText, "payment"),
                    method = method,
                    methodLabel = label,
                )
            }
    }

    private fun checkConsistency(lines: List<Line>, totals: Totals, breakdown: List<VatEntry>) {
        fun off(a: BigDecimal, b: BigDecimal?) = b != null && (a - b).abs() > TOLERANCE
        fun sum(values: List<BigDecimal>) = values.fold(BigDecimal.ZERO, BigDecimal::add)
        if (off(sum(lines.map { it.gross }), totals.gross)) {
            throw InconsistentSource("the line totals do not add up to the receipt total")
        }
        if (breakdown.isNotEmpty() && off(sum(breakdown.map { it.net }), totals.net)) {
            throw InconsistentSource("the VAT analysis does not add up to the net total")
        }
        if (breakdown.isNotEmpty() && off(sum(breakdown.map { it.vat }), totals.vat)) {
            throw InconsistentSource("the VAT analysis does not add up to the VAT total")
        }
    }
}
