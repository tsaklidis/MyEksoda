package io.eksoda.engine.providers.iview

import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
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
import io.eksoda.engine.providers.keyOf
import io.eksoda.engine.providers.labelMap
import io.eksoda.engine.providers.required
import io.eksoda.engine.text.Culture
import io.eksoda.engine.text.DateFormatError
import io.eksoda.engine.text.DateOrder
import io.eksoda.engine.text.parseDate
import io.eksoda.engine.text.pyLocalToOffset
import io.eksoda.engine.text.pyRegex
import io.eksoda.engine.vocabulary.documentType
import io.eksoda.engine.vocabulary.paymentMethod
import io.eksoda.engine.vocabulary.unit
import io.eksoda.engine.vocabulary.vatCategoryForRate
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalTime
import java.time.ZoneId
import org.jsoup.nodes.Document as HtmlDocument

// iView receipt page as an app (observed 2026-12-29): the page is an empty shell whose script
// `<script data-page="app" type="application/json">` holds the receipt as JSON (an Inertia.js
// page). `props.document` is the summary (code, issuer VAT, amount, UID, MARK); `props.sheet` is
// the printable document: its title, labeled meta (series, number, date, payment method), the
// issuer, the lines (columns and rows of text), the totals ("analysis"), the VAT breakdown and
// a printed receipt (`receipt`) whose header carries the time of day. The receipt is read from
// the sheet; the summary must agree on code, issuer, UID, MARK and amount (cross-checked). A code
// with no document has `document: null` (not found). The buyer (`customer`), the remarks and
// terms, the balance and the authentication code are never read.

/** The app page (2026-12-29): the receipt as JSON, with the time of day. */
public const val APP_PARSER_VERSION: String = "iview/2"

/** The script that holds the page's JSON. */
internal const val APP_DATA: String = "script[data-page=app]"

private val CULTURE = Culture.EN
private val SOURCE_TZ: ZoneId = ZoneId.of("Europe/Athens")

private val META_FIELDS: Map<String, String> = linkedMapOf(
    "Σειρά" to "series",
    "Αριθμός" to "number",
    "Ημ/νία έκδοσης" to "issued_date",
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

/** The printed receipt's header cell with the time: "ΩΡΑ: 21:10". */
private val TIME = pyRegex("""^ΩΡΑ\s*:\s*(\d{1,2}):(\d{2})(?::(\d{2}))?$""")

/** A Greek address ending in its postal code and country: street and town, postal code. */
private val ADDRESS = pyRegex("""^(?<street>.+?)\s+(?<postal>\d{5})(?:\s+\S+)?$""")

/** The page's JSON, or null when the page has none (an older page). */
internal fun appData(document: HtmlDocument): JsonObject? {
    val script: Element = document.selectFirst(APP_DATA) ?: return null
    return try {
        Json.parseToJsonElement(script.data()) as? JsonObject
    } catch (exception: SerializationException) {
        throw FormatChanged("the page's data is not JSON").apply { initCause(exception) }
    }
}

/** Whether the app page says it has no document for the code (`document` and `sheet` null). */
internal fun appSaysNotFound(document: HtmlDocument): Boolean {
    val props = appData(document)?.get("props") as? JsonObject ?: return false
    return props["document"].isNull() && props["sheet"].isNull()
}

private fun JsonElement?.isNull(): Boolean = this == null || this is JsonNull

/** The app page as observed 2026-12-29. */
internal object IviewAppLayout : Layout {
    override val name: String = APP_PARSER_VERSION

    override fun matches(document: HtmlDocument): Boolean {
        val props = appData(document)?.get("props") as? JsonObject ?: return false
        return props["sheet"] is JsonObject && props["document"] is JsonObject
    }

    override fun parse(document: HtmlDocument, identity: UrlIdentity): CanonicalReceipt {
        val props = checkNotNull(appData(document)?.get("props") as? JsonObject)
        return AppPage(props.obj("document", "summary"), props.obj("sheet", "document"))
            .build(identity)
    }
}

private fun num(text: String?, where: String): BigDecimal =
    amount(text, CULTURE, where) ?: throw FormatChanged("missing required field $where")

private class AppPage(private val summary: JsonObject, private val sheet: JsonObject) {
    private val unknown = LinkedHashMap<String, String>()

    fun build(identity: UrlIdentity): CanonicalReceipt {
        // The canonical URL was produced by recognize(), so it always has a code.
        val code = checkNotNull(codeOf(identity.canonicalUrl))
        requireLinkedDocument(code)
        val issuer = issuer()
        if (issuer.party.vatNumber != summary.text("issuer_vat")) {
            throw InconsistentSource("the summary names another issuer than the document")
        }
        val (meta, metaUnknown) = labelMap(labeledPairs(sheet.array("meta", "header")), META_FIELDS)
        metaUnknown.forEach { (label, value) -> unknown["header.$label"] = value }
        // The page is the linked receipt; a delivery note is refused before its amounts are read.
        val typeLabel = sheet.requiredText("title", "document type")
        val (typeCode, kind) = documentType(typeLabel)
        requirePurchase(typeCode)

        val (uid, mark) = providerIds()
        if (uid != summary.text("mydata_uid") || mark != summary.text("mydata_mark")) {
            throw InconsistentSource("the summary's UID or MARK differs from the document's")
        }
        val totals = totals()
        val gross = num(totals["gross"], "total")
        val payable = num(totals["payable"], "amount payable")
        if (payable.compareTo(num(summary.text("amount"), "summary amount")) != 0) {
            throw InconsistentSource("the summary's amount differs from the document's")
        }
        val issuedDate = try {
            parseDate(required(meta, "issued_date", "issue date"), DateOrder.DMY)
        } catch (exception: DateFormatError) {
            throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
        }
        val time = timeOfDay()
        val paymentLabel = meta["payment"]?.ifEmpty { null }
        val method = paymentLabel?.let(::paymentMethod)
        if (paymentLabel != null && method == null) {
            unknown["payment_label.$paymentLabel"] = paymentLabel
        }
        val series = meta["series"]?.ifEmpty { null }
        val number = meta["number"]?.ifEmpty { null }

        return CanonicalReceipt(
            providerCode = PROVIDER_CODE,
            parserVersion = APP_PARSER_VERSION,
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
                formattedNumber = if (series != null &&
                    number != null
                ) {
                    "$series-$number"
                } else {
                    number
                },
                issuedAt = pyLocalToOffset(
                    issuedDate.atTime(time ?: LocalTime.MIDNIGHT),
                    SOURCE_TZ,
                ),
                issuedDate = issuedDate,
                currency = "EUR",
            ),
            identity = Identity(uid = uid, mark = mark),
            totals = Totals(
                gross = gross,
                net = totals["net"]?.let { num(it, "net total") },
                vat = totals["vat"]?.let { num(it, "VAT total") },
            ),
            lines = lines(),
            vatBreakdown = vatBreakdown(),
            payments = paymentLabel?.let {
                listOf(Payment(amount = payable, method = method, methodLabel = it))
            }.orEmpty(),
            coverage = Coverage(
                lineItems = true,
                lineTaxAmounts = false,
                officialCodes = false,
                mydataRegistered = true,
                issueTime = if (time != null) IssueTime.EXACT else IssueTime.DATE_ONLY,
                crossChecked = true,
            ),
            unknownFields = unknown,
        )
    }

    /** The summary's code and the printed link ("Online επιβεβαίωση") must be the link's. */
    private fun requireLinkedDocument(code: String) {
        if (summary.text("code") != code) {
            throw InconsistentSource("the page shows another receipt than the link's")
        }
        val printed = (sheet["verification"] as? JsonObject)?.text("url")?.let(::codeOf)
            ?: throw InconsistentSource("the page does not print the receipt's link")
        if (printed != code) throw InconsistentSource("the page prints another receipt's link")
    }

    /** UID and MARK from the provider block. */
    private fun providerIds(): Pair<String, String> {
        val provider = sheet.obj("provider", "provider block")
        val mark = provider.obj("mark", "MARK").requiredText("value", "MARK")
        val (fields, _) = labelMap(
            labeledPairs(provider.array("fields", "UID")),
            mapOf("UID" to "uid"),
        )
        return required(fields, "uid", "UID") to mark
    }

    private class Issuer(val party: Party, val address: Address?)

    /** The issuer: its name, its activity, labeled fields and its address (the unlabeled one). */
    private fun issuer(): Issuer {
        val issuer = sheet.obj("issuer", "issuer")
        val pairs = labeledPairs(issuer.array("fields", "issuer VAT"))
        val (values, others) = labelMap(pairs.filter { it.first.isNotEmpty() }, ISSUER_FIELDS)
        others.forEach { (label, value) -> unknown["issuer.$label"] = value }
        val address = pairs.firstOrNull { it.first.isEmpty() }?.second?.ifEmpty { null }
        return Issuer(
            party = Party(
                countryCode = "GR",
                vatNumber = required(values, "vat", "issuer VAT"),
                legalName = issuer.requiredText("name", "issuer name"),
                activity = issuer.text("subtitle")?.ifEmpty { null },
                taxOffice = values["tax_office"]?.ifEmpty { null },
            ),
            address = address?.let(::address),
        )
    }

    /** The time of day in the printed receipt's header ("ΩΡΑ: 21:10"), when it has one. */
    private fun timeOfDay(): LocalTime? {
        val header = ((sheet["receipt"] as? JsonObject)?.get("header") as? JsonArray).orEmpty()
        val match = header.filterIsInstance<JsonObject>()
            .flatMap { listOfNotNull(it.text("label"), it.text("value")) }
            .firstNotNullOfOrNull { TIME.matchEntire(it) }
            ?: return null
        val (hour, minute, second) = match.destructured
        return try {
            LocalTime.of(hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt())
        } catch (exception: DateTimeException) {
            throw FormatChanged("unreadable time '${match.value}'").apply { initCause(exception) }
        }
    }

    /** The lines: their column labels, one row of texts per line. */
    private fun lines(): List<Line> {
        val table = sheet.obj("lines", "lines")
        val columns = table.array("columns", "line columns")
            .map { keyOf((it as? JsonObject)?.text("label").orEmpty()) }
        val keys = LINE_COLUMNS.entries.associate { (label, key) ->
            key to
                columns.indexOf(keyOf(label))
        }
        if (keys.values.any { it < 0 }) throw FormatChanged("the lines have other columns")
        val lines = table.array("rows", "lines").mapIndexed { index, row ->
            val cells = (row as? JsonArray)?.map { it.content() }
            if (cells == null || cells.size != columns.size) {
                throw FormatChanged("line ${index + 1} has other columns")
            }
            line(index + 1, keys.mapValues { (_, column) -> cells[column] })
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

    private fun totals(): Map<String, String> {
        val rows = sheet.obj("analysis", "totals").array("rows", "totals")
        val (values, others) = labelMap(labeledPairs(rows), TOTAL_FIELDS)
        others.forEach { (label, value) -> unknown["totals.$label"] = value }
        return values
    }

    /** The VAT breakdown: its column labels, then one row per rate. */
    private fun vatBreakdown(): List<VatEntry> {
        val table = sheet["vatAnalysis"] as? JsonObject ?: return emptyList()
        val columns = table.array("columns", "VAT breakdown")
            .map { keyOf((it as? JsonObject)?.text("label").orEmpty()) }
        if (columns != VAT_COLUMNS) throw FormatChanged("the VAT breakdown has other columns")
        return table.array("rows", "VAT breakdown").map { row ->
            val cells = (row as? JsonArray)?.map { it.content() }
            if (cells == null || cells.size != VAT_COLUMNS.size) {
                throw FormatChanged("a VAT breakdown row is not readable")
            }
            val (net, rate, vat) = cells
            val percent = num(rate.removeSuffix("%").trim(), "VAT breakdown rate")
            VatEntry(
                net = num(net, "VAT breakdown net"),
                vat = num(vat, "VAT breakdown VAT"),
                rate = percent,
                categoryCode = vatCategoryForRate(percent),
            )
        }
    }
}

private fun address(line: String): Address {
    val match = ADDRESS.matchEntire(line) ?: return Address(street = line)
    return Address(
        street = checkNotNull(match.groups["street"]).value,
        postalCode = checkNotNull(match.groups["postal"]).value,
    )
}

/** `[{"label": …, "value": …}, …]` as (label, value) pairs. */
private fun labeledPairs(items: JsonArray): List<Pair<String, String>> =
    items.filterIsInstance<JsonObject>().map {
        it.text("label").orEmpty() to
            it.text("value").orEmpty()
    }

// --- JSON access: a missing or wrong-typed value is a format change, never a crash. ---

private fun JsonElement.content(): String = when (this) {
    JsonNull -> ""
    is JsonPrimitive -> content.trim()
    else -> throw FormatChanged("a cell is not a value")
}

private fun JsonObject.obj(key: String, where: String): JsonObject =
    this[key] as? JsonObject ?: throw FormatChanged("missing required field $where")

private fun JsonObject.array(key: String, where: String): JsonArray =
    this[key] as? JsonArray ?: throw FormatChanged("missing required field $where")

/** A value's text; null when absent or null. */
private fun JsonObject.text(key: String): String? = when (val value = this[key]) {
    null, JsonNull -> null
    is JsonPrimitive -> value.content.trim()
    else -> throw FormatChanged("$key is not a value")
}

private fun JsonObject.requiredText(key: String, where: String): String =
    text(key)?.ifEmpty { null } ?: throw FormatChanged("missing required field $where")
