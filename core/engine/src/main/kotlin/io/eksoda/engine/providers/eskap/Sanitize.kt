package io.eksoda.engine.providers.eskap

import io.eksoda.engine.providers.Provider
import io.eksoda.engine.providers.SanitizeResult
import io.eksoda.engine.providers.Secrets
import io.eksoda.engine.providers.fakeLike
import io.eksoda.engine.providers.finish
import io.eksoda.engine.providers.keyOf
import io.eksoda.engine.providers.parseHtml
import io.eksoda.engine.providers.redactMydataQr
import io.eksoda.engine.providers.stripActiveContent
import io.eksoda.engine.providers.textOf
import org.jsoup.nodes.Element

// Removes personal data from a saved ESKAP receipt page.
//
// Replaced, where they occur: the buyer's values ("Στοιχεία Συναλλασσόμενου"), every value of
// "Πληροφορίες" but the payment method and dispatch time (a delivery address or remark would be
// the buyer's), the provider's authentication code (it opens the receipt's print view: in the
// provider block, the print button's handler, a script and an HTML comment), every value of the
// card transactions but their time, amount and tip (the signature, the payment id), the inline
// images (the QR image) and the myDATA QR token. The receipt page never prints the link's token;
// the not-found page does (its og:url), and any receipt address's token is faked. The issuer's
// details are a business's and stay, as do the MARK and the UID.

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
    for (image in document.select("img[src^=data:]")) {
        secrets.replaceAttribute(image, "src", "image")
    }
    for (element in document.select("[onclick]")) {
        secrets.replaceAttribute(element, "onclick", "script")
    }
    section(document, BUYER_TITLE)?.let(::tableRows).orEmpty()
        .forEach { (_, value) -> secrets.replaceElement(value, "party") }
    fakeInfo(document, secrets)
    section(document, MARKING_TITLE)?.select("ul")?.flatMap(::alternatingPairs).orEmpty()
        .filter { (label, _) -> keyOf(textOf(label)) == AUTHENTICATION_LABEL }
        .forEach { (_, value) -> secrets.replaceElement(value, "authentication_code") }
    section(document, CARD_TITLE)?.select("ul")?.flatMap(::alternatingPairs).orEmpty()
        .filter { (label, _) -> keyOf(textOf(label)) !in KEPT_CARD_VALUES }
        .forEach { (_, value) -> secrets.replaceElement(value, "card_transaction") }
    stripActiveContent(document)
    secrets.replacePattern(AUTHENTICATION_CODE, ::fakeLike, "authentication_code")
    secrets.replacePattern(TOKEN, ::fakeLike, "token")
    secrets.redactMydataQr()
    return finish(document, secrets)
}

/** "Πληροφορίες": every row's value but the known ones, and every row of one cell (remarks). */
private fun fakeInfo(document: Element, secrets: Secrets) {
    val block = section(document, INFO_TITLE) ?: return
    val known = INFO_FIELDS.keys.map(::keyOf).toSet()
    for ((label, value) in tableRows(block)) {
        if (keyOf(textOf(label)) !in known) secrets.replaceElement(value, "info")
    }
    block.select("td[colspan]").forEach { secrets.replaceElement(it, "info") }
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
