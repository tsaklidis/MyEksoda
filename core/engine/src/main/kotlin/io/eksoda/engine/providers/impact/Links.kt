package io.eksoda.engine.providers.impact

import io.eksoda.engine.InvalidUrl
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.url.ParsedUrl
import io.eksoda.engine.url.parseSubmittedUrl
import java.util.Locale
import kotlin.text.RegexOption.IGNORE_CASE

// The receipt links of Impact's platform, on every host that serves its pages (Impact's own,
// s1ecos), in two forms for one receipt:
//   /v/{prefix}{VAT}-{number}-{40-hex provider authentication code}-{32-hex access GUID}
//       the receipt's QR code (observed on s1ecos 2026-11-21, on Impact 2026-12-14);
//   /p/{prefix}{VAT}/{40-hex document id}/{32-hex access GUID}
//       the form the page prints in its tax view.
// A shared link of either form may have the page title glued to its GUID ([GLUED_TITLE]), which
// the canonical link leaves out. The /v/ code is never the myDATA UID; the /p/ id usually is,
// but some issuers use an id of their own (the parser checks the page's printed link then).

/**
 * The optional page title glued to a link's GUID: {issuer}_{date}_{series}_{number}, or
 * {issuer}_{buyer}_{date}_… on an invoice, the issuer being the link's own prefix and VAT, which
 * the path patterns' groups 2 and 3 matched (a shared link, observed 2026-12-10:
 * "…/<GUID>EL000000000_2026-12-09_ΑΛΠW1_1"; on a /v/ link 2026-12-14). The provider itself
 * refuses that form.
 */
private const val GLUED_TITLE: String =
    """(?:\2\3_(?:[A-Z]{2}[0-9A-Z]{2,14}_)?\d{4}-\d{2}-\d{2}_[^/]{1,120})?"""

internal enum class LinkForm(val segment: String) { VIEW("v"), PAGE("p") }

/** Per form, groups: 1 the path after the form segment, 2 prefix, 3 VAT, 4 40-hex id, 5 GUID. */
private val PATH_RES = mapOf(
    LinkForm.VIEW to Regex(
        """^/v/(([A-Z]{2})(\d{9})-\d{1,19}-([0-9A-F]{40})-([0-9A-F]{32}))$GLUED_TITLE/?$""",
        IGNORE_CASE,
    ),
    LinkForm.PAGE to Regex(
        """^/p/(([A-Z]{2})(\d{9})/([0-9A-F]{40})/([0-9A-F]{32}))$GLUED_TITLE/?$""",
        IGNORE_CASE,
    ),
)

internal data class PlatformLink(
    val form: LinkForm,
    val country: String,
    val vat: String,
    /** The authentication code of a /v/ link, the document id of a /p/ link (uppercase). */
    val linkId: String,
    /** Uppercase. */
    val guid: String,
    /** The receipt link: a credential. Never log it. */
    val canonicalUrl: String,
)

/** The receipt link [url] is on [host], or null if it is not one. */
internal fun splitLink(url: ParsedUrl, host: String): PlatformLink? {
    if (url.host != host || url.query.isNotEmpty()) return null
    val (form, match) = PATH_RES.firstNotNullOfOrNull { (form, regex) ->
        regex.matchEntire(url.path)?.let { form to it }
    } ?: return null
    // Only letters and hex digits change: the canonical path is the matched one in uppercase.
    val groups = match.groupValues.map { it.uppercase(Locale.ROOT) }
    val country = COUNTRY_BY_PREFIX[groups[2]] ?: return null
    return PlatformLink(
        form = form,
        country = country,
        vat = groups[3],
        linkId = groups[4],
        guid = groups[5],
        canonicalUrl = "https://$host/${form.segment}/${groups[1]}",
    )
}

/** The identity of [link] under [providerCode]. */
internal fun linkIdentity(link: PlatformLink, providerCode: String): UrlIdentity = UrlIdentity(
    providerCode = providerCode,
    identity = "${link.country}:${link.vat}:${link.linkId}",
    canonicalUrl = link.canonicalUrl,
    issuerCountry = link.country,
    issuerVat = link.vat,
    // Only a /p/ link carries a document id.
    uid = link.linkId.takeIf { link.form == LinkForm.PAGE },
)

/**
 * Whether [printed], the link in the page's tax view, is the receipt of [submitted], both on
 * [host]: the same issuer and access GUID, and the same id when both links have the same form.
 */
internal fun printsPlatformLink(printed: String, submitted: UrlIdentity, host: String): Boolean {
    val page = linkOf(printed, host) ?: return false
    val link = linkOf(submitted.canonicalUrl, host) ?: return false
    return page.country == link.country && page.vat == link.vat && page.guid == link.guid &&
        (page.form != link.form || page.linkId == link.linkId)
}

private fun linkOf(text: String, host: String): PlatformLink? = try {
    splitLink(parseSubmittedUrl(text), host)
} catch (_: InvalidUrl) {
    null
} catch (_: IllegalArgumentException) {
    // urlsplit's malformed bracketed host.
    null
}
