package io.eksoda.engine.providers.aadefhm

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import io.eksoda.engine.NotAPurchase
import io.eksoda.engine.TestData
import io.eksoda.engine.UnsupportedProvider
import io.eksoda.engine.providers.REGISTRY
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class AadeFhmTest {
    private val directory = TestData.fixtures.resolve("aade_fhm")
    private val page = directory.resolve("ab_ilion_2024.html").readText()
    private val link = Json.parseToJsonElement(
        directory.resolve("ab_ilion_2024.meta.json").readText(),
    )
        .jsonObject.getValue("url").jsonPrimitive.content
    private val label = "ΑΠΟΔΕΙΞΗ ΠΑΡΟΧΗΣ ΥΠΗΡΕΣΙΩΝ - ΑΠΟΔΕΙΞΗ ΛΙΑΝΙΚΗΣ ΠΩΛΗΣΗΣ"

    private fun parse(page: String) =
        REGISTRY.resolveUrl(link).let { (provider, identity) -> provider.parseHtml(page, identity) }

    @Test
    fun `a delivery note is refused`() {
        assertThat(parse(page).document.typeLabel).isEqualTo(label)
        val note = page.replace(label, "ΔΕΛΤΙΟ ΑΠΟΣΤΟΛΗΣ")
        assertFailure { parse(note) }.isInstanceOf<NotAPurchase>()
    }

    @Test
    fun `a check link on AADE's older host is read from that host`() {
        val gsis = link.replace("https://$HOST/", "https://$GSIS_HOST/")
        val (provider, identity) =
            REGISTRY.resolveUrl(gsis.replace(GSIS_HOST, "WWW1.GSIS.GR:443"))
        assertThat(provider.code).isEqualTo(PROVIDER_CODE)
        assertThat(identity.canonicalUrl).isEqualTo(gsis)
        // The same receipt on either host.
        assertThat(identity.identity).isEqualTo(REGISTRY.resolveUrl(link).second.identity)
        val receipt = provider.parseHtml(page, identity)
        assertThat(receipt.sourceUrl).isEqualTo(gsis)
        assertThat(receipt.totals.gross).isEqualTo(parse(page).totals.gross)
        // AADE's own hosts only.
        assertFailure { REGISTRY.resolveUrl(link.replace(HOST, "www2.gsis.gr")) }
            .isInstanceOf<UnsupportedProvider>()
    }

    @Test
    fun `a valid cash register signature is split into its stable identity`() {
        val sig = "ABC12345678" + "12345678" + "ABCDEFGHIJ.99"
        val link = split(io.eksoda.engine.url.parseSubmittedUrl("https://$HOST$PATH?SIG=$sig"))
        assertThat(link).isEqualTo(FhmLink(sig, "ABC12345678", "12345678", HOST))
        assertThat(link!!.canonicalUrl).isEqualTo("https://$HOST$PATH?SIG=$sig")
        assertThat(link.sourceKey).isEqualTo("fhm:ABC12345678:12345678")
    }

    @Test
    fun `malformed cash register links are rejected`() {
        val sig = "ABC12345678" + "12345678" + "ABCDEFGHIJ.99"
        val invalid = listOf(
            "https://example.com$PATH?SIG=$sig",
            "https://$HOST/other?SIG=$sig",
            "https://$HOST$PATH",
            "https://$HOST$PATH?OTHER=$sig",
            "https://$HOST$PATH?SIG=",
            "https://$HOST$PATH?SIG=$sig&OTHER=1",
            "https://$HOST$PATH?SIG=$sig&SIG=$sig",
            "https://$HOST$PATH?SIG=${sig.dropLast(1)}X",
            "https://$HOST$PATH?SIG=${sig.dropLast(3)}.A1",
        )
        for (url in invalid) {
            assertThat(split(io.eksoda.engine.url.parseSubmittedUrl(url))).isNull()
        }
    }
}
