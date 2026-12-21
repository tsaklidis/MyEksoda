package io.eksoda.engine.providers.s1ecos

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import io.eksoda.engine.TestData
import io.eksoda.engine.providers.REGISTRY
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class CaptureS1ecosPageTest {
    private val directory = TestData.fixtures.resolve("s1ecos")
    private val page = directory.resolve("laidis_exchange_card.html").readText()

    @Test
    fun `synthetic retail exchange card parses and is sanitized`() {
        val link = Json.parseToJsonElement(
            directory.resolve("laidis_exchange_card.meta.json").readText(),
        ).jsonObject.getValue("url").jsonPrimitive.content
        val (provider, identity) = REGISTRY.resolveUrl(link)
        val receipt = provider.parseHtml(page, identity)

        assertThat(receipt.providerCode).isEqualTo(PROVIDER_CODE)
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("12.40")
        assertThat(receipt.lines.single().description).isEqualTo("Sample item")
        assertThat(S1ECOS.sanitize(page).replaced).isEmpty()
    }
}
