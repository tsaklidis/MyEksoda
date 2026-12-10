package io.eksoda.engine.providers.pegasus

import io.eksoda.engine.providers.Provider
import io.eksoda.engine.providers.SanitizeResult
import io.eksoda.engine.providers.Secrets
import io.eksoda.engine.providers.childCells
import io.eksoda.engine.providers.fakeLike
import io.eksoda.engine.providers.finish
import io.eksoda.engine.providers.keyOf
import io.eksoda.engine.providers.parseHtml
import io.eksoda.engine.providers.redactMydataQr
import io.eksoda.engine.providers.stripActiveContent
import io.eksoda.engine.providers.textNodes
import io.eksoda.engine.providers.textOf
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.select.NodeTraversor

// Removes personal data from a saved Pegasus e-invoicing receipt page.
//
// Replaced, where they occur: the signature (in the provider block and in the print button's
// handler, as every inline handler), the inline images (the QR image encodes the signature; the
// issuer's logo goes with it), the values of every party block but the movement details (the
// delivery address is the buyer's; a buyer block would be one too), the payments' details
// beyond their method and amount, the search box's value and the myDATA QR token. HTML comments
// go (they hide template blocks, e.g. a second address). The page never prints the link's
// token. The issuer's details are a business's and stay, as do the MARK and the UID.

/**
 * Group 1: the signature after its label, in any case and length (observed: 40 upper-case hex
 * digits). Its fake (zeros and X) matches again and fakes to itself, so re-sanitizing is a no-op.
 */
private val SIGNATURE = Regex("""Υπογραφή\s*:\s*([0-9A-Za-z]{16,})""")

/** Blocks titled "Στοιχεία …" whose values stay: the movement details only. */
private val PARTY_TITLE = keyOf("Στοιχεία")
private val KEPT_BLOCKS = setOf(keyOf("Στοιχεία Κίνησης"))

public fun sanitizeHtml(rawHtml: String): SanitizeResult {
    val document = parseHtml(rawHtml)
    val secrets = Secrets()
    removeComments(document)
    for (image in document.select("img[src^=data:]")) {
        secrets.replaceAttribute(image, "src", "image")
    }
    for (element in document.select("[onclick]")) {
        secrets.replaceAttribute(element, "onclick", "script")
    }
    for (input in document.select("input[name=auth_code]")) {
        secrets.replaceAttribute(input, "value", "search")
    }
    val invoice: Element? = document.selectFirst(INVOICE)
    if (invoice != null) {
        partyBlocks(invoice).forEach { fakeValues(it, secrets) }
        fakePaymentDetails(invoice, secrets)
    }
    stripActiveContent(document)
    secrets.replacePattern(SIGNATURE, ::fakeLike, "signature")
    secrets.redactMydataQr()
    return finish(document, secrets)
}

private fun removeComments(document: Document) {
    val comments = mutableListOf<Node>()
    NodeTraversor.traverse({ node, _ -> if (node is Comment) comments += node }, document)
    comments.forEach(Node::remove)
}

/** The blocks under a bold "Στοιχεία …" title (loading, delivery, a buyer), but [KEPT_BLOCKS]. */
private fun partyBlocks(invoice: Element): List<Element> = invoice.select("div.mb-1 > strong")
    .filter { title ->
        val key = keyOf(textOf(title))
        key.startsWith(PARTY_TITLE) && key !in KEPT_BLOCKS
    }
    .mapNotNull { it.parent()?.parent() }

/** Each row's value cell, the one after its label. */
private fun fakeValues(block: Element, secrets: Secrets) {
    for (row in block.select("div.row")) {
        childCells(row).drop(1).forEach { secrets.replaceElement(it, "party") }
    }
}

/**
 * Every text a payment row holds beside its underlined method and amount (none observed), in an
 * element of its own or next to the `<u>` (a transaction id, a card number).
 */
private fun fakePaymentDetails(invoice: Element, secrets: Secrets) {
    val texts = rowsAfterTitle(invoice, PAYMENTS_TITLE).orEmpty().flatMap(::textNodes)
    for (node in texts) {
        val parent: Element? = node.parent()
        val underlined = parent != null &&
            (listOf(parent) + parent.parents()).any { it.normalName() == "u" }
        val fake = fakeLike(node.wholeText)
        if (underlined || node.isBlank || fake == node.wholeText) continue
        secrets.record(node.wholeText.trim(), "payment_details")
        node.text(fake)
    }
}

/** Pegasus e-invoicing receipt page (e-invoicing.pegcloud.io). */
public val PEGASUS: Provider = Provider(
    code = PROVIDER_CODE,
    hosts = setOf(HOST),
    layouts = LAYOUTS,
    recognize = ::recognize,
    parseHtml = ::parseHtml,
    sanitize = ::sanitizeHtml,
)
