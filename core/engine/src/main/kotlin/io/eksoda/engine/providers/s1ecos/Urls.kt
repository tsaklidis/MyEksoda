package io.eksoda.engine.providers.s1ecos

import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.providers.impact.linkIdentity
import io.eksoda.engine.providers.impact.printsPlatformLink
import io.eksoda.engine.providers.impact.splitLink
import io.eksoda.engine.url.ParsedUrl

// s1ecos receipt URL recognition.
//
// einvoice.s1ecos.gr serves Impact's receipt pages under its own host (observed 2026-11-21), with
// the platform's two link forms (impact/Links.kt). Neither 40-hex id is the myDATA UID here.

public const val PROVIDER_CODE: String = "s1ecos"
public const val HOST: String = "einvoice.s1ecos.gr"

public fun recognize(url: ParsedUrl): UrlIdentity? =
    splitLink(url, HOST)?.let { linkIdentity(it, PROVIDER_CODE) }

/** Whether [printed], the link in the page's tax view, is the receipt of [submitted]. */
internal fun printsLink(printed: String, submitted: UrlIdentity): Boolean =
    printsPlatformLink(printed, submitted, HOST)
