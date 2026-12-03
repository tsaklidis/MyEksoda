package io.eksoda.engine.providers.impact

import io.eksoda.engine.providers.Provider
import io.eksoda.engine.providers.SanitizeResult
import io.eksoda.engine.providers.Secrets
import io.eksoda.engine.providers.childCells
import io.eksoda.engine.providers.fakeLike
import io.eksoda.engine.providers.finish
import io.eksoda.engine.providers.redactMydataQr
import io.eksoda.engine.providers.stripActiveContent
import io.eksoda.engine.providers.textOf
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

// Removes personal data from a saved Impact receipt page.
//
// Replaced in place (shape-preserving fakes): buyer/counterparty values (with the buyer's address,
// the delivery address, the buyer's VAT number in the page title, the customer's order number,
// reference and purpose, and any delivery party other than the named carrier), payment transaction
// ids, POS terminal id, payment and provider signatures, and the URL access GUID (→ 32 zeros)
// and provider authentication code (→ 40 zeros) wherever a receipt link or the not-found
// message shows them. Removed: scripts, styles, the QR code (it encodes the URL) and the myDATA
// QR token. The result is verified by [finish]. The s1ecos provider shares this sanitizer.

public val FAKE_GUID: String = "0".repeat(32)
public val FAKE_AUTHENTICATION: String = "0".repeat(40)
private val GUID_PATTERNS = listOf(
    // Receipt links.
    Regex("""/p/[A-Z]{2}\d{9}/[0-9A-F]{40}/([0-9A-F]{32})""", RegexOption.IGNORE_CASE),
    // s1ecos QR links: /v/{prefix}{VAT}-{number}-{authentication code}-{GUID}.
    Regex("""/v/[A-Z]{2}\d{9}-\d+-[0-9A-F]{40}-([0-9A-F]{32})""", RegexOption.IGNORE_CASE),
    // The not-found message.
    Regex("""Guid\s+([0-9A-F]{32})""", RegexOption.IGNORE_CASE),
)

/**
 * The buyer's VAT number in the title of a page that names a buyer:
 * `{issuer}_{buyer}_{date}_{series}_{number}`, each VAT number with its country prefix (observed
 * 2026-12-01 on an s1ecos invoice). A page without a buyer starts with the issuer and the date.
 */
private val BUYER_IN_TITLE =
    Regex("""<title>\s*[A-Z]{2}\d{9}_[A-Z]{2}([0-9A-Z]{2,14})_""", RegexOption.IGNORE_CASE)

/** Shorter order values are not looked for in attributes (they would match unrelated ones). */
private const val MIN_ORDER_ID_LENGTH = 4

/** Replaces [original] with its same-shape fake in every attribute of [document]. */
private fun fakeInAttributes(document: Document, original: String) {
    val fake = fakeLike(original)
    if (fake == original) return
    for (element in document.allElements) {
        // A copy: the element's attributes change below.
        for (attribute in element.attributes().asList()) {
            if (original in attribute.value) {
                element.attr(attribute.key, attribute.value.replace(original, fake))
            }
        }
    }
}

/** The label of a party's VAT number in the tax view. */
private const val PARTY_VAT_LABEL = "ΑΦΜ"

/** The VAT number a tax-view party table prints, or null. */
private fun partyVat(party: Element): String? = party.select("tr")
    .map { childCells(it, "td") }
    .firstOrNull { it.size == 2 && textOf(it[0]) == PARTY_VAT_LABEL }
    ?.let { textOf(it[1]) }

private val AUTHENTICATION_PATTERNS = listOf(
    Regex("""/v/[A-Z]{2}\d{9}-\d+-([0-9A-F]{40})-""", RegexOption.IGNORE_CASE),
    // The not-found message of a /v/ link.
    Regex("""AuthenticationCode\s+([0-9A-F]{40})""", RegexOption.IGNORE_CASE),
)

public fun sanitizeHtml(rawHtml: String): SanitizeResult {
    val document = io.eksoda.engine.providers.parseHtml(rawHtml)
    val secrets = Secrets()

    // The buyer, and where the goods were delivered (the buyer's address).
    val buyerValues = document.select(".CounterParty .value, ${Labels.COMMERCIAL_DELIVERY} .value")
    for (valueElement in buyerValues) {
        // Leaf values only (select() includes the element itself).
        if (valueElement.select(".value").size == 1) {
            secrets.replaceElement(valueElement, "counterparty")
        }
    }
    for (element in document.select(".field")) {
        if (fieldName(element) in Labels.COMMERCIAL_DROP) {
            secrets.replaceElement(element.selectFirst(".value"), "payment_or_signature")
        }
    }
    val orderValues = document.select("${Labels.COMMERCIAL_ORDER} .field")
        .filter { fieldName(it) in Labels.COMMERCIAL_ORDER_FIELDS }
        .mapNotNull { it.selectFirst(".value") }
    for (value in orderValues) {
        val original = textOf(value)
        secrets.replaceElement(value, "order")
        // The merchant may build the receipt element's id from it ("EL<VAT>-<order number>-1",
        // observed 2026-12-01): wherever an attribute repeats it, it is faked too.
        if (original.length >= MIN_ORDER_ID_LENGTH) fakeInAttributes(document, original)
    }

    // Business parties keep their values: the issuer, and a delivery's other party when it is
    // the carrier the commercial view names (the same VAT number). Read before anything changes.
    val carrierVats = document.select("${Labels.COMMERCIAL_CARRIER} .field-Vat .value")
        .map(::textOf).filter { it.isNotEmpty() }.toSet()
    fun isBusiness(party: Element): Boolean = when (textOf(party.selectFirst("h3"))) {
        Labels.ISSUER_PARTY_TITLE -> true
        Labels.RELATED_ENTITIES_PARTY_TITLE -> partyVat(party) in carrierVats
        else -> false
    }
    val business = document.select(".InvoicesDocDetailed table.Party").filter(::isBusiness).toSet()

    for (tr in document.select(".InvoicesDocDetailed tr")) {
        val cells = childCells(tr, "td")
        if (cells.size != 2) continue
        val label = textOf(cells[0])
        // Party tables are told apart only by their <h3> title; any party that is not a business
        // one is personal, like the buyer's. A party's address is a table nested in the party's
        // table.
        val party = tr.parents().firstOrNull { it.tagName() == "table" && it.hasClass("Party") }
        val inBuyerParty = party != null && party !in business
        val inDeliveryAddress =
            tr.parents().any { it.tagName() == "td" && it.hasClass(Labels.TAX_DELIVERY_ADDRESS) }
        val inCounterparty = inBuyerParty || inDeliveryAddress
        when {
            label in Labels.TAX_DROP -> secrets.replaceElement(cells[1], "payment_or_signature")
            inCounterparty -> secrets.replaceElement(cells[1], "counterparty")
        }
    }

    stripActiveContent(document)
    document.select(".qrcode-container").forEach { it.empty() }
    // Wherever it is: some pages link it from a <fluent-anchor>, not an <a>.
    secrets.redactMydataQr()
    for (pattern in GUID_PATTERNS) secrets.replacePattern(pattern, { FAKE_GUID }, "url_access_guid")
    secrets.replacePattern(BUYER_IN_TITLE, { fakeLike(it) }, "counterparty")
    for (pattern in AUTHENTICATION_PATTERNS) {
        secrets.replacePattern(pattern, { FAKE_AUTHENTICATION }, "payment_or_signature")
    }
    return finish(document, secrets)
}

/** Impact SA e-receipt provider (einvoice.impact.gr). */
public val IMPACT: Provider = Provider(
    code = PROVIDER_CODE,
    hosts = setOf(HOST),
    layouts = LAYOUTS,
    recognize = ::recognize,
    parseHtml = ::parseHtml,
    sanitize = ::sanitizeHtml,
)
