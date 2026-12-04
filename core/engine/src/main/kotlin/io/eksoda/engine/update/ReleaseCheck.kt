package io.eksoda.engine.update

import io.eksoda.engine.BlockedDestination
import io.eksoda.engine.ProviderHttpError
import io.eksoda.engine.ProviderRefused
import io.eksoda.engine.ProviderTimeout
import io.eksoda.engine.ProviderUnreachable
import io.eksoda.engine.ReceiptException
import io.eksoda.engine.fetch.Fetcher
import io.eksoda.engine.fetch.JSON_TYPES
import io.eksoda.engine.url.ParsedUrl
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The update check: the one request to a host that is neither a receipt provider nor a
// household phone. It is made only when the user taps the version in Settings, goes through
// the same SafeFetcher (https only, public addresses, no redirects, size and time limits), and
// sends nothing about the user or their data.

/** GitHub's API, asked for the latest release of the app. */
public const val RELEASE_API_HOST: String = "api.github.com"

private val RELEASE_API_URL = ParsedUrl(
    scheme = "https",
    host = RELEASE_API_HOST,
    port = null,
    path = "/repos/tsaklidis/MyEksoda/releases/latest",
    query = "",
)

/** Links offered to the user come from this repository only; anything else is never opened. */
private const val REPOSITORY_URL = "https://github.com/tsaklidis/MyEksoda/"

/** The latest release's page: the link when the answer names no usable one. */
public const val RELEASES_PAGE_URL: String = "${REPOSITORY_URL}releases/latest"

/**
 * A release version: dot-separated numbers, compared number by number (a missing number is 0,
 * so 0.4 equals 0.4.0). A tag's prefix is dropped (`v0.3.19`, the older `v.0.3.5`,
 * `release-0.4.0`), and so is a pre-release or build suffix (`-rc1`, `+5`).
 */
public class ReleaseVersion private constructor(
    private val numbers: List<Long>,
    private val text: String,
) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int {
        for (index in 0 until maxOf(numbers.size, other.numbers.size)) {
            val mine = numbers.getOrElse(index) { 0L }
            val theirs = other.numbers.getOrElse(index) { 0L }
            if (mine != theirs) return mine.compareTo(theirs)
        }
        return 0
    }

    override fun equals(other: Any?): Boolean = other is ReleaseVersion && compareTo(other) == 0

    override fun hashCode(): Int = numbers.dropLastWhile { it == 0L }.hashCode()

    /** The version as written, without the tag's prefix ("0.3.19", "0.4.0-rc1"). */
    override fun toString(): String = text

    public companion object {
        private val PATTERN = Regex("""^\D*?(\d+(?:\.\d+)*)([-+][0-9A-Za-z.+-]*)?$""")

        /** The version in [text], or null when it is not one (empty, no numbers, junk after). */
        public fun parse(text: String): ReleaseVersion? {
            val trimmed = text.trim()
            val version = PATTERN.matchEntire(trimmed)?.groups?.get(1) ?: return null
            val numbers = version.value.split('.').map { it.toLongOrNull() ?: return null }
            return ReleaseVersion(numbers, trimmed.substring(version.range.first))
        }
    }
}

/** What an update check found. */
public sealed interface ReleaseCheck {
    /** The installed version is the latest release (or newer: a build not yet released). */
    public data object UpToDate : ReleaseCheck

    /**
     * A newer release. [url] is its APK when [isApk], else its release page (the release has
     * no APK, or this build is not the one the APK updates).
     */
    public data class Available(val version: String, val url: String, val isApk: Boolean) :
        ReleaseCheck

    public data class Failed(val reason: ReleaseCheckFailure) : ReleaseCheck
}

/** Why an update check failed, so the user is told what helps. */
public enum class ReleaseCheckFailure {
    /** GitHub could not be reached: no connection, a timeout, a network that blocks it. */
    OFFLINE,

    /**
     * GitHub answered but would not tell now: its limit on unauthenticated checks (HTTP 403 or
     * 429, shared by every phone behind the same address) or a server error. Later works.
     */
    BUSY,

    /**
     * An answer this version cannot read (no release, another format, a redirect), or an
     * installed version that is not a release version: there is nothing to compare.
     */
    UNREADABLE,
}

/** Compares the installed version with the latest release on GitHub. */
public class ReleaseChecker(private val fetcher: Fetcher) {
    /**
     * Asks for the latest release and compares it with [installedVersion]. [offerApk] is false
     * in a build the release APK does not update (a debug build has another application id and
     * signature: the APK would install beside it, as another app with no data); such a build
     * is sent to the release page instead. Never throws, except to cancel.
     */
    public suspend fun check(installedVersion: String, offerApk: Boolean): ReleaseCheck {
        val installed = ReleaseVersion.parse(installedVersion)
            ?: return ReleaseCheck.Failed(ReleaseCheckFailure.UNREADABLE)
        val body = try {
            fetcher.get(
                url = RELEASE_API_URL,
                allowedHosts = setOf(RELEASE_API_HOST),
                contentTypes = JSON_TYPES,
            ).text()
        } catch (exception: ReceiptException) {
            return ReleaseCheck.Failed(failureOf(exception))
        }
        return readRelease(body, installed, offerApk)
    }
}

/** The fetch errors as the user can act on them. */
internal fun failureOf(exception: ReceiptException): ReleaseCheckFailure = when (exception) {
    is ProviderUnreachable, is ProviderTimeout, is BlockedDestination ->
        ReleaseCheckFailure.OFFLINE

    is ProviderRefused, is ProviderHttpError -> ReleaseCheckFailure.BUSY

    else -> ReleaseCheckFailure.UNREADABLE
}

/** Reads GitHub's answer for the latest release (`tag_name`, `html_url`, `assets`). */
internal fun readRelease(
    body: String,
    installed: ReleaseVersion,
    offerApk: Boolean,
): ReleaseCheck {
    val release = try {
        Json.parseToJsonElement(body) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: return ReleaseCheck.Failed(ReleaseCheckFailure.UNREADABLE)
    val latest = release.string("tag_name")?.let(ReleaseVersion::parse)
        ?: return ReleaseCheck.Failed(ReleaseCheckFailure.UNREADABLE)
    if (latest <= installed) return ReleaseCheck.UpToDate
    val page = release.string("html_url")?.takeIf(::isRepositoryLink) ?: RELEASES_PAGE_URL
    val apk = if (offerApk) apkUrl(release) else null
    return ReleaseCheck.Available(latest.toString(), apk ?: page, isApk = apk != null)
}

/** The first `.apk` asset's download link, when it is in this repository. */
private fun apkUrl(release: JsonObject): String? = (release["assets"] as? JsonArray)
    .orEmpty()
    .filterIsInstance<JsonObject>()
    .firstOrNull { it.string("name")?.endsWith(".apk", ignoreCase = true) == true }
    ?.string("browser_download_url")
    ?.takeIf(::isRepositoryLink)

private fun isRepositoryLink(url: String): Boolean =
    url.startsWith(REPOSITORY_URL) && url.none { it.isWhitespace() }

private fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
