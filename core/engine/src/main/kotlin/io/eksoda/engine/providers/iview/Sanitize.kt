package io.eksoda.engine.providers.iview

import io.eksoda.engine.providers.Provider
import io.eksoda.engine.providers.SanitizeResult
import io.eksoda.engine.providers.Secrets
import io.eksoda.engine.providers.fakeLike
import io.eksoda.engine.providers.finish
import io.eksoda.engine.providers.linesOf
import io.eksoda.engine.providers.parseHtml
import io.eksoda.engine.providers.redactMydataQr
import io.eksoda.engine.providers.stripActiveContent
import io.eksoda.engine.providers.textNodes
import io.eksoda.engine.providers.textOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

// Removes personal data from a saved iView receipt page.
//
// Replaced, where they occur: the document code (the receipt link's access token, in the search
// box, the PDF forms and the printed link), the QR image (it encodes the link), the CSRF token,
// the authentication code (card and provider block), the buyer (card and printable cell), the
// delivery details (the destination names the buyer), the remarks and the payment terms and
// comments note (an order number), the customer balance and the myDATA QR token. The issuer's
// details are a business's and stay, as do the MARK and the UID.
//
// The app page (2026-12-29) holds the same values in its JSON ([APP_DATA]); they are faked there
// ([sanitizeAppData]) and the script is kept, since the parser reads it.

/** Group 1: the document code in a link or form action. */
private val CODE_IN_LINK = Regex("""iview\.gr/(\d{12,30})""")
private val DIGIT = Regex("""\d""")
private val HEX_RUN = Regex("""[0-9A-F]{40}""")
private const val AUTH_LABEL = "AUTH CODE"
private const val BALANCE_LABEL = "ΥΠΟΛΟΙΠΟ"

/** The heading of the note after the totals: a paragraph starting "Όροι πληρωμής & Σχόλια :". */
private val COMMENTS_HEADING = Regex("""^Όροι πληρωμής\s*&\s*Σχόλια\s*:""")

public fun sanitizeHtml(rawHtml: String): SanitizeResult {
    val document = parseHtml(rawHtml)
    val secrets = Secrets()
    for (input in document.select("input#search_parastatiko")) {
        val code = input.attr("value")
        secrets.replaceAttribute(input, "value", "document_code", DIGIT.replace(code, "0"))
    }
    for (image in document.select("img.qr_svg")) secrets.replaceAttribute(image, "src", "qr_code")
    for (meta in document.select("meta[name=csrf-token]")) {
        secrets.replaceAttribute(meta, "content", "csrf_token")
    }
    secrets.replaceElement(document.selectFirst("#authkey_code"), "authentication_code")
    secrets.replaceElement(document.selectFirst("#customer_name"), "buyer")
    secrets.replaceElement(document.selectFirst("#customer_afm"), "buyer")
    val printable: Element? = document.selectFirst(PRINTABLE)
    if (printable != null) sanitizePrintable(printable, secrets)
    val appData: Element? = document.selectFirst(APP_DATA)
    if (appData != null) sanitizeAppData(appData, secrets)
    stripActiveContent(document) { it.`is`(APP_DATA) }
    secrets.replacePattern(CODE_IN_LINK, { DIGIT.replace(it, "0") }, "document_code")
    secrets.redactMydataQr()
    return finish(document, secrets)
}

private fun sanitizePrintable(printable: Element, secrets: Secrets) {
    for (cell in printable.select("td")) {
        val lines = linesOf(cell)
        when {
            lines.firstOrNull() == BUYER_TITLE ->
                fakeValues(cell, secrets, "buyer", keep = 1, inlineLabels = true)

            lines.any { it.startsWith(AUTH_LABEL) } -> fakeAuthCode(cell, secrets)

            // Remarks: the cell that spans the totals' rows (an order number, a buyer's note).
            cell.hasAttr("rowspan") -> fakeValues(cell, secrets, "remarks")
        }
    }
    for (cell in printable.select("table#transfer_data td")) {
        fakeValues(cell, secrets, "delivery")
    }
    for (paragraph in printable.select("p")) {
        val text = textOf(paragraph)
        if (BALANCE_LABEL in text) {
            paragraph.select("strong").forEach { secrets.replaceElement(it, "balance") }
        }
        if (COMMENTS_HEADING.containsMatchIn(text)) fakeComments(paragraph, secrets)
    }
}

/**
 * The payment terms and comments note: anything after the heading's colon, and the `<div>` that
 * follows the heading (where iView puts the note, e.g. an order number). The note is free text:
 * unlike [fakeValues], bold (`<strong>`) parts are values too.
 */
private fun fakeComments(heading: Element, secrets: Secrets) {
    var inNote = false
    for (node in textNodes(heading)) {
        val text = node.wholeText
        if (!inNote && ':' !in text) continue
        val start = if (inNote) 0 else text.indexOf(':') + 1
        inNote = true
        fake(node, start until text.length, secrets, "remarks")
    }
    val note: Element? = heading.nextElementSibling()
    if (note != null && note.normalName() == "div") {
        for (node in textNodes(note)) fake(node, node.wholeText.indices, secrets, "remarks")
    }
}

/**
 * Fakes the text of [cell] outside its labels and its first [keep] lines. Labels are `<strong>`
 * elements, or with [inlineLabels] the text before a line's colon ("ΔΙΕΥΘΥΝΣΗ: …").
 */
private fun fakeValues(
    cell: Element,
    secrets: Secrets,
    category: String,
    keep: Int = 0,
    inlineLabels: Boolean = false,
) {
    val kept = linesOf(cell).take(keep).toSet()
    for (node in textNodes(cell)) {
        val text = node.wholeText
        val isLabel = node.parent()?.normalName() == "strong"
        if (text.isBlank() || isLabel || text.trim() in kept) continue
        val start = if (inlineLabels && ':' in text) text.indexOf(':') + 1 else 0
        fake(node, start until text.length, secrets, category)
    }
}

/** The provider block's authentication code, the 40 hex digits after its label. */
private fun fakeAuthCode(cell: Element, secrets: Secrets) {
    for (node in textNodes(cell)) {
        HEX_RUN.find(node.wholeText)?.let { match ->
            val previous = node.previousSibling() as? Element
            if (previous != null && AUTH_LABEL in textOf(previous)) {
                fake(node, match.range, secrets, "authentication_code")
            }
        }
    }
}

private fun fake(node: TextNode, range: IntRange, secrets: Secrets, category: String) {
    val text = node.wholeText
    val original = text.substring(range)
    val fake = fakeLike(original)
    if (original.isBlank() || original == fake) return
    node.text(text.replaceRange(range, fake))
    secrets.record(original.trim(), category)
}

/**
 * Where the app page's JSON holds personal data: a path of keys ("*": every array item) and how
 * to fake it. A path to an object or array fakes every value under it.
 */
private val APP_SPOTS: List<Pair<List<String>, String>> = listOf(
    listOf("props", "code") to "document_code",
    listOf("props", "document", "code") to "document_code",
    listOf("url") to "document_code",
    listOf("props", "document", "customer_name") to "buyer",
    listOf("props", "document", "customer_vat") to "buyer",
    listOf("props", "document", "mydata_auth_code") to "authentication_code",
    listOf("props", "document", "payment_url") to "payment",
    listOf("props", "sheet", "provider", "fields") to "authentication_code",
    listOf("props", "sheet", "qrImage") to "qr_code",
    // Null on the pages seen; an image here (the AADE QR encodes the myDATA token) is emptied.
    listOf("props", "sheet", "aadeQr") to "qr_code",
    listOf("props", "sheet", "stamp") to "qr_code",
    listOf("props", "sheet", "customer") to "buyer",
    listOf("props", "sheet", "notes", "text") to "remarks",
    listOf("props", "sheet", "terms", "paragraphs") to "remarks",
    listOf("props", "sheet", "lines", "rowNotes") to "remarks",
    listOf("props", "sheet", "balance", "*", "value") to "balance",
    listOf("props", "sheet", "shipping") to "delivery",
    listOf("props", "sheet", "payment") to "payment",
    listOf("props", "sheet", "signatures") to "signature",
    listOf("props", "sheet", "receipt", "customer") to "buyer",
)

/** Labels in the faked parts that are kept: the provider block's UID stays. */
private val APP_KEPT_LABELS = setOf("label", "align")

/** Fakes the app page's JSON in place ([APP_SPOTS]); the UID label and value stay. */
private fun sanitizeAppData(script: Element, secrets: Secrets) {
    val data = try {
        Json.parseToJsonElement(script.data())
    } catch (_: kotlinx.serialization.SerializationException) {
        return
    }
    val sanitized = APP_SPOTS.fold(data) { element, (path, category) ->
        element.fakeAt(path, category, secrets)
    }
    script.empty()
    script.appendChild(DataNode(Json.encodeToString(JsonElement.serializer(), sanitized)))
}

private fun JsonElement.fakeAt(
    path: List<String>,
    category: String,
    secrets: Secrets,
): JsonElement {
    val key = path.firstOrNull() ?: return fakeAll(category, secrets)
    val rest = path.drop(1)
    return when {
        key == "*" && this is JsonArray -> JsonArray(map { it.fakeAt(rest, category, secrets) })

        this is JsonObject && key in this -> JsonObject(
            mapValues { (name, value) ->
                if (name == key) value.fakeAt(rest, category, secrets) else value
            },
        )

        else -> this
    }
}

/**
 * Every value under [this] faked, but labels; in the provider block's fields, the UID's value
 * stays (it is no secret: the MARK and UID are kept everywhere).
 */
private fun JsonElement.fakeAll(category: String, secrets: Secrets): JsonElement = when (this) {
    is JsonObject -> if ((this["label"] as? JsonPrimitive)?.content == "UID") {
        this
    } else {
        JsonObject(
            mapValues { (name, value) ->
                if (name in APP_KEPT_LABELS) value else value.fakeAll(category, secrets)
            },
        )
    }

    is JsonArray -> JsonArray(map { it.fakeAll(category, secrets) })

    JsonNull -> this

    is JsonPrimitive -> {
        val value = content
        val fake = if (category == "qr_code") "" else fakeLike(value)
        if (!isString || value.isBlank() || fake == value) {
            this
        } else {
            secrets.record(value.trim(), category)
            JsonPrimitive(fake)
        }
    }
}

/** iView (Oxygen Pelatologio) receipt page (www.iview.gr). */
public val IVIEW: Provider = Provider(
    code = PROVIDER_CODE,
    hosts = setOf(HOST, BARE_HOST),
    layouts = LAYOUTS,
    recognize = ::recognize,
    parseHtml = ::parseHtml,
    sanitize = ::sanitizeHtml,
)
