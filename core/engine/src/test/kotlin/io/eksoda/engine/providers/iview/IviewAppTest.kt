package io.eksoda.engine.providers.iview

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.NotAPurchase
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.TestData
import io.eksoda.engine.canonical.CanonicalReceipt
import io.eksoda.engine.canonical.IssueTime
import io.eksoda.engine.providers.REGISTRY
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

/** The app page (2026-12-29): the receipt as JSON in the page's data script. */
class IviewAppTest {
    private val directory = TestData.fixtures.resolve("iview")
    private val page = directory.resolve("pharmacy_app_1_line.html").readText()
    private val link = "https://www.iview.gr/" + "0".repeat(20)

    private fun parse(page: String = this.page, link: String = this.link): CanonicalReceipt =
        REGISTRY.resolveUrl(link).let { (provider, identity) -> provider.parseHtml(page, identity) }

    /** The page with its JSON changed by [change] (given the `props` object). */
    private fun edited(change: (JsonObject) -> JsonObject): String {
        val document = Jsoup.parse(page)
        val script = document.selectFirst(APP_DATA)!!
        val data = Json.parseToJsonElement(script.data()) as JsonObject
        val props = change(data["props"] as JsonObject)
        val json = Json.encodeToString(
            JsonElement.serializer(),
            JsonObject(data + ("props" to props)),
        )
        script.empty().appendChild(DataNode(json))
        return document.outerHtml()
    }

    private fun JsonObject.with(key: String, value: JsonElement) = JsonObject(this + (key to value))

    private fun JsonObject.obj(key: String) = this[key] as JsonObject

    private fun summaryWith(key: String, value: String): String = edited { props ->
        props.with("document", props.obj("document").with(key, JsonPrimitive(value)))
    }

    private fun sheetWith(key: String, value: JsonElement): String = edited { props ->
        props.with("sheet", props.obj("sheet").with(key, value))
    }

    @Test
    fun `the app page reads the receipt with its time of day`() {
        val receipt = parse()
        assertThat(receipt.parserVersion).isEqualTo(APP_PARSER_VERSION)
        assertThat(receipt.issuer.vatNumber).isEqualTo("801468905")
        assertThat(receipt.totals.gross).isEqualTo(BigDecimal("20.25"))
        assertThat(receipt.lines.size).isEqualTo(1)
        assertThat(receipt.identity.mark).isEqualTo("400016520413948")
        assertThat(receipt.document.issuedAt.toLocalTime()).isEqualTo(LocalTime.of(21, 10))
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.EXACT)
        assertThat(receipt.document.formattedNumber).isEqualTo("OA-8120")
    }

    @Test
    fun `without a printed time the receipt has its date only`() {
        val receipt = parse(sheetWith("receipt", JsonObject(emptyMap())))
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.DATE_ONLY)
        assertThat(receipt.document.issuedAt.toLocalTime()).isEqualTo(LocalTime.MIDNIGHT)
    }

    @Test
    fun `an app page with no document is not found`() {
        val notFound = directory.resolve("not_found_app.html").readText()
        assertFailure { parse(notFound) }.isInstanceOf<ReceiptNotFound>()
    }

    @Test
    fun `a link with another code is refused`() {
        assertFailure { parse(link = "https://www.iview.gr/" + "1".repeat(20)) }
            .isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `the summary must agree with the document`() {
        for ((key, value) in listOf(
            "issuer_vat" to "999999999",
            "mydata_mark" to "1",
            "mydata_uid" to "0".repeat(40),
            "amount" to "1.00",
            "code" to "1".repeat(20),
        )) {
            assertFailure { parse(summaryWith(key, value)) }.isInstanceOf<InconsistentSource>()
        }
    }

    @Test
    fun `the printed link must be the receipt's`() {
        val otherLink = "https://www.iview.gr/" + "1".repeat(20)
        val other = JsonObject(mapOf("url" to JsonPrimitive(otherLink)))
        assertFailure { parse(sheetWith("verification", other)) }.isInstanceOf<InconsistentSource>()
        assertFailure { parse(sheetWith("verification", JsonObject(emptyMap()))) }
            .isInstanceOf<InconsistentSource>()
    }

    @Test
    fun `a delivery note is refused`() {
        assertFailure { parse(sheetWith("title", JsonPrimitive("Δελτίο Αποστολής"))) }
            .isInstanceOf<NotAPurchase>()
    }

    @Test
    fun `lines with other columns are a format change`() {
        val lines = edited { props ->
            val sheet = props.obj("sheet")
            val table = sheet.obj("lines")
            props.with("sheet", sheet.with("lines", table.with("columns", JsonArray(emptyList()))))
        }
        assertFailure { parse(lines) }.isInstanceOf<FormatChanged>()
        val noColumns = JsonObject(
            mapOf("columns" to JsonArray(emptyList()), "rows" to JsonArray(emptyList())),
        )
        assertFailure { parse(sheetWith("vatAnalysis", noColumns)) }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `data that is not JSON is a format change`() {
        val document = Jsoup.parse(page)
        document.selectFirst(APP_DATA)!!.empty().appendChild(DataNode("{not json"))
        assertFailure { parse(document.outerHtml()) }.isInstanceOf<FormatChanged>()
    }

    @Test
    fun `the sanitizer fakes the buyer, the terms and the codes in the JSON`() {
        val order = JsonPrimitive("Order 4711-0815")
        val raw = edited { props ->
            val document = props.obj("document")
                .with("code", JsonPrimitive("12345678901234567890"))
                .with("customer_name", JsonPrimitive("Ελένη Παπαδοπούλου"))
                .with("mydata_auth_code", JsonPrimitive("ABCDEF0123456789ABCDEF0123456789ABCDEF01"))
            val sheet = props.obj("sheet")
                .with("terms", JsonObject(mapOf("paragraphs" to JsonArray(listOf(order)))))
                .with("customer", JsonObject(mapOf("name" to JsonPrimitive("Ελένη Παπαδοπούλου"))))
            props.with("document", document).with("sheet", sheet)
        }
        val result = IVIEW.sanitize(raw)
        assertThat(result.html).doesNotContain("Παπαδοπούλου")
        assertThat(result.html).doesNotContain("4711-0815")
        assertThat(result.html).doesNotContain("12345678901234567890")
        assertThat(result.html).doesNotContain("ABCDEF0123456789ABCDEF0123456789ABCDEF01")
        // The UID and the issuer stay; the data script is kept for the parser.
        assertThat(result.html).contains("A133A110B2D13CEAF843AF3FAF9D6FB0D3925B26")
        assertThat(result.html).contains("801468905")
        assertThat(IVIEW.sanitize(result.html).replaced).isEmpty()
    }

    @Test
    fun `the sanitizer empties the AADE QR and the stamp`() {
        val qr = "data:image/png;base64,QUFERVFSVG9rZW5JbWFnZURhdGE="
        val raw = edited { props ->
            val sheet = props.obj("sheet")
                .with("aadeQr", JsonObject(mapOf("image" to JsonPrimitive(qr))))
                .with("stamp", JsonPrimitive("data:image/png;base64,U3RhbXBJbWFnZURhdGFIZXJl"))
            props.with("sheet", sheet)
        }
        val result = IVIEW.sanitize(raw)
        assertThat(result.html).doesNotContain("QUFERVFSVG9rZW5JbWFnZURhdGE=")
        assertThat(result.html).doesNotContain("U3RhbXBJbWFnZURhdGFIZXJl")
        assertThat(IVIEW.sanitize(result.html).replaced).isEmpty()
    }
}
