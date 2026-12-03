package io.eksoda.engine.providers.iview

import io.eksoda.engine.InvalidUrl
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.url.ParsedUrl
import io.eksoda.engine.url.parseSubmittedUrl

// iView (Oxygen Pelatologio) receipt URL recognition.
//
// The receipt prints www.iview.gr/{document code}, the code being a 20-digit number; the bare
// iview.gr host redirects to it (observed 2026-12-03). The code is the access token: it is not
// the myDATA UID, and the page prints no VAT number in the link.

public const val PROVIDER_CODE: String = "iview"
public const val HOST: String = "www.iview.gr"
internal const val BARE_HOST: String = "iview.gr"

/** Group 1: the document code. */
private val PATH_RE = Regex("""^/(\d{12,30})/?$""")

internal fun documentCode(url: ParsedUrl): String? {
    if (url.host != HOST && url.host != BARE_HOST) return null
    if (url.query.isNotEmpty()) return null
    return PATH_RE.matchEntire(url.path)?.groupValues?.get(1)
}

/** The receipt link: a credential. Never log it. */
internal fun canonicalUrl(code: String): String = "https://$HOST/$code"

public fun recognize(url: ParsedUrl): UrlIdentity? {
    val code = documentCode(url) ?: return null
    return UrlIdentity(
        providerCode = PROVIDER_CODE,
        identity = "iview:$code",
        canonicalUrl = canonicalUrl(code),
    )
}

/** The document code of [text], if it is an iView receipt link. */
internal fun codeOf(text: String): String? = try {
    documentCode(parseSubmittedUrl(text))
} catch (_: InvalidUrl) {
    null
} catch (_: IllegalArgumentException) {
    // urlsplit's malformed bracketed host.
    null
}
