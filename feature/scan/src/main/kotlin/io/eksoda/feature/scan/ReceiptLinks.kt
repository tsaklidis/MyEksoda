package io.eksoda.feature.scan

import java.net.URI

/**
 * Light checks before a link is submitted. The engine decides whether a link is a receipt;
 * these only keep obvious non-links away from it. Links are never logged.
 */
internal object ReceiptLinks {
    private val LINK = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    /** A scanned QR code is passed on only when it is an https URL. */
    fun isHttpsLink(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.startsWith("https://", ignoreCase = true) && trimmed.none(Char::isWhitespace)
    }

    /**
     * The receipt's code among all the codes in a picture or a page: the first https link,
     * trimmed, so a shop's loyalty or app code printed before it is passed over. With no link,
     * the first code (it is then not a receipt), or null with no code at all.
     */
    fun receiptCode(texts: List<String>): String? =
        texts.firstOrNull(::isHttpsLink)?.trim() ?: texts.firstOrNull()

    /** The first link in shared or pasted text ("Look at this https://…"). */
    fun extract(text: String): String? = LINK.find(text)?.value?.trimEnd('.', ',', ')', '"', '\'')

    /** The host, to name the company's website without showing the link itself. */
    fun host(link: String): String? = runCatching { URI(link).host }.getOrNull()
}
