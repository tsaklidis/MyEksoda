package io.eksoda.engine.providers.primer

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.hasMessage
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.InconsistentSource
import io.eksoda.engine.NotAPurchase
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.TestData
import io.eksoda.engine.UnsupportedUrlFormat
import io.eksoda.engine.canonical.CanonicalReceipt
import io.eksoda.engine.canonical.IssueTime
import io.eksoda.engine.fetch.FetchedDocument
import io.eksoda.engine.fetch.Fetcher
import io.eksoda.engine.fetch.JSON_TYPES
import io.eksoda.engine.mydata.PaymentMethod
import io.eksoda.engine.providers.REGISTRY
import io.eksoda.engine.providers.SanitizeError
import io.eksoda.engine.url.ParsedUrl
import io.eksoda.engine.validation.validate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Test

class PrimerTest {
    private val directory = TestData.fixtures.resolve("primer")
    private val answer = directory.resolve("pharmaverse_1_line.json").readText()
    private val notFound = directory.resolve("not_found.json").readText()

    private val fakeUid = "0".repeat(40)
    private val link = "https://primer.gr/mydatasearch/$fakeUid"

    private fun parse(answer: String = this.answer, link: String = this.link): CanonicalReceipt =
        REGISTRY.resolveUrl(link).let { (provider, identity) ->
            provider.parseHtml(answer, identity)
        }

    /** The answer with the value at [path] set to [value] (null: removed). */
    private fun edited(vararg path: String, value: JsonElement?): String =
        Json.parseToJsonElement(answer).with(path.toList(), value).toString()

    private fun JsonElement.with(path: List<String>, value: JsonElement?): JsonElement {
        val key = path.first()
        val rest = path.drop(1)
        return when (this) {
            is JsonObject -> JsonObject(
                if (rest.isEmpty()) {
                    if (value == null) this - key else this + (key to value)
                } else {
                    this + (key to getValue(key).with(rest, value))
                },
            )

            is JsonArray -> JsonArray(
                mapIndexed { index, item ->
                    if (index == key.toInt()) {
                        if (rest.isEmpty()) checkNotNull(value) else item.with(rest, value)
                    } else {
                        item
                    }
                },
            )

            else -> error("no $key in a value")
        }
    }

    private fun text(value: String) = JsonPrimitive(value)

    @Test
    fun `both link forms are recognized and canonicalized`() {
        val uid = "AB".repeat(20)
        for (form in listOf(
            "https://primer.gr/mydatasearch/${uid.lowercase()}",
            "https://primer.gr:443/mydatasearch/$uid/",
            "https://mydata.primer.gr/$uid",
        )) {
            val (provider, identity) = REGISTRY.resolveUrl(form)
            assertThat(provider.code).isEqualTo(PROVIDER_CODE)
            assertThat(identity.canonicalUrl).isEqualTo("https://primer.gr/mydatasearch/$uid")
            assertThat(identity.identity).isEqualTo("primer:$uid")
            // The link's id is the myDATA UID.
            assertThat(identity.uid).isEqualTo(uid)
        }
    }

    @Test
    fun `other paths are not receipt links`() {
        for (other in listOf(
            "$link?x=1",
            link.dropLast(1),
            "https://primer.gr/search/$fakeUid",
            "https://mydata.primer.gr/mydatasearch/$fakeUid",
            "https://primer.gr/",
        )) {
            assertFailure { REGISTRY.resolveUrl(other) }.isInstanceOf<UnsupportedUrlFormat>()
        }
    }

    @Test
    fun `the receipt is asked for with a JSON POST of its UID to the API host`() {
        var request: Triple<ParsedUrl, String, Set<String>>? = null
        val fetcher = object : Fetcher {
            override suspend fun get(
                url: ParsedUrl,
                allowedHosts: Set<String>,
                acceptStatuses: Set<Int>,
                contentTypes: Set<String>,
            ): FetchedDocument = error("a GET")

            override suspend fun postJson(
                url: ParsedUrl,
                json: String,
                allowedHosts: Set<String>,
                acceptStatuses: Set<Int>,
                contentTypes: Set<String>,
            ): FetchedDocument {
                assertThat(contentTypes).isEqualTo(JSON_TYPES)
                // An unknown UID may answer HTTP 400: its JSON answer is read, not refused.
                assertThat(acceptStatuses).isEqualTo(setOf(400))
                request = Triple(url, json, allowedHosts)
                return FetchedDocument(answer.toByteArray())
            }
        }
        val (provider, identity) = REGISTRY.resolveUrl(link)
        val receipt = runBlocking { provider.parse(provider.fetch(identity, fetcher), identity) }
        assertThat(receipt.totals.gross.toPlainString()).isEqualTo("32.4")
        val (url, json, hosts) = checkNotNull(request)
        assertThat(
            url.geturl(),
        ).isEqualTo("https://mydata-backend.primer.gr/api/public/mydatasearch")
        assertThat(json).isEqualTo("""{"identifier":"$fakeUid"}""")
        assertThat(hosts).isEqualTo(setOf("mydata-backend.primer.gr"))
    }

    @Test
    fun `the answer reads the receipt`() {
        val receipt = parse()
        assertThat(receipt.providerCode).isEqualTo(PROVIDER_CODE)
        assertThat(receipt.parserVersion).isEqualTo(PARSER_VERSION)
        assertThat(receipt.identity.uid).isEqualTo(fakeUid)
        assertThat(receipt.identity.mark).isEqualTo("400014587006392")
        assertThat(receipt.lines.single().gross.toPlainString()).isEqualTo("32.40")
        assertThat(receipt.payments.single().method).isEqualTo(PaymentMethod.BANK)
        assertThat(receipt.coverage.crossChecked).isTrue()
        assertThat(validate(receipt)).isEmpty()
    }

    @Test
    fun `an answer for another UID is refused`() {
        assertFailure { parse(link = "https://primer.gr/mydatasearch/${"1".repeat(40)}") }
            .isInstanceOf<InconsistentSource>()
            .hasMessage("inconsistent_source: the answer is for another document than the link")
    }

    @Test
    fun `the view must agree with the submitted document`() {
        for (changed in listOf(
            edited("originalJson", "mark", value = text("400014587006393")),
            edited("originalJson", "uid", value = text("1".repeat(40))),
            edited("originalJson", "invoice", "0", "invoiceHeader", "aa", value = text("10365")),
            edited(
                "originalJson",
                "invoice",
                "0",
                "invoiceSummary",
                "totalGrossValue",
                value = text("32.5"),
            ),
        )) {
            assertFailure { parse(changed) }.isInstanceOf<InconsistentSource>()
        }
        // Without the submitted document, the view alone is read.
        assertThat(parse(edited("originalJson", value = null)).coverage.crossChecked).isFalse()
    }

    @Test
    fun `a delivery note is refused`() {
        assertFailure { parse(edited("data", "invoiceHeader", "invoiceType", value = text("9.3"))) }
            .isInstanceOf<NotAPurchase>()
    }

    @Test
    fun `Primer's answer for an unknown UID is not found`() {
        assertFailure { parse(notFound) }.isInstanceOf<ReceiptNotFound>()
        assertFailure { parse("""{"status":"500","message":"Server error"}""") }
            .isInstanceOf<FormatChanged>()
            .hasMessage("provider_format_changed: Primer answered status 500")
    }

    @Test
    fun `optional values may be missing or other`() {
        val receipt = parse(
            Json.parseToJsonElement(answer)
                .with(listOf("data", "invoiceHeader", "time"), null)
                .with(listOf("data", "invoiceHeader", "series"), text("A"))
                .with(listOf("data", "issuer", "country"), null)
                .with(listOf("data", "issuer", "companyAddress"), null)
                .with(listOf("data", "issuer", "companyCity"), null)
                .with(listOf("data", "issuer", "companyTk"), null)
                .with(listOf("data", "invoiceDetails", "0", "vatCategory"), text("99"))
                .with(listOf("data", "invoiceDetails", "0", "lineNumber"), null)
                .with(listOf("data", "invoiceDetails", "0", "feesAmount"), text("1.00"))
                .with(listOf("data", "invoiceDetails", "0", "withheldAmount"), text("0.50"))
                .with(listOf("data", "invoiceDetails", "0", "discountOption"), JsonPrimitive(true))
                .toString(),
        )
        assertThat(receipt.coverage.issueTime).isEqualTo(IssueTime.DATE_ONLY)
        assertThat(receipt.document.issuedAt.toString()).isEqualTo("2026-07-26T00:00+03:00")
        assertThat(receipt.document.formattedNumber).isEqualTo("A-10364")
        assertThat(receipt.issuer.countryCode).isEqualTo("GR")
        assertThat(receipt.branch).isNull()
        val line = receipt.lines.single()
        assertThat(line.lineNumber).isEqualTo(1)
        assertThat(line.vatRate).isNull()
        assertThat(line.gross.toPlainString()).isEqualTo("32.90")
        assertThat(receipt.unknownFields).isEqualTo(mapOf("line 1.discountOption" to "true"))
    }

    @Test
    fun `an answer whose parts cannot be read is a format change`() {
        val cases = mapOf(
            "the answer is not JSON" to """{"status": "200",""",
            "the answer is not a JSON object" to "[]",
            "missing required field receipt" to edited("data", value = null),
            "missing required field UID" to edited("data", "uid", value = text("")),
            "missing required field document type" to
                edited("data", "invoiceHeader", "invoiceType", value = null),
            "'26/13/2026' is not a valid dmy date" to
                edited("data", "invoiceHeader", "issueDate", value = text("26/13/2026")),
            "missing currency" to edited("data", "invoiceHeader", "currency", value = text("")),
            "no lines" to edited("data", "invoiceDetails", value = JsonArray(emptyList())),
            "line 1" to edited("data", "invoiceDetails", "0", value = text("x")),
            "payment 1" to edited("data", "paymentMethods", "0", value = text("x")),
            "line 1 net is not a number" to
                edited("data", "invoiceDetails", "0", "netValue", value = text("26,13")),
            "name is not a value" to
                edited("data", "invoiceDetails", "0", "name", value = JsonObject(emptyMap())),
            "missing required field issuer VAT" to
                edited("data", "issuer", "vatNumber", value = null),
            "the submitted document" to edited("originalJson", value = text("x")),
            "the submitted document is not one invoice" to
                edited("originalJson", "invoice", value = JsonArray(emptyList())),
        )
        for ((message, broken) in cases) {
            assertFailure { parse(broken) }
                .isInstanceOf<FormatChanged>()
                .hasMessage("provider_format_changed: $message")
        }
    }

    @Test
    fun `sanitizing replaces the UID, the buyer, the owner and the device`() {
        val uid = "C8".repeat(20)
        val raw = Json.parseToJsonElement(answer)
            .with(listOf("data", "uid"), text(uid))
            .with(listOf("originalJson", "uid"), text(uid))
            .with(
                listOf("originalJson", "invoice", "0", "downloadingInvoiceUrl"),
                text("https://mydata.primer.gr/$uid"),
            )
            .with(listOf("data", "authCode"), text("AB12".repeat(10)))
            .with(listOf("originalJson", "deviceId"), text("device-1234"))
            .with(
                listOf("originalJson", "invoice", "0", "extra", "customerName"),
                text("Γιάννης Παπαδόπουλος"),
            )
            .with(listOf("data", "issuer", "representativeSurname"), text("Παπαγεωργίου"))
            .with(listOf("data", "invoiceHeader", "notes"), text("Παραγγελία 987654"))
            .toString()
        val secrets =
            listOf(uid, "AB12AB12", "device-1234", "Παπαδόπουλος", "Παπαγεωργίου", "987654")
        for (value in secrets) assertThat(raw, name = value).contains(value)

        val result = PRIMER.sanitize(raw)
        for (value in secrets) assertThat(result.html, name = value).doesNotContain(value)
        assertThat(result.replaced).isEqualTo(
            mapOf(
                "uid" to 1,
                "authentication_code" to 1,
                "device" to 1,
                "buyer" to 1,
                "notes" to 1,
                "issuer_contact" to 1,
            ),
        )
        assertThat(parse(result.html).totals.gross.toPlainString()).isEqualTo("32.4")
    }

    @Test
    fun `sanitizing replaces every value of the buyer, in the view and the submitted document`() {
        val buyer = JsonObject(
            mapOf(
                "vatNumber" to text("123456789"),
                "address" to JsonObject(
                    mapOf("street" to text("Ερμού"), "postalCode" to text("10563")),
                ),
            ),
        )
        val raw = Json.parseToJsonElement(answer)
            .with(listOf("data", "counterpart", "vatNumber"), text("123456789"))
            .with(listOf("originalJson", "invoice", "0", "counterpart"), buyer)
            .toString()
        val secrets = listOf("123456789", "Ερμού", "10563")
        for (value in secrets) assertThat(raw, name = value).contains(value)

        val result = PRIMER.sanitize(raw)
        for (value in secrets) assertThat(result.html, name = value).doesNotContain(value)
        assertThat(result.replaced).isEqualTo(mapOf("buyer" to 3))
        assertThat(parse(result.html).totals.gross.toPlainString()).isEqualTo("32.4")
    }

    @Test
    fun `a sole trader's representative is the business and stays`() {
        val raw = Json.parseToJsonElement(answer)
            .with(listOf("data", "issuer", "companyName"), text("ΠΑΠΑΔΟΠΟΥΛΟΣ ΓΙΑΝΝΗΣ"))
            .with(listOf("data", "issuer", "representativeSurname"), text("ΠΑΠΑΔΟΠΟΥΛΟΣ"))
            .with(listOf("data", "issuer", "representativeVatNumber"), text("803260708"))
            .toString()
        val result = PRIMER.sanitize(raw)
        assertThat(result.html).contains("\"representativeSurname\": \"ΠΑΠΑΔΟΠΟΥΛΟΣ\"")
        assertThat(result.html).contains("\"representativeVatNumber\": \"803260708\"")
        assertThat(result.replaced).isEmpty()
    }

    @Test
    fun `an answer that is not JSON cannot be sanitized`() {
        assertFailure { PRIMER.sanitize("""{"status": "200",""") }.isInstanceOf<SanitizeError>()
    }
}
