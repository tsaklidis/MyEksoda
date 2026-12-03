package io.eksoda.engine.providers.aadefhm

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import io.eksoda.engine.NotAPurchase
import io.eksoda.engine.TestData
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
}
