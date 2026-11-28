package io.eksoda.engine.persist

import io.eksoda.engine.canonical.IssueTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/**
 * What a stored receipt row holds beside its plain columns, read back: `source_data` (the
 * canonical receipt as [sourceData] wrote it), `validation_warnings`, and whether its day
 * `issued_local_date` can be read. Older versions or another phone may have written them, and a
 * row may be damaged, so they are read leniently, part by part:
 *
 * - An optional field that is absent keeps its default (no coverage: an exact time, with lines).
 *   An issue time this version does not know (a newer version's) reads as exact.
 * - Texts and amounts are JSON strings, as the writer stores them (amounts with their printed
 *   scale); a number, boolean, array or object in their place is the wrong type. Flags are JSON
 *   booleans and line numbers JSON numbers: a string in their place (`"true"`, `"2"`) is too.
 * - An optional field that cannot be read keeps its default too, and its entry still shows: a
 *   payment's method, label or estimated flag, a VAT line's rate, a warning's line number.
 * - A part that cannot be read (invalid JSON, the wrong shape or type, or a required amount,
 *   which the writer always stores, that is missing or not a number) is left out; the rest shows.
 * - A day that is not a date ([storedLocalDate]) is damage too; the receipt shows the day of its
 *   `issued_at` instead ([issuedDateOf]).
 * - Damage is reported, not hidden: [damaged] is set, and the receipt screen shows it with the
 *   other warnings.
 *
 * Whether the screen shows any warning ([hasWarnings]) is also stored, as `receipt.has_warnings`,
 * for the list's mark and filter (core:data `ReceiptWarningFlags`). Raise [RULES] whenever what
 * this class reads as damage changes, so the stored flags are worked out again.
 *
 * Analytics that need only the payments (core:engine `electronicPartOf`) leave out the warnings
 * and the day: none, and a day that is not read.
 */
public class StoredReceipt(
    sourceData: String,
    validationWarnings: String = "[]",
    issuedLocalDate: String? = null,
) {
    /** Whether some part could not be read; set while the properties below are read. */
    private var unreadable = issuedLocalDate != null && storedLocalDate(issuedLocalDate) == null

    private val source: JsonObject? = read { Json.parseToJsonElement(sourceData).jsonObject }
    private val coverage: JsonObject? = read { source?.present("coverage")?.jsonObject }

    public val issueTime: IssueTime = read {
        val code = coverage?.string("issue_time")
        IssueTime.entries.firstOrNull { it.code == code }
    } ?: IssueTime.EXACT

    public val hasLineItems: Boolean = read {
        coverage?.present("line_items")?.let(::flag)
    } ?: true

    public val payments: List<StoredPayment> = entries("payments") { payment ->
        StoredPayment(
            amount = required(payment, "amount"),
            method = read { payment.string("method") },
            label = read { payment.string("method_label") },
            estimated = read { payment.present("derived")?.let(::flag) } ?: false,
        )
    }

    public val vatBreakdown: List<StoredVat> = entries("vat_breakdown") { entry ->
        StoredVat(
            rate = read { decimal(entry, "rate") },
            net = required(entry, "net"),
            vat = required(entry, "vat"),
        )
    }

    /** The stored warnings that can be read; [damaged] says whether some could not. */
    public val warnings: List<StoredWarning> =
        read { Json.parseToJsonElement(validationWarnings).jsonArray }.orEmpty()
            .mapNotNull { element ->
                read {
                    val issue = element.jsonObject
                    StoredWarning(
                        code = issue.string("code") ?: unreadable(),
                        lineNumber = read {
                            issue.present("line_number")?.let(::lineNumber)
                        },
                    )
                }
            }

    /** Whether some part could not be read. Declared last, so every part has been read. */
    public val damaged: Boolean = unreadable

    /** Whether the receipt screen shows a warning: a stored one, or the damage notice. */
    public val hasWarnings: Boolean get() = damaged || warnings.isNotEmpty()

    /** [block]'s value, or null when the stored JSON does not have the shape it reads. */
    private fun <T> read(block: () -> T): T? = try {
        block()
    } catch (_: IllegalArgumentException) {
        // Invalid JSON (SerializationException), a wrong shape or type, a malformed number.
        unreadable = true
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
        element.nonString().booleanOrNull ?: unreadable()

    private fun lineNumber(element: JsonElement): Int =
        element.nonString().intOrNull ?: unreadable()

    public companion object {
        /**
         * The version of what counts as damage. 1: the first rules (0.3.14). Raising it makes
         * core:data work every stored `has_warnings` out again at the next start.
         */
        public const val RULES: Int = 1
    }
}

/** A stored payment: [method] is its code (`card`, `cash`, …), null when absent or unreadable. */
public data class StoredPayment(
    val amount: BigDecimal,
    val method: String?,
    val label: String?,
    val estimated: Boolean,
)

public data class StoredVat(val rate: BigDecimal?, val net: BigDecimal, val vat: BigDecimal)

public data class StoredWarning(val code: String, val lineNumber: Int?)

/**
 * `issued_local_date` as a date, or null when it is not one: exactly `YYYY-MM-DD` and a real
 * day. The SQL that ranges over days asks the same (core:database `ReceiptDao.READABLE_DAY`;
 * core:data `DamagedDayTest` keeps them in step).
 */
public fun storedLocalDate(text: String): LocalDate? {
    if (!DAY.matches(text)) return null
    return try {
        LocalDate.parse(text)
    } catch (_: DateTimeParseException) {
        null
    }
}

/**
 * The day a receipt counts for: its stored `issued_local_date`, or, when that cannot be read, the
 * day of `issued_at` in [zone], which is how the importer works it out.
 */
public fun issuedDateOf(issuedLocalDate: String, issuedAt: Long, zone: ZoneId): LocalDate =
    storedLocalDate(issuedLocalDate) ?: Instant.ofEpochMilli(issuedAt).atZone(zone).toLocalDate()

private val DAY = Regex("""\d{4}-\d{2}-\d{2}""")

/** The value of [key], or null when it is absent or JSON null. */
private fun JsonObject.present(key: String): JsonElement? = get(key)?.takeUnless { it is JsonNull }

/** The string [key], or null when it is absent or JSON null; any other type is unreadable. */
private fun JsonObject.string(key: String): String? = present(key)?.let { value ->
    (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: unreadable()
}

/** A JSON boolean or number; a string is the wrong type, even one that reads as either. */
private fun JsonElement.nonString(): JsonPrimitive =
    (this as? JsonPrimitive)?.takeUnless { it.isString } ?: unreadable()

private fun unreadable(): Nothing = throw IllegalArgumentException("not the stored shape")
