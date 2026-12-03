package io.eksoda.engine.providers.primer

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
import io.eksoda.engine.canonical.Totals
import io.eksoda.engine.mydata.documentKind
import io.eksoda.engine.mydata.isKnownVatCategory
import io.eksoda.engine.mydata.measurementUnit
import io.eksoda.engine.mydata.normalizeCode
import io.eksoda.engine.mydata.requirePurchase
import io.eksoda.engine.mydata.vatRate
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.text.Culture
import io.eksoda.engine.text.DateFormatError
import io.eksoda.engine.text.DateOrder
import io.eksoda.engine.text.collapseWhitespace
import io.eksoda.engine.text.normalizeText
import io.eksoda.engine.text.parseDate
import io.eksoda.engine.text.parseLocalDatetime
import io.eksoda.engine.text.pyLocalToOffset
import io.eksoda.engine.vocabulary.currency
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import io.eksoda.engine.mydata.paymentMethod as paymentMethodOf

// Primer API answer → CanonicalReceipt.
//
// The answer (observed 2026-12-03, a retail receipt on Primer's thermal template and an e-shop's
// on its A4 one) is {"status", "message", "data", "originalJson"}: "data" is Primer's view of the
// receipt, its issuer, header, lines, payments and totals in myDATA's own names and codes;
// "originalJson" is the document as the issuer's software submitted it, compared with the view
// (same UID, MARK, number and total) when present. Amounts are JSON numbers, read from their
// text. A UID Primer does not hold answers status "400", "Το παραστατικό δεν βρέθηκε".
// The buyer ("counterpart", "extra") and the notes are never read.

public const val PARSER_VERSION: String = "primer/1"

private val SOURCE_TZ: ZoneId = ZoneId.of("Europe/Athens")
private const val STATUS_OK = "200"
private val NOT_FOUND = normalizeText("δεν βρέθηκε")
private val DECIMAL = Regex("""^-?\d+(?:\.\d+)?$""")
private val ZERO = BigDecimal("0")

/** A line's keys the parser reads or knows to leave (income classification). */
private val LINE_KNOWN = setOf(
    "lineNumber", "name", "quantity", "measurementUnit", "netValue", "vatCategory", "vatAmount",
    "vatExemptionCategory", "withheldAmount", "feesAmount", "otherTaxesAmount", "stampDutyAmount",
    "deductionsAmount", "incomeClassification",
)

public fun parseJson(text: String, identity: UrlIdentity): CanonicalReceipt {
    val answer = try {
        Json.parseToJsonElement(text)
    } catch (exception: SerializationException) {
        throw FormatChanged("the answer is not JSON").apply { initCause(exception) }
    }
    val root = answer as? JsonObject ?: throw FormatChanged("the answer is not a JSON object")
    val status = root.text("status")
    if (status != STATUS_OK) {
        if (NOT_FOUND in normalizeText(root.text("message").orEmpty())) {
            throw ReceiptNotFound("Primer has no document with this UID")
        }
        throw FormatChanged("Primer answered status $status")
    }
    return build(root, identity)
}

private fun build(root: JsonObject, identity: UrlIdentity): CanonicalReceipt {
    val data = root.obj("data", "receipt")
    val uid = data.required("uid", "UID").uppercase(Locale.ROOT)
    if (uid != identity.uid) {
        throw InconsistentSource("the answer is for another document than the link")
    }
    val header = data.obj("invoiceHeader", "header")
    // The answer is the linked document; a delivery note is refused before its amounts are read.
    val typeCode = normalizeCode(header.required("invoiceType", "document type"))
    requirePurchase(typeCode)

    val mark = data.text("mark")
    val totals = totals(data.obj("invoiceSummary", "totals"))
    val number = header.text("aa")?.ifEmpty { null }
    val original = root["originalJson"]
    if (original != null) crossCheck(original, uid, mark, totals.gross, number)

    val time = header.text("time")?.ifEmpty { null }
    val issuedAt = try {
        val date = header.required("issueDate", "issue date")
        if (time == null) {
            pyLocalToOffset(parseDate(date, DateOrder.DMY).atTime(LocalTime.MIDNIGHT), SOURCE_TZ)
        } else {
            parseLocalDatetime("$date $time", Culture.EN, DateOrder.DMY, SOURCE_TZ)
        }
    } catch (exception: DateFormatError) {
        throw FormatChanged(exception.message.orEmpty()).apply { initCause(exception) }
    }
    val series = header.text("series")?.ifEmpty { null }
    val unknown = LinkedHashMap<String, String>()
    val lines = data.array("invoiceDetails", "lines").mapIndexed { index, line ->
        line(index + 1, line as? JsonObject ?: throw FormatChanged("line ${index + 1}"), unknown)
    }
    if (lines.isEmpty()) throw FormatChanged("no lines")
    val issuer = data.obj("issuer", "issuer")

    return CanonicalReceipt(
        providerCode = PROVIDER_CODE,
        parserVersion = PARSER_VERSION,
        culture = Culture.EN.code,
        sourceUrl = identity.canonicalUrl,
        issuer = Party(
            countryCode = issuer.text("country")?.ifEmpty { null } ?: "GR",
            vatNumber = issuer.required("vatNumber", "issuer VAT"),
            legalName = collapseWhitespace(issuer.required("companyName", "issuer name")),
            activity = issuer.text("companyActivity")?.ifEmpty { null },
            taxOffice = issuer.text("companyDoy")?.ifEmpty { null },
            gemiNumber = issuer.text("gemh")?.ifEmpty { null },
        ),
        branch = address(issuer)?.let { Branch(address = it) },
        document = Document(
            kind = documentKind(typeCode),
            typeCode = typeCode,
            series = series,
            number = number,
            formattedNumber = if (series != null && number != null) "$series-$number" else number,
            issuedAt = issuedAt,
            issuedDate = issuedAt.toLocalDate(),
            currency = currency(header.text("currency")) ?: throw FormatChanged("missing currency"),
        ),
        identity = Identity(uid = uid, mark = mark?.ifEmpty { null }),
        totals = totals,
        lines = lines,
        payments = data.array("paymentMethods", "payments").mapIndexed { index, payment ->
            payment(payment as? JsonObject ?: throw FormatChanged("payment ${index + 1}"))
        },
        coverage = Coverage(
            lineItems = true,
            lineTaxAmounts = true,
            officialCodes = true,
            mydataRegistered = true,
            issueTime = if (time == null) IssueTime.DATE_ONLY else IssueTime.EXACT,
            crossChecked = original != null,
        ),
        unknownFields = unknown,
    )
}

/** The document as submitted ("originalJson") must be the one Primer's view shows. */
private fun crossCheck(
    original: JsonElement,
    uid: String,
    mark: String?,
    gross: BigDecimal,
    number: String?,
) {
    val submitted = original as? JsonObject ?: throw FormatChanged("the submitted document")
    val invoice = submitted.array("invoice", "submitted document").singleOrNull() as? JsonObject
        ?: throw FormatChanged("the submitted document is not one invoice")
    val same = submitted.text("uid")?.uppercase(Locale.ROOT) == uid &&
        submitted.text("mark") == mark &&
        invoice.obj("invoiceHeader", "submitted header").text("aa") == number &&
        invoice.obj("invoiceSummary", "submitted totals")
            .decimal("totalGrossValue", "submitted total")?.compareTo(gross) == 0
    if (!same) throw InconsistentSource("Primer's view differs from the submitted document")
}

private fun totals(summary: JsonObject): Totals = Totals(
    gross = summary.requiredDecimal("totalGrossValue", "total"),
    net = summary.decimal("totalNetValue", "net total"),
    vat = summary.decimal("totalVatAmount", "VAT total"),
    withheld = summary.decimal("totalWithheldAmount", "withheld total"),
    fees = summary.decimal("totalFeesAmount", "fees total"),
    otherTaxes = summary.decimal("totalOtherTaxesAmount", "other taxes total"),
    stampDuty = summary.decimal("totalStampDutyAmount", "stamp duty total"),
    deductions = summary.decimal("totalDeductionsAmount", "deductions total"),
)

private fun line(index: Int, line: JsonObject, unknown: MutableMap<String, String>): Line {
    val where = "line $index"
    for ((key, value) in line) {
        if (key !in LINE_KNOWN) unknown["$where.$key"] = value.toString()
    }
    val net = line.requiredDecimal("netValue", "$where net")
    val vat = line.requiredDecimal("vatAmount", "$where VAT")
    val withheld = line.decimal("withheldAmount", where)
    val fees = line.decimal("feesAmount", where)
    val otherTaxes = line.decimal("otherTaxesAmount", where)
    val stampDuty = line.decimal("stampDutyAmount", where)
    val deductions = line.decimal("deductionsAmount", where)
    val category = normalizeCode(line.text("vatCategory"))
    val unitCode = normalizeCode(line.text("measurementUnit"))
    return Line(
        lineNumber = line.text("lineNumber")?.toIntOrNull() ?: index,
        description = collapseWhitespace(line.text("name").orEmpty()),
        // myDATA has no line total: its gross composition gives it.
        gross = net + vat + (fees ?: ZERO) + (otherTaxes ?: ZERO) + (stampDuty ?: ZERO) -
            (withheld ?: ZERO) - (deductions ?: ZERO),
        quantity = line.decimal("quantity", "$where quantity"),
        unit = measurementUnit(unitCode),
        unitCode = unitCode,
        net = net,
        vatCategoryCode = category,
        vatRate = if (isKnownVatCategory(category)) vatRate(category) else null,
        vat = vat,
        withheld = withheld,
        fees = fees,
        otherTaxes = otherTaxes,
        stampDuty = stampDuty,
        deductions = deductions,
        vatExemptionCode = normalizeCode(line.text("vatExemptionCategory")),
    )
}

private fun payment(payment: JsonObject): Payment {
    val code = normalizeCode(payment.text("type"))
    return Payment(
        amount = payment.requiredDecimal("amount", "payment amount"),
        method = paymentMethodOf(code),
        methodCode = code,
    )
}

private fun address(issuer: JsonObject): Address? {
    val street = issuer.text("companyAddress")?.ifEmpty { null }
    val city = issuer.text("companyCity")?.ifEmpty { null }
    val postalCode = issuer.text("companyTk")?.ifEmpty { null }
    if (street == null && city == null && postalCode == null) return null
    return Address(street = street, city = city, postalCode = postalCode)
}

// --- JSON access: a missing or wrong-typed value is a format change, never a crash. ---

private fun JsonObject.obj(key: String, where: String): JsonObject =
    this[key] as? JsonObject ?: throw FormatChanged("missing required field $where")

private fun JsonObject.array(key: String, where: String): JsonArray =
    this[key] as? JsonArray ?: throw FormatChanged("missing required field $where")

/** A value's text (a string or a number as written); null when absent or null. */
private fun JsonObject.text(key: String): String? = when (val value = this[key]) {
    null, JsonNull -> null
    is JsonPrimitive -> value.content.trim()
    else -> throw FormatChanged("$key is not a value")
}

private fun JsonObject.required(key: String, where: String): String =
    text(key)?.ifEmpty { null } ?: throw FormatChanged("missing required field $where")

private fun JsonObject.decimal(key: String, where: String): BigDecimal? {
    val value = text(key)?.ifEmpty { null } ?: return null
    if (!DECIMAL.matches(value)) throw FormatChanged("$where is not a number")
    return BigDecimal(value)
}

private fun JsonObject.requiredDecimal(key: String, where: String): BigDecimal =
    decimal(key, where) ?: throw FormatChanged("missing required field $where")
