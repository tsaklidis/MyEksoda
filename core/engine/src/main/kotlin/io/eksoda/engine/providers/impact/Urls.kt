package io.eksoda.engine.providers.impact

import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.url.ParsedUrl

// Impact receipt URL recognition: both of the platform's link forms (Links.kt).

public const val PROVIDER_CODE: String = "impact"
public const val HOST: String = "einvoice.impact.gr"

/** VAT prefixes (EU VIES style) → ISO country codes. */
public val COUNTRY_BY_PREFIX: Map<String, String> = mapOf("EL" to "GR")

public fun recognize(url: ParsedUrl): UrlIdentity? =
    splitLink(url, HOST)?.let { linkIdentity(it, PROVIDER_CODE) }

/** Whether [printed], the link in the page's tax view, is the receipt of [submitted]. */
internal fun printsLink(printed: String, submitted: UrlIdentity): Boolean =
    printsPlatformLink(printed, submitted, HOST)
