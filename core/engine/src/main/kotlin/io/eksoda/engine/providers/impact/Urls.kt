package io.eksoda.engine.providers.impact

import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.url.ParsedUrl
import java.util.Locale

// Impact receipt URL recognition.

public const val PROVIDER_CODE: String = "impact"
public const val HOST: String = "einvoice.impact.gr"

/**
 * The optional page title glued to a link's GUID: {issuer}_{date}_{series}_{number}, or
 * {issuer}_{buyer}_{date}_… on an invoice, the issuer being the link's own prefix and VAT, which
 * the pattern's groups [prefixGroup] and [vatGroup] matched (a shared link, observed 2026-12-10:
 * "…/<GUID>EL000000000_2026-12-09_ΑΛΠW1_1"). The provider itself refuses that form, so the title
 * is left out of the canonical link. Shared with s1ecos, which serves the same pages.
 */
internal fun gluedTitle(prefixGroup: Int, vatGroup: Int): String {
    val issuer = """\$prefixGroup\$vatGroup"""
    val buyer = """(?:[A-Z]{2}[0-9A-Z]{2,14}_)?"""
    return """(?:${issuer}_$buyer\d{4}-\d{2}-\d{2}_[^/]{1,120})?"""
}

/** /p/{country prefix + 9-digit VAT}/{40-hex UID}/{32-hex access GUID}, maybe a glued title. */
private val PATH_RE = Regex(
    """^/p/([A-Z]{2})(\d{9})/([0-9A-F]{40})/([0-9A-F]{32})${gluedTitle(1, 2)}/?$""",
    RegexOption.IGNORE_CASE,
)

/** VAT prefixes (EU VIES style) → ISO country codes. */
public val COUNTRY_BY_PREFIX: Map<String, String> = mapOf("EL" to "GR")

public fun recognize(url: ParsedUrl): UrlIdentity? {
    if (url.host != HOST || url.query.isNotEmpty()) return null
    val match = PATH_RE.matchEntire(url.path) ?: return null
    val groups = match.groupValues
    val prefix = groups[1].uppercase(Locale.ROOT)
    val vat = groups[2]
    val uid = groups[3].uppercase(Locale.ROOT)
    val guid = groups[4].uppercase(Locale.ROOT)
    val country = COUNTRY_BY_PREFIX[prefix] ?: return null
    return UrlIdentity(
        providerCode = PROVIDER_CODE,
        identity = "$country:$vat:$uid",
        canonicalUrl = "https://$HOST/p/$prefix$vat/$uid/$guid",
        issuerCountry = country,
        issuerVat = vat,
        uid = uid,
    )
}
