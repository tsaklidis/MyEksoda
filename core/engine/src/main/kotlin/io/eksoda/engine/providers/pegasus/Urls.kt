package io.eksoda.engine.providers.pegasus

import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.url.ParsedUrl
import java.util.Locale

// Pegasus e-invoicing (TESAE, Pegasus Technology) receipt URL recognition.
//
// The receipt's QR code links to e-invoicing.pegcloud.io/d/{token}, the token being 29 letters
// and digits (observed 2026-12-10, an e-shop's retail receipt). The token is the access token,
// read by the site in any case (it is canonicalized to upper case): it is not the myDATA UID,
// and the link carries no VAT number. The page never prints the token.

public const val PROVIDER_CODE: String = "pegasus"
public const val HOST: String = "e-invoicing.pegcloud.io"

/** Group 1: the access token. */
private val PATH_RE = Regex("""^/d/([A-Za-z0-9]{29})/?$""")

/** The receipt link: a credential. Never log it. */
internal fun canonicalUrl(token: String): String = "https://$HOST/d/$token"

public fun recognize(url: ParsedUrl): UrlIdentity? {
    if (url.host != HOST || url.query.isNotEmpty()) return null
    val token = PATH_RE.matchEntire(url.path)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        ?: return null
    return UrlIdentity(
        providerCode = PROVIDER_CODE,
        identity = "pegasus:$token",
        canonicalUrl = canonicalUrl(token),
    )
}
