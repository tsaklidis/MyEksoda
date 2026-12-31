package io.eksoda.engine.providers.entersoft

import io.eksoda.engine.FormatChanged
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.fetch.FetchedDocument
import io.eksoda.engine.fetch.Fetcher
import io.eksoda.engine.providers.Provider
import io.eksoda.engine.providers.SanitizeResult
import io.eksoda.engine.providers.Secrets
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.providers.childCells
import io.eksoda.engine.providers.fakeLike
import io.eksoda.engine.providers.finish
import io.eksoda.engine.providers.keyOf
import io.eksoda.engine.providers.redactMydataQr
import io.eksoda.engine.providers.stripActiveContent
import io.eksoda.engine.providers.textOf
import io.eksoda.engine.url.parseSubmittedUrl

// Removes personal data from saved Entersoft pages (shell or receipt document).
//
// Replaced in place: document UUIDs and access tokens inside receipt links and frame parameters,
// customer block values, the provider AuthenticationCode, download tokens. Removed:
// scripts/styles, the QR image URL (it encodes the receipt link), the myDATA QR token.

public const val FAKE_UUID: String = "00000000-0000-4000-8000-000000000000"
private val LINK_ID = Regex("""($UUID)_[0-9a-z]{4,32}""", RegexOption.IGNORE_CASE)
private val LINK_TOKEN = Regex("""${UUID}_([0-9a-z]{4,32})""", RegexOption.IGNORE_CASE)
private val PARAM_ID = Regex("""intRefDocID=([0-9a-z-]+)""", RegexOption.IGNORE_CASE)
private val PARAM_TOKEN = Regex("""hashToken=([0-9a-z]+)""", RegexOption.IGNORE_CASE)

/**
 * The older link's id and token (`ViewInvoice?ct=…&id=…&s=…&h=…`, its frame
 * `GetInvoice?…&id=…`), only inside those addresses, also percent-encoded (a return URL).
 */
public val FAKE_LEGACY_ID: String = "0".repeat(40)
private const val SEPARATOR = """(?:[?&]|&amp;|%3F|%26)"""
private const val EQUALS = """(?:=|%3D)"""

/** The query's start, after the path's trailing slash if any (`ViewInvoice/?ct=…`). */
private const val QUERY_START = """(?:/|%2F)?(?:\?|%3F)(?:[^"'<>\s]*?$SEPARATOR)?"""
private val LEGACY_ID = Regex(
    """(?:ViewInvoice|GetInvoice)${QUERY_START}id$EQUALS([0-9a-f]{40})""",
    RegexOption.IGNORE_CASE,
)
private val LEGACY_TOKEN = Regex(
    """ViewInvoice${QUERY_START}h$EQUALS([0-9a-z]+)""",
    RegexOption.IGNORE_CASE,
)

private fun fakeToken(token: String): String = fakeLike(token, letter = 'x')

public fun sanitizeHtml(rawHtml: String): SanitizeResult {
    val document = io.eksoda.engine.providers.parseHtml(rawHtml)
    val secrets = Secrets()

    for (block in document.select(".backgrey")) {
        val title = block.selectFirst(".BoldBlueHeader")
        if (title != null && keyOf(textOf(title)) == CUSTOMER_BLOCK) {
            for (row in block.select("div.row")) {
                val cells = childCells(row)
                if (cells.size == 2) secrets.replaceElement(cells[1], "customer")
            }
        }
    }
    for (row in document.select("div.row")) {
        val cells = childCells(row)
        if (cells.size == 2 &&
            keyOf(textOf(cells[0])) in REMARK_DROP
        ) {
            secrets.replaceElement(cells[1], "signature")
        }
    }

    sanitizeReport(document, secrets)

    for (element in document.select("[data-download-token]")) {
        secrets.replaceAttribute(element, "data-download-token", "download_token")
    }
    document.select("img[src*=CreateBarcode]").attr("src", "/api/CreateBarcode?barcode=REDACTED")
    stripActiveContent(document)

    secrets.redactMydataQr()
    secrets.replacePattern(LINK_ID, { FAKE_UUID }, "url_access_token")
    secrets.replacePattern(LINK_TOKEN, ::fakeToken, "url_access_token")
    secrets.replacePattern(PARAM_ID, { FAKE_UUID }, "url_access_token")
    secrets.replacePattern(PARAM_TOKEN, ::fakeToken, "url_access_token")
    secrets.replacePattern(LEGACY_ID, { FAKE_LEGACY_ID }, "url_access_token")
    secrets.replacePattern(LEGACY_TOKEN, ::fakeToken, "url_access_token")
    return finish(document, secrets)
}

/**
 * A document drawn as a report ([EntersoftReportLayout]): the customer block (from its title to
 * the lines: name, address, loyalty card and points), the values of the provider signature and
 * the cashier, and the inline images (the QR code encodes the receipt).
 */
private fun sanitizeReport(document: org.jsoup.nodes.Document, secrets: Secrets) {
    if (document.select("td[data-title]").isNotEmpty()) return
    val rows = reportRows(document)
    val texts = rows.map { row -> row.map(::textOf) }
    val start = customerTitleIndex(texts)
    val end = linesStartIndex(texts)
    if (start >= 0) {
        val last = if (end > start) end else rows.size
        for (row in rows.subList(start + 1, last)) {
            row.filterNot {
                textOf(it).endsWith(":")
            }.forEach { secrets.replaceElement(it, "customer") }
        }
    }
    fakeReportRemarks(rows, texts, secrets)
    for (row in rows) {
        row.forEachIndexed { index, cell ->
            if (keyOf(textOf(cell)) in REPORT_SECRET_LABELS) {
                secrets.replaceElement(row.getOrNull(index + 1), "signature")
            }
        }
    }
    for (image in document.select(
        "img[src^=data:]",
    )) {
        secrets.replaceAttribute(image, "src", "image")
    }
}

private val REMARKS_LABEL = keyOf("ΠΑΡΑΤΗΡΗΣΕΙΣ")
private val PROVIDER_LABEL = keyOf("Πάροχος")

/**
 * The remarks (free text: an order number, the buyer's name): what follows the "ΠΑΡΑΤΗΡΗΣΕΙΣ:"
 * label on its row (or in its cell), and the rows after it up to the provider block.
 */
private fun fakeReportRemarks(
    rows: List<List<org.jsoup.nodes.Element>>,
    texts: List<List<String>>,
    secrets: Secrets,
) {
    val start = texts.indexOfFirst { row -> keyOf(row.first()).startsWith(REMARKS_LABEL) }
    if (start < 0) return
    val label = rows[start].first()
    // "ΠΑΡΑΤΗΡΗΣΕΙΣ: <text>" in one cell: the whole cell is faked.
    if (keyOf(textOf(label)) != REMARKS_LABEL) secrets.replaceElement(label, "remarks")
    rows[start].drop(1).forEach { secrets.replaceElement(it, "remarks") }
    val provider = texts.drop(start + 1).indexOfFirst { keyOf(it.first()) == PROVIDER_LABEL }
    // Without the provider block the remarks' end is unknown: only the label's row is faked.
    if (provider < 0) return
    rows.subList(start + 1, start + 1 + provider).flatten()
        .forEach { secrets.replaceElement(it, "remarks") }
}

public val HOSTS: Set<String> = setOf(HOST)

/** The document endpoint answers 418 (with an "Error 404" page) for unknown documents. */
private val NOT_FOUND_STATUSES = setOf(418)
private const val STATUS_OK = 200

/** Two requests on the same host: the shell page, then the document it frames. */
public suspend fun fetchDocument(identity: UrlIdentity, fetcher: Fetcher): FetchedDocument {
    val pageUrl = parseSubmittedUrl(identity.canonicalUrl)
    val shell = fetcher.get(pageUrl, allowedHosts = HOSTS)
    val documentUrl = documentUrlFromShell(shell.text(), checkNotNull(split(pageUrl)))
    val document = fetcher.get(
        documentUrl,
        allowedHosts = HOSTS,
        acceptStatuses = NOT_FOUND_STATUSES,
    )
    if (document.status != STATUS_OK) {
        if (isNotFound(
                document.text(),
            )
        ) {
            throw ReceiptNotFound("HTTP ${document.status} with a not-found page")
        }
        throw FormatChanged("unexpected HTTP status ${document.status}")
    }
    return document
}

/** Entersoft e-receipt provider (e-invoicing.gr). */
public val ENTERSOFT: Provider = Provider(
    code = PROVIDER_CODE,
    hosts = HOSTS,
    layouts = LAYOUTS,
    recognize = ::recognize,
    parseHtml = ::parseHtml,
    sanitize = ::sanitizeHtml,
    fetchDocument = ::fetchDocument,
)
