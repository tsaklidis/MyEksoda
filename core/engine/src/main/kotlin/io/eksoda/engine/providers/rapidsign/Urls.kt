package io.eksoda.engine.providers.rapidsign

import io.eksoda.engine.InvalidUrl
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.url.ParsedUrl
import io.eksoda.engine.url.parseSubmittedUrl
import java.util.Locale
import kotlin.text.RegexOption.IGNORE_CASE

// RapidSign (MAT Advanced Technology) receipt URL recognition.
//
// The receipt's QR code is /invoices/preview/qr/{issuer VAT}/{document UUID}, printed all in
// capitals (observed 2026-12-03); the server answers the same page whatever the case. The UUID
// is the access token, not the myDATA UID (the page prints the UID).

public const val PROVIDER_CODE: String = "rapidsign"
public const val HOST: String = "invoices.rapidsign.gr"
private const val PREVIEW_PATH = "/invoices/preview/qr"
private const val UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"

/** Groups: 1 issuer VAT, 2 document UUID. */
private val PATH_RE = Regex("""^$PREVIEW_PATH/(\d{9})/($UUID)/?$""", IGNORE_CASE)

internal data class RapidSignLink(
    val vat: String,
    /** Lowercase. */
    val documentId: String,
) {
    /** The receipt link: a credential. Never log it. */
    val canonicalUrl: String get() = "https://$HOST$PREVIEW_PATH/$vat/$documentId"
}

internal fun split(url: ParsedUrl): RapidSignLink? {
    if (url.host != HOST || url.query.isNotEmpty()) return null
    val match = PATH_RE.matchEntire(url.path) ?: return null
    return RapidSignLink(
        vat = match.groupValues[1],
        documentId = match.groupValues[2].lowercase(Locale.ROOT),
    )
}

public fun recognize(url: ParsedUrl): UrlIdentity? {
    val link = split(url) ?: return null
    return UrlIdentity(
        providerCode = PROVIDER_CODE,
        identity = "rapidsign:${link.documentId}",
        canonicalUrl = link.canonicalUrl,
        issuerCountry = "GR",
        issuerVat = link.vat,
    )
}

/** The link [text] names, if it is a RapidSign receipt link. */
internal fun linkOf(text: String): RapidSignLink? = try {
    split(parseSubmittedUrl(text))
} catch (_: InvalidUrl) {
    null
} catch (_: IllegalArgumentException) {
    // urlsplit's malformed bracketed host.
    null
}
