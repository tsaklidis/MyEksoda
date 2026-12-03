package io.eksoda.engine.providers.rapidsign

import io.eksoda.engine.providers.NO_BREAK_SPACE
import io.eksoda.engine.providers.Provider
import io.eksoda.engine.providers.SanitizeResult
import io.eksoda.engine.providers.Secrets
import io.eksoda.engine.providers.finish
import io.eksoda.engine.providers.parseHtml
import io.eksoda.engine.providers.redactMydataQr
import io.eksoda.engine.providers.stripActiveContent
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor

// Removes personal data from a saved RapidSign receipt page.
//
// The receipt names no buyer. What identifies it is replaced: the access UUID of its link (in the
// script that draws its QR code, kept because the parser checks the link), the myDATA QR token,
// and the footer's authentication code ("Συμβολοσειρά") and signature ("Υπογραφή"), each printed
// over two lines. The header's phone number is replaced too: a small shop's may be its owner's
// mobile. The MARK and UID stay, as on the other providers' samples.

/** The scripts that draw the receipt's QR codes: data only, kept for the link check. */
private fun isQrScript(element: Element): Boolean =
    element.normalName() == "script" && "new QRCode(" in element.data()

/** Group 1: the access UUID in the receipt's own link. */
private val LINK_UUID =
    Regex("""rapidsign\.gr/invoices/preview/qr/\d{9}/([0-9a-f-]{36})""", RegexOption.IGNORE_CASE)
private val HEX_DIGIT = Regex("[0-9A-Fa-f]")
private val ALPHANUMERIC = Regex("[0-9A-Za-z]")

/** Group 1: the phone number. */
private val PHONE = Regex("""ΤΗΛ\s*:\s*(\d[\d ]{4,}\d)""")

/** A footer line naming a secret, group 1 its label. */
private val SECRET_LINE = Regex("""^\s*(Συμβολοσειρά|Υπογραφή)\s*:\s*[0-9A-F]+\s*$""")
private val HEX_LINE = Regex("""^\s*[0-9A-F]+\s*$""")
private val HEX_RUN = Regex("""[0-9A-F]{8,}""")
private val SECRET_CATEGORIES =
    mapOf("Συμβολοσειρά" to "authentication_code", "Υπογραφή" to "signature")

public fun sanitizeHtml(rawHtml: String): SanitizeResult {
    val document = parseHtml(rawHtml)
    val secrets = Secrets()
    val receipt: Element? = document.selectFirst(RECEIPT)
    if (receipt != null) fakeReceiptSecrets(receipt, secrets)
    stripActiveContent(document, keep = ::isQrScript)
    secrets.replacePattern(LINK_UUID, { HEX_DIGIT.replace(it, "0") }, "access_uuid")
    secrets.redactMydataQr()
    return finish(document, secrets)
}

/** Fakes the phone number and each secret's value, on its line and the hex lines below it. */
private fun fakeReceiptSecrets(receipt: Element, secrets: Secrets) {
    var category: String? = null
    for (node in textNodes(receipt)) {
        val text = node.wholeText.replace(NO_BREAK_SPACE, ' ')
        if (text.isBlank()) continue
        PHONE.find(text)?.let { fake(node, checkNotNull(it.groups[1]).range, secrets, "phone") }
        val labeled = SECRET_LINE.matchEntire(text)
        category = when {
            labeled != null -> SECRET_CATEGORIES.getValue(labeled.groupValues[1])
            category != null && HEX_LINE.matches(text) -> category
            else -> null
        }
        val value = HEX_RUN.findAll(text).lastOrNull()
        if (category != null && value != null) fake(node, value.range, secrets, category)
    }
}

/** Replaces the digits and letters of [range] in [node]'s text with zeros. */
private fun fake(node: TextNode, range: IntRange, secrets: Secrets, category: String) {
    val text = node.wholeText
    val original = text.substring(range)
    val fake = ALPHANUMERIC.replace(original, "0")
    if (original == fake) return
    node.text(text.replaceRange(range, fake))
    secrets.record(original.trim(), category)
}

private fun textNodes(root: Element): List<TextNode> {
    val nodes = mutableListOf<TextNode>()
    NodeTraversor.traverse({ node, _ -> if (node is TextNode) nodes += node }, root)
    return nodes
}

/** RapidSign (MAT Advanced Technology) receipt preview page (invoices.rapidsign.gr). */
public val RAPIDSIGN: Provider = Provider(
    code = PROVIDER_CODE,
    hosts = setOf(HOST),
    layouts = LAYOUTS,
    recognize = ::recognize,
    parseHtml = ::parseHtml,
    sanitize = ::sanitizeHtml,
)
