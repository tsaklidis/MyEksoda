package io.eksoda.engine.providers.primer

import io.eksoda.engine.fetch.FetchedDocument
import io.eksoda.engine.fetch.Fetcher
import io.eksoda.engine.providers.Provider
import io.eksoda.engine.providers.SanitizeError
import io.eksoda.engine.providers.SanitizeResult
import io.eksoda.engine.providers.Secrets
import io.eksoda.engine.providers.UrlIdentity
import io.eksoda.engine.providers.fakeLike
import io.eksoda.engine.providers.redactMydataQr
import io.eksoda.engine.providers.verify
import io.eksoda.engine.url.parseSubmittedUrl
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Removes personal data from a saved Primer API answer, and fetches the answer.
//
// The UID is the receipt link's credential, so it is zeroed wherever it occurs (the view, the
// submitted document, its download link, a not-found message); so is the authentication code.
// The issuer's representative and contact details (a sole trader's are a person's), the buyer
// and the delivery address, the notes (an order number), the issuing device and user are faked;
// the myDATA QR token is redacted. The issuer's business details, the MARK and the amounts stay.

private val HEX_DIGIT = Regex("[0-9A-Fa-f]")

private fun zeroHex(value: String): String = HEX_DIGIT.replace(value, "0")

private fun fake(value: String): String = fakeLike(value)

/**
 * A place in the answer that holds personal data: its path ("*": every array item). A path to an
 * object or array fakes every value under it.
 */
private class Spot(
    val path: List<String>,
    val category: String,
    val fake: (String) -> String,
    /** Whether the value is the issuer's business identity, which stays. */
    val isBusiness: Boolean = false,
)

private val SPOTS: List<Spot> = buildList {
    for (root in listOf("data", "originalJson")) {
        add(Spot(listOf(root, "uid"), "uid", ::zeroHex))
        add(Spot(listOf(root, "authCode"), "authentication_code", ::zeroHex))
    }
    add(Spot(listOf("originalJson", "deviceId"), "device", ::fake))
    add(Spot(listOf("originalJson", "username"), "device", ::fake))
    // The buyer: a name, and for an invoice a VAT number and an address.
    add(Spot(listOf("data", "counterpart"), "buyer", ::fake))
    add(Spot(listOf("originalJson", "invoice", "*", "counterpart"), "buyer", ::fake))
    add(Spot(listOf("data", "invoiceHeader", "notes"), "notes", ::fake))
    for (key in listOf(
        "representativeName",
        "representativeSurname",
        "representativeVatNumber",
        "companyEmail",
        "companyPhoneNumber",
        "companyMobilePhoneNumber",
    )) {
        add(Spot(listOf("data", "issuer", key), "issuer_contact", ::fake, isBusiness = true))
    }
    for (key in listOf("customerName", "address", "email", "notes")) {
        add(Spot(listOf("originalJson", "invoice", "*", "extra", key), "buyer", ::fake))
    }
}

/** Group 1: the UID in a Primer link (the download link) or a not-found message. */
private val UID_IN_TEXT =
    Regex("""(?:primer\.gr/(?:mydatasearch/)?|ID:\s*)([0-9A-Fa-f]{40})""")

private val PRETTY = Json { prettyPrint = true }

public fun sanitizeJson(rawJson: String): SanitizeResult {
    val answer = try {
        Json.parseToJsonElement(rawJson)
    } catch (exception: SerializationException) {
        throw SanitizeError("the answer is not JSON").apply { initCause(exception) }
    }
    val secrets = Secrets()
    // A sole trader's representative is the business: its name and VAT number stay.
    val issuer = ((answer as? JsonObject)?.get("data") as? JsonObject)?.get("issuer") as? JsonObject
    val business = listOf("vatNumber", "companyName")
        .mapNotNull { (issuer?.get(it) as? JsonPrimitive)?.content }
    val sanitized = SPOTS.fold(answer) { element, spot ->
        element.fake(spot.path, spot, secrets) { value ->
            spot.isBusiness &&
                business.any { value in it }
        }
    }
    secrets.replacePattern(UID_IN_TEXT, ::zeroHex, "uid")
    secrets.redactMydataQr()
    val output = secrets.applyPatterns(PRETTY.encodeToString(JsonElement.serializer(), sanitized))
    verify(output, secrets)
    return SanitizeResult(html = "$output\n", replaced = secrets.counts())
}

/**
 * [this] with the value at [path] faked by [spot]; unchanged where the path is absent or the value
 * is one to [keep].
 */
private fun JsonElement.fake(
    path: List<String>,
    spot: Spot,
    secrets: Secrets,
    keep: (String) -> Boolean,
): JsonElement {
    val key = path.firstOrNull()
    val rest = path.drop(1)
    return when {
        key == null -> fakeValue(spot, secrets, keep)

        key == "*" && this is JsonArray -> JsonArray(map { it.fake(rest, spot, secrets, keep) })

        this is JsonObject && key in this -> JsonObject(
            mapValues { (name, value) ->
                if (name == key) value.fake(rest, spot, secrets, keep) else value
            },
        )

        else -> this
    }
}

/**
 * A value faked by [spot], unless it is blank, already fake, or one to [keep]; in an object or
 * array, every value under it.
 */
private fun JsonElement.fakeValue(
    spot: Spot,
    secrets: Secrets,
    keep: (String) -> Boolean,
): JsonElement {
    if (this is JsonObject) {
        return JsonObject(mapValues { (_, value) -> value.fakeValue(spot, secrets, keep) })
    }
    if (this is JsonArray) return JsonArray(map { it.fakeValue(spot, secrets, keep) })
    val value = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
        ?.takeUnless { it.isBlank() || keep(it) }
    val fake = value?.let(spot.fake)
    if (value == null || fake == null || fake == value) return this
    secrets.record(value, spot.category)
    return JsonPrimitive(fake)
}

/**
 * The HTTP status the API may answer an unknown UID with; its JSON answer (status "400", "δεν
 * βρέθηκε") is read by [parseJson] like any other.
 */
private val NOT_FOUND_STATUSES = setOf(400)

/** Asks Primer's API for the receipt: a JSON POST of its UID, to the API host only. */
public suspend fun fetchDocument(identity: UrlIdentity, fetcher: Fetcher): FetchedDocument =
    fetcher.postJson(
        url = parseSubmittedUrl("https://$API_HOST$API_PATH"),
        json = buildJsonObject { put("identifier", checkNotNull(identity.uid)) }.toString(),
        allowedHosts = setOf(API_HOST),
        acceptStatuses = NOT_FOUND_STATUSES,
    )

/** Primer (primer.gr), read from its receipt API (mydata-backend.primer.gr). */
public val PRIMER: Provider = Provider(
    code = PROVIDER_CODE,
    hosts = setOf(HOST, VIEWER_HOST),
    // The answer is JSON, read by parseJson, not a page for layouts.
    layouts = emptyList(),
    recognize = ::recognize,
    parseHtml = ::parseJson,
    sanitize = ::sanitizeJson,
    fetchDocument = ::fetchDocument,
)
