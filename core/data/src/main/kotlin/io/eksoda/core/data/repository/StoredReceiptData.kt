package io.eksoda.core.data.repository

import io.eksoda.core.model.IssueTime
import io.eksoda.core.model.Money
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.model.ReceiptPayment
import io.eksoda.core.model.ReceiptWarning
import io.eksoda.core.model.VatAmount
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal

/**
 * The parts of a receipt's detail read from its stored JSON: `source_data` (the canonical
 * receipt, core:engine `sourceData`) and `validation_warnings`. Older versions or another phone
 * may have written them, and a row may be damaged, so they are read leniently, part by part:
 *
 * - An optional field that is absent keeps its default (no coverage: an exact time, with lines).
 *   An issue time this version does not know (a newer version's) reads as exact.
 * - A part that cannot be read (invalid JSON, the wrong shape or type, an amount that is not a
 *   number, a required amount the writer always stores missing) is left out; the rest shows.
 * - Damage is reported, not hidden: [warnings] then ends with [UNREADABLE], which the receipt
 *   screen shows with the other warnings.
 *
 * The receipt itself (merchant, total, lines) is in the table's columns and never depends on this.
 */
internal class StoredReceiptData(sourceData: String, validationWarnings: String, currency: String) {
    /** The first part that could not be read, if any: why [UNREADABLE] is in [warnings]. */
    var damage: IllegalArgumentException? = null
        private set

    private val source: JsonObject? = read { json.parseToJsonElement(sourceData).jsonObject }
    private val coverage: JsonObject? = read { source?.present("coverage")?.jsonObject }

    val issueTime: IssueTime = read {
        when (coverage?.present("issue_time")?.jsonPrimitive?.content) {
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
            method = PaymentMethod.fromCode(payment.present("method")?.jsonPrimitive?.content),
            label = payment.present("method_label")?.jsonPrimitive?.content,
            estimated = payment.present("derived")?.let { flag(it) } ?: false,
        )
    }

    val vatBreakdown: List<VatAmount> = entries("vat_breakdown") { entry ->
        VatAmount(
            rate = decimal(entry, "rate"),
            net = Money(required(entry, "net"), currency),
            vat = Money(required(entry, "vat"), currency),
        )
    }

    val warnings: List<ReceiptWarning> = run {
        val issues = read { json.parseToJsonElement(validationWarnings).jsonArray }.orEmpty()
        val readable = issues.mapNotNull { element ->
            read {
                val issue = element.jsonObject
                ReceiptWarning(
                    code = issue.present("code")?.jsonPrimitive?.contentOrNull ?: unreadable(),
                    lineNumber = issue.present("line_number")
                        ?.let { it.jsonPrimitive.intOrNull ?: unreadable() },
                )
            }
        }
        if (damage != null) readable + ReceiptWarning(UNREADABLE, lineNumber = null) else readable
    }

    /** [block]'s value, or null when the stored JSON does not have the shape it reads. */
    private fun <T> read(block: () -> T): T? = try {
        block()
    } catch (exception: IllegalArgumentException) {
        // Invalid JSON (SerializationException), a wrong shape or type, a malformed number.
        if (damage == null) damage = exception
        null
    }

    /** The array [key] of the source, each element by [map]; unreadable elements are left out. */
    private fun <T> entries(key: String, map: (JsonObject) -> T): List<T> {
        val array: List<JsonElement> = read { source?.present(key)?.jsonArray }.orEmpty()
        return array.mapNotNull { element -> read { map(element.jsonObject) } }
    }

    private fun decimal(entry: JsonObject, key: String): BigDecimal? =
        entry.present(key)?.let { BigDecimal(it.jsonPrimitive.content) }

    private fun required(entry: JsonObject, key: String): BigDecimal =
        decimal(entry, key) ?: unreadable()

    private fun flag(element: JsonElement): Boolean =
        element.jsonPrimitive.booleanOrNull ?: unreadable()

    companion object {
        /** The warning code of a receipt whose stored details could not all be read. */
        const val UNREADABLE = "stored_data_unreadable"
        private val json = Json { ignoreUnknownKeys = true }
    }
}

/** The value of [key], or null when it is absent or JSON null. */
private fun JsonObject.present(key: String): JsonElement? = get(key)?.takeUnless { it is JsonNull }

private fun unreadable(): Nothing = throw IllegalArgumentException("not the stored shape")
