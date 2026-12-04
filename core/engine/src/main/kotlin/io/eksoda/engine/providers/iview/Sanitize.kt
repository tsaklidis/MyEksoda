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
    stripActiveContent(document)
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

/** iView (Oxygen Pelatologio) receipt page (www.iview.gr). */
public val IVIEW: Provider = Provider(
    code = PROVIDER_CODE,
    hosts = setOf(HOST, BARE_HOST),
    layouts = LAYOUTS,
    recognize = ::recognize,
    parseHtml = ::parseHtml,
    sanitize = ::sanitizeHtml,
)
