package io.eksoda.engine.providers.primer

import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.url.ParsedUrl
import java.util.Locale
import kotlin.text.RegexOption.IGNORE_CASE

// Primer receipt URL recognition.
//
// The receipt's QR code is primer.gr/mydatasearch/{40-hex}, which redirects to
// mydata.primer.gr/{40-hex}, the viewer (observed 2026-12-03). The 40-hex id is the receipt's
// myDATA UID, and it is all a viewer needs to show the receipt: here the UID is the credential.
// The viewer is a script that asks Primer's API (API_HOST) for the receipt as JSON.

public const val PROVIDER_CODE: String = "primer"
public const val HOST: String = "primer.gr"
internal const val VIEWER_HOST: String = "mydata.primer.gr"

/** Primer's receipt API, asked with a JSON POST of the UID (`{"identifier": "<UID>"}`). */
internal const val API_HOST: String = "mydata-backend.primer.gr"
internal const val API_PATH: String = "/api/public/mydatasearch"

/** Per host, group 1: the UID. */
private val PATHS = mapOf(
    HOST to Regex("""^/mydatasearch/([0-9A-F]{40})/?$""", IGNORE_CASE),
    VIEWER_HOST to Regex("""^/([0-9A-F]{40})/?$""", IGNORE_CASE),
)

/** The UID of a Primer receipt link, uppercase. */
internal fun uidOf(url: ParsedUrl): String? {
    if (url.query.isNotEmpty()) return null
    val match = PATHS[url.host]?.matchEntire(url.path) ?: return null
    return match.groupValues[1].uppercase(Locale.ROOT)
}

public fun recognize(url: ParsedUrl): UrlIdentity? {
    val uid = uidOf(url) ?: return null
    return UrlIdentity(
        providerCode = PROVIDER_CODE,
        identity = "primer:$uid",
        // The receipt link: a credential. Never log it.
        canonicalUrl = "https://$HOST/mydatasearch/$uid",
        uid = uid,
    )
}
