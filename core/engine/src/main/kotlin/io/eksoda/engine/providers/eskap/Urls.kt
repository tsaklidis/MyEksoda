package io.eksoda.engine.providers.eskap

import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.url.ParsedUrl
import java.util.Locale

// ESKAP (Kappa Development) receipt URL recognition.
//
// The receipt's QR code links to www.eskap.gr/invoice/{token}, the token being 32 letters and
// digits (observed 2026-12-14, a supermarket's retail receipt). The token is the access token,
// read by the site in any case (checked 2026-12-14: the token in lower case opened the same
// receipt), so it is canonicalized to upper case. It is not the myDATA UID,
// and the link carries no VAT number. The page never prints the token. The bare eskap.gr host
// has no certificate for its name, so it is not a receipt host.

public const val PROVIDER_CODE: String = "eskap"
public const val HOST: String = "www.eskap.gr"

/** Group 1: the access token. */
private val PATH_RE = Regex("""^/invoice/([A-Za-z0-9]{32})/?$""")

/** The receipt link: a credential. Never log it. */
internal fun canonicalUrl(token: String): String = "https://$HOST/invoice/$token"

public fun recognize(url: ParsedUrl): UrlIdentity? {
    if (url.host != HOST || url.query.isNotEmpty()) return null
    val token = PATH_RE.matchEntire(url.path)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        ?: return null
    return UrlIdentity(
        providerCode = PROVIDER_CODE,
        identity = "eskap:$token",
        canonicalUrl = canonicalUrl(token),
    )
}
