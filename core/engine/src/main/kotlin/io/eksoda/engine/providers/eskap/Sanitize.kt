package io.eksoda.engine.providers.eskap

import io.eksoda.engine.providers.Provider
import io.eksoda.engine.providers.SanitizeResult
import io.eksoda.engine.providers.Secrets
import io.eksoda.engine.providers.childCells
import io.eksoda.engine.providers.fakeLike
import io.eksoda.engine.providers.fakeTexts
import io.eksoda.engine.providers.finish
import io.eksoda.engine.providers.keyOf
import io.eksoda.engine.providers.parseHtml
import io.eksoda.engine.providers.redactMydataQr
import io.eksoda.engine.providers.removeComments
import io.eksoda.engine.providers.stripActiveContent
import io.eksoda.engine.providers.textOf
import org.jsoup.nodes.Element

// Removes personal data from a saved ESKAP receipt page.
//
// The boxes that may hold someone's data are faked whole but for their title and labels, so a
// value in a layout not seen before is faked too: the buyer ("Στοιχεία Συναλλασσόμενου"),
// "Πληροφορίες" (all but the payment method and dispatch time: a delivery address or a remark
// would be the buyer's) and the card transactions (all but their time, amount and tip: the
// signature, the payment id). Also replaced: the provider's authentication code (it opens the
// receipt's print view: in the provider block and the print button's handler), the inline images
// (the QR image) and the myDATA QR token. HTML comments go (the page comments out a print button
// with the code; a template block could hold anything). The receipt page never prints the link's
// token; the not-found page does (its og:url), and any receipt address's token is faked. The
// issuer's details are a business's and stay, as do the MARK and the UID.

/**
 * Group 1: the authentication code in the print view's address, in any case and length (observed:
 * 40 upper-case hex digits). Its fake (zeros and X) matches again and fakes to itself, so
 * re-sanitizing is a no-op.
 */
private val AUTHENTICATION_CODE = Regex("""authentication_code=([0-9A-Za-z]{16,})""")

/** Group 1: the access token of a receipt address (fakes to itself, like the code). */
private val TOKEN = Regex("""/invoice/([0-9A-Za-z]{32})\b""")

private val AUTHENTICATION_LABEL = keyOf("Συμβολοσειρά Αυθεντικοποίησης Παρόχου")

/** The card transactions' values that stay (the time is also the transmission time). */
private val KEPT_CARD_VALUES = setOf("Ημερομηνία Συναλλαγής", "Αξία", "Φιλοδώρημα")
    .map(::keyOf).toSet()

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
    section(document, BUYER_TITLE)?.let { box ->
        secrets.fakeTexts(box, "party") { isTitle(it) || isLabelCell(it) }
    }
    section(document, INFO_TITLE)?.let { box ->
        secrets.fakeTexts(box, "info") { isTitle(it) || isLabelCell(it) || isKnownInfoValue(it) }
    }
    section(document, CARD_TITLE)?.let { box ->
        secrets.fakeTexts(box, "card_transaction") { isTitle(it) || isKeptCardItem(it) }
    }
    section(document, MARKING_TITLE)?.select("ul")?.flatMap(::alternatingPairs).orEmpty()
        .filter { (label, _) -> keyOf(textOf(label)) == AUTHENTICATION_LABEL }
        .forEach { (_, value) -> secrets.replaceElement(value, "authentication_code") }
    stripActiveContent(document)
    secrets.replacePattern(AUTHENTICATION_CODE, ::fakeLike, "authentication_code")
    secrets.replacePattern(TOKEN, ::fakeLike, "token")
    secrets.redactMydataQr()
    return finish(document, secrets)
}

/** A box's title. */
private fun isTitle(element: Element): Boolean =
    element.normalName() == "span" && element.hasClass("fw-semibold")

/** The cells of the table row of label and value that [cell] is in, else null. */
private fun rowOf(cell: Element): List<Element>? {
    val parent: Element? = cell.parent()
    val row = parent?.takeIf { cell.normalName() == "td" && it.normalName() == "tr" }
    return row?.let { childCells(it, "td") }?.takeIf { it.size == 2 }
}

/** The label cell of a row of label and value. */
private fun isLabelCell(element: Element): Boolean = rowOf(element)?.first() === element

/** The value cell of a known row of "Πληροφορίες" (the payment method, the dispatch time). */
private fun isKnownInfoValue(element: Element): Boolean {
    val cells = rowOf(element)
    return cells?.last() === element && keyOf(textOf(cells.first())) in INFO_KEYS
}

/** A card transaction's label (in bold), or the value of a kept one (time, amount, tip). */
private fun isKeptCardItem(element: Element): Boolean {
    val label: Element? = element.previousElementSibling()
    val keptValue = label?.hasClass("fw-semibold") == true &&
        keyOf(textOf(label)) in KEPT_CARD_VALUES
    val item = element.normalName() == "li"
    return item && (element.hasClass("fw-semibold") || keptValue)
}

/** ESKAP receipt page (www.eskap.gr). */
public val ESKAP: Provider = Provider(
    code = PROVIDER_CODE,
    hosts = setOf(HOST),
    layouts = LAYOUTS,
    recognize = ::recognize,
    parseHtml = ::parseHtml,
    sanitize = ::sanitizeHtml,
)
