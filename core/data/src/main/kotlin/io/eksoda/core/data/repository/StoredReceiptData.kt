package io.eksoda.core.data.repository

import io.eksoda.core.model.IssueTime
import io.eksoda.core.model.Money
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.model.ReceiptPayment
import io.eksoda.core.model.ReceiptWarning
import io.eksoda.core.model.ReceiptWarning.Companion.STORED_DATA_UNREADABLE
import io.eksoda.core.model.VatAmount
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * The parts of a receipt's detail read from its stored JSON: `source_data` (the canonical
 * receipt, core:engine `sourceData`) and `validation_warnings`, and whether its day
 * `issued_local_date` can be read. Older versions or another phone may have written them, and a
 * row may be damaged, so they are read leniently, part by part:
 *
 * - An optional field that is absent keeps its default (no coverage: an exact time, with lines).
 *   An issue time this version does not know (a newer version's) reads as exact.
 * - Texts and amounts are JSON strings, as the writer stores them (amounts with their printed
 *   scale); a number, boolean, array or object in their place is the wrong type.
 * - An optional field that cannot be read keeps its default too, and its entry still shows.
 * - A part that cannot be read (invalid JSON, the wrong shape or type, or a required amount,
 *   which the writer always stores, that is missing or not a number) is left out; the rest shows.
 * - A day that is not a date (`YYYY-MM-DD`) is damage too; the receipt shows the day of its
 *   `issued_at` instead ([issuedDateOf]).
 * - Damage is reported, not hidden: [warnings] then ends with [STORED_DATA_UNREADABLE], which
 *   the receipt screen shows with the other warnings.
 *
 * The receipt itself (merchant, total, lines) is in the table's columns and never depends on this.
 * Whether [warnings] is empty is also stored, as `receipt.has_warnings`, for the list's mark and
 * filter ([ReceiptWarningFlags]).
 */
internal class StoredReceiptData(
    sourceData: String,
    validationWarnings: String,
    issuedLocalDate: String,
    currency: String,
) {
    /** Whether some part could not be read; set while the properties below are read. */
    private var damaged = storedLocalDate(issuedLocalDate) == null

    private val source: JsonObject? = read { Json.parseToJsonElement(sourceData).jsonObject }
    private val coverage: JsonObject? = read { source?.present("coverage")?.jsonObject }

    val issueTime: IssueTime = read {
        when (coverage?.string("issue_time")) {
            "approximate" -> IssueTime.APPROXIMATE
            "date_only" -> IssueTime.DATE_ONLY
            else -> IssueTime.EXACT
        }
    } ?: IssueTime.EXACT

    val hasLineItems: Boolean = read {
        coverage?.present("line_items")?.let { it.jsonPrimitive.booleanOrNull ?: unreadable() }
    } ?: true

    val payments: List<ReceiptPayment> = entries("payments") { payment ->
        ReceiptPayment(
            amount = Money(required(payment, "amount"), currency),
            method = PaymentMethod.fromCode(read { payment.string("method") }),
            label = read { payment.string("method_label") },
            estimated = read { payment.present("derived")?.let(::flag) } ?: false,
        )
    }

    val vatBreakdown: List<VatAmount> = entries("vat_breakdown") { entry ->
        VatAmount(
            rate = read { decimal(entry, "rate") },
            net = Money(required(entry, "net"), currency),
            vat = Money(required(entry, "vat"), currency),
        )
    }

    private val readableWarnings: List<ReceiptWarning> =
        read { Json.parseToJsonElement(validationWarnings).jsonArray }.orEmpty()
            .mapNotNull { element ->
                read {
                    val issue = element.jsonObject
                    ReceiptWarning(
                        code = issue.string("code") ?: unreadable(),
                        lineNumber = issue.present("line_number")
                            ?.let { it.jsonPrimitive.intOrNull ?: unreadable() },
                    )
                }
            }

    /**
     * The stored warnings, then [STORED_DATA_UNREADABLE] when some part could not be read. A
     * getter, so every part is read by the time it is asked, whatever the declaration order.
     */
    val warnings: List<ReceiptWarning>
        get() = if (damaged) {
            readableWarnings + ReceiptWarning(STORED_DATA_UNREADABLE, lineNumber = null)
        } else {
            readableWarnings
        }

    /** [block]'s value, or null when the stored JSON does not have the shape it reads. */
    private fun <T> read(block: () -> T): T? = try {
        block()
    } catch (_: IllegalArgumentException) {
        // Invalid JSON (SerializationException), a wrong shape or type, a malformed number.
        damaged = true
        null
    }

    /** The array [key] of the source, each element by [map]; unreadable elements are left out. */
    private fun <T> entries(key: String, map: (JsonObject) -> T): List<T> {
        val array: List<JsonElement> = read { source?.present(key)?.jsonArray }.orEmpty()
        return array.mapNotNull { element -> read { map(element.jsonObject) } }
    }

    private fun decimal(entry: JsonObject, key: String): BigDecimal? =
        entry.string(key)?.let(::BigDecimal)

    private fun required(entry: JsonObject, key: String): BigDecimal =
        decimal(entry, key) ?: unreadable()

    private fun flag(element: JsonElement): Boolean =
        element.jsonPrimitive.booleanOrNull ?: unreadable()
}

/** The value of [key], or null when it is absent or JSON null. */
private fun JsonObject.present(key: String): JsonElement? = get(key)?.takeUnless { it is JsonNull }

/** The string [key], or null when it is absent or JSON null; any other type is unreadable. */
private fun JsonObject.string(key: String): String? = present(key)?.let { value ->
    (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: unreadable()
}

private fun unreadable(): Nothing = throw IllegalArgumentException("not the stored shape")

/** `issued_local_date` as a date, or null when it is not one (damaged, or not `YYYY-MM-DD`). */
internal fun storedLocalDate(text: String): LocalDate? = try {
    LocalDate.parse(text)
} catch (_: DateTimeParseException) {
    null
}

/**
 * The day a receipt counts for: its stored `issued_local_date`, or, when that cannot be read, the
 * day of `issued_at` in [zone], which is how the importer works it out.
 */
internal fun issuedDateOf(issuedLocalDate: String, issuedAt: Long, zone: ZoneId): LocalDate =
    storedLocalDate(issuedLocalDate) ?: Instant.ofEpochMilli(issuedAt).atZone(zone).toLocalDate()
