package io.eksoda.engine.providers.aadefhm

import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.text.pyRegex
import io.eksoda.engine.text.pyStrip
import io.eksoda.engine.url.ParsedUrl
import io.eksoda.engine.url.parseQs

// AADE cash-register (ΦΗΜ) receipt check URL recognition.

public const val PROVIDER_CODE: String = "aade_fhm"
public const val HOST: String = "www1.aade.gr"

/** AADE's older name: some receipts' QR codes still link the check there (observed 2026-12-14). */
public const val GSIS_HOST: String = "www1.gsis.gr"
public val HOSTS: Set<String> = setOf(HOST, GSIS_HOST)
public const val PATH: String = "/tameiakes/myweb/q1.php"

/**
 * SIG = register id (3 letters + 8 digits) + receipt sequence (8 digits) + signature, date and
 * amount. Only the first two parts are needed: the page repeats the rest.
 */
private val SIG_RE =
    pyRegex("""^(?<register>[A-Z]{3}\d{8})(?<sequence>\d{8})(?<rest>[0-9A-Z]{10,}\.\d{2})$""")

/** A check link; [host] is the link's own: the check is fetched from where the QR code points. */
public data class FhmLink(
    val sig: String,
    val register: String,
    val sequence: String,
    val host: String = HOST,
) {
    val canonicalUrl: String get() = "https://$host$PATH?SIG=$sig"

    /** The same receipt on either host. */
    val sourceKey: String get() = "fhm:$register:$sequence"
}

public fun split(url: ParsedUrl): FhmLink? {
    if (url.host !in HOSTS || url.path != PATH) return null
    val params = parseQs(url.query, keepBlankValues = true)
    val values = params["SIG"]
    if (params.keys != setOf("SIG") || values == null || values.size != 1) return null
    val sig = values[0].pyStrip()
    val match = SIG_RE.matchEntire(sig) ?: return null
    return FhmLink(
        sig = sig,
        register = checkNotNull(match.groups["register"]).value,
        sequence = checkNotNull(match.groups["sequence"]).value,
        host = url.host,
    )
}

public fun recognize(url: ParsedUrl): UrlIdentity? {
    val link = split(url) ?: return null
    return UrlIdentity(
        providerCode = PROVIDER_CODE,
        identity = link.sourceKey,
        canonicalUrl = link.canonicalUrl,
    )
}
