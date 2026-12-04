package io.eksoda.engine.update

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNull
import io.eksoda.engine.BlockedDestination
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.ProviderHttpError
import io.eksoda.engine.ProviderRefused
import io.eksoda.engine.ProviderTimeout
import io.eksoda.engine.ProviderUnreachable
import io.eksoda.engine.ReceiptException
import io.eksoda.engine.ReceiptNotFound
import io.eksoda.engine.ResponseTooLarge
import io.eksoda.engine.UnexpectedContentType
import io.eksoda.engine.fetch.FetchLimits
import io.eksoda.engine.fetch.FetchedDocument
import io.eksoda.engine.fetch.Fetcher
import io.eksoda.engine.fetch.JSON_TYPES
import io.eksoda.engine.fetch.SafeFetcher
import io.eksoda.engine.update.ReleaseCheckFailure.BUSY
import io.eksoda.engine.update.ReleaseCheckFailure.OFFLINE
import io.eksoda.engine.update.ReleaseCheckFailure.UNREADABLE
import io.eksoda.engine.url.ParsedUrl
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import java.util.concurrent.Executors

/** The update check: GitHub's answers made up here, no network. */
class ReleaseCheckTest {
    private val repository = "https://github.com/tsaklidis/MyEksoda"
    private val apk = "$repository/releases/download/v0.3.20/eksoda-0.3.20.apk"
    private val page = "$repository/releases/tag/v0.3.20"

    private fun release(
        tag: String = "v0.3.20",
        htmlUrl: String? = page,
        assets: String = """[{"name": "eksoda-0.3.20.apk", "browser_download_url": "$apk"}]""",
    ): String = buildString {
        append("""{"tag_name": "$tag", "assets": $assets""")
        if (htmlUrl != null) append(""", "html_url": "$htmlUrl"""")
        append("}")
    }

    /** Answers every request with [body] (or throws [error]) and records what was asked. */
    private class FakeFetcher(
        private val body: String = "",
        private val charset: String = "utf-8",
        private val error: ReceiptException? = null,
    ) : Fetcher {
        val requests = mutableListOf<Triple<String, Set<String>, Set<String>>>()

        override suspend fun get(
            url: ParsedUrl,
            allowedHosts: Set<String>,
            acceptStatuses: Set<Int>,
            contentTypes: Set<String>,
        ): FetchedDocument {
            requests += Triple(url.geturl(), allowedHosts, contentTypes)
            error?.let { throw it }
            return FetchedDocument(body.toByteArray(), charset = charset)
        }
    }

    private fun check(
        body: String = release(),
        installed: String = "0.3.19",
        offerApk: Boolean = true,
    ): ReleaseCheck = runBlocking {
        ReleaseChecker(FakeFetcher(body)).check(installed, offerApk)
    }

    private fun version(text: String) = ReleaseVersion.parse(text)!!

    // --- Versions -------------------------------------------------------------------------------

    @Test
    fun `a tag's prefix and suffix are dropped, junk is no version`() {
        assertThat(version("0.3.19").toString()).isEqualTo("0.3.19")
        assertThat(version("v0.3.19").toString()).isEqualTo("0.3.19")
        // The older tags are named v.X.Y.Z (publish_release.sh).
        assertThat(version("v.0.3.5").toString()).isEqualTo("0.3.5")
        assertThat(version("release-0.4.0").toString()).isEqualTo("0.4.0")
        assertThat(version(" v0.4.0-rc1 ").toString()).isEqualTo("0.4.0-rc1")
        assertThat(version("1.0+5").toString()).isEqualTo("1.0+5")
        for (junk in listOf("", "v", "latest", "0.3.", "0.3.19 beta", "1.2.3abc")) {
            assertThat(ReleaseVersion.parse(junk), junk).isNull()
        }
        // A number too large to compare is no version either.
        assertThat(ReleaseVersion.parse("1.99999999999999999999")).isNull()
    }

    @Test
    fun `versions compare number by number, a missing number counting as 0`() {
        assertThat(version("0.3.20")).isGreaterThan(version("0.3.19"))
        assertThat(version("0.10.0")).isGreaterThan(version("0.9.9"))
        assertThat(version("1")).isGreaterThan(version("0.99.99"))
        assertThat(version("v.0.3.5")).isLessThan(version("0.3.19"))
        assertThat(version("0.4")).isEqualTo(version("0.4.0"))
        assertThat(version("0.4.0")).isEqualTo(version("0.4"))
        assertThat(version("0.4.1")).isGreaterThan(version("0.4"))
        assertThat(version("0.4").hashCode()).isEqualTo(version("0.4.0").hashCode())
        // A suffix does not count: a pre-release of the installed version is not newer.
        assertThat(version("0.4.0-rc1").compareTo(version("0.4.0"))).isEqualTo(0)
        assertThat(version("0.4.0")).isNotEqualTo(version("0.4.1"))
        assertThat(version("0.4.0") as Any).isNotEqualTo("0.4.0")
    }

    // --- The check ------------------------------------------------------------------------------

    @Test
    fun `a newer release offers its APK, asked of GitHub's API only`() = runBlocking {
        val fetcher = FakeFetcher(release())
        val result = ReleaseChecker(fetcher).check("0.3.19", offerApk = true)
        assertThat(result).isEqualTo(ReleaseCheck.Available("0.3.20", apk, isApk = true))
        assertThat(fetcher.requests).containsExactly(
            Triple(
                "https://api.github.com/repos/tsaklidis/MyEksoda/releases/latest",
                setOf(RELEASE_API_HOST),
                JSON_TYPES,
            ),
        )
    }

    @Test
    fun `the same or an older release is up to date`() {
        assertThat(check(installed = "0.3.20")).isEqualTo(ReleaseCheck.UpToDate)
        assertThat(check(installed = "0.3.20.0")).isEqualTo(ReleaseCheck.UpToDate)
        assertThat(check(installed = "0.4.0")).isEqualTo(ReleaseCheck.UpToDate)
        assertThat(check(release(tag = "v.0.3.5"))).isEqualTo(ReleaseCheck.UpToDate)
    }

    @Test
    fun `a build the APK does not update is sent to the release page`() {
        assertThat(check(offerApk = false))
            .isEqualTo(ReleaseCheck.Available("0.3.20", page, isApk = false))
    }

    @Test
    fun `without an APK in this repository, the release page is offered`() {
        val none = ReleaseCheck.Available("0.3.20", page, isApk = false)
        assertThat(check(release(assets = "[]"))).isEqualTo(none)
        assertThat(check(release(assets = """{"name": "x.apk"}"""))).isEqualTo(none)
        val notApk = """["x.apk", {"name": "notes.txt"}]"""
        assertThat(check(release(assets = notApk))).isEqualTo(none)
        assertThat(check(release(assets = """[{"name": "x.apk"}]"""))).isEqualTo(none)
        val other = "https://evil.example/x.apk"
        val elsewhere = """[{"name": "x.apk", "browser_download_url": "$other"}]"""
        assertThat(check(release(assets = elsewhere))).isEqualTo(none)
        val spaced = """[{"name": "x.apk", "browser_download_url": "$repository/x y.apk"}]"""
        assertThat(check(release(assets = spaced))).isEqualTo(none)
        val upper = """[{"name": "E.APK", "browser_download_url": "$apk"}]"""
        assertThat(check(release(assets = upper)))
            .isEqualTo(ReleaseCheck.Available("0.3.20", apk, isApk = true))
    }

    @Test
    fun `a release page outside this repository is replaced by the latest release's`() {
        val latest = ReleaseCheck.Available("0.3.20", RELEASES_PAGE_URL, isApk = false)
        assertThat(check(release(assets = "[]", htmlUrl = null))).isEqualTo(latest)
        assertThat(check(release(assets = "[]", htmlUrl = "https://evil.example/")))
            .isEqualTo(latest)
    }

    @Test
    fun `an installed version that is no release version is not compared or sent`() = runBlocking {
        val fetcher = FakeFetcher(release())
        assertThat(ReleaseChecker(fetcher).check("", offerApk = true))
            .isEqualTo(ReleaseCheck.Failed(UNREADABLE))
        assertThat(fetcher.requests).isEmpty()
    }

    @Test
    fun `an answer that is not a release is unreadable`() {
        val unreadable = ReleaseCheck.Failed(UNREADABLE)
        assertThat(check("not json")).isEqualTo(unreadable)
        assertThat(check("[]")).isEqualTo(unreadable)
        assertThat(check("{}")).isEqualTo(unreadable)
        assertThat(check("""{"tag_name": 20}""")).isEqualTo(unreadable)
        assertThat(check("""{"tag_name": {"v": 1}}""")).isEqualTo(unreadable)
        assertThat(check(release(tag = "latest"))).isEqualTo(unreadable)
        val unknownCharset = runBlocking {
            ReleaseChecker(FakeFetcher(release(), charset = "x-unknown")).check("0.3.19", true)
        }
        assertThat(unknownCharset).isEqualTo(unreadable)
    }

    @Test
    fun `fetch errors say whether to check the connection or wait`() {
        val cases = mapOf(
            ProviderUnreachable() to OFFLINE,
            ProviderTimeout() to OFFLINE,
            BlockedDestination() to OFFLINE,
            ProviderRefused("HTTP 403") to BUSY,
            ProviderHttpError("HTTP 429") to BUSY,
            ReceiptNotFound() to UNREADABLE,
            FormatChanged() to UNREADABLE,
            UnexpectedContentType() to UNREADABLE,
            ResponseTooLarge() to UNREADABLE,
        )
        for ((error, reason) in cases) {
            val result = runBlocking {
                ReleaseChecker(FakeFetcher(error = error)).check("0.3.19", offerApk = true)
            }
            assertThat(result, error.code.code).isEqualTo(ReleaseCheck.Failed(reason))
        }
    }

    // --- Through the real fetcher ---------------------------------------------------------------

    private fun throughSafeFetcher(code: Int, body: String = release()): ReleaseCheck =
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { io ->
            val fetcher = SafeFetcher(
                limits = FetchLimits(),
                dns = Dns.SYSTEM,
                clock = System::nanoTime,
                ioDispatcher = io,
                interceptor = { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message("status")
                        .header("Content-Type", "application/json; charset=utf-8")
                        .apply { if (code == 302) header("Location", "https://example.com/") }
                        .body(body.toResponseBody())
                        .build()
                },
            )
            runBlocking { ReleaseChecker(fetcher).check("0.3.19", offerApk = true) }
        }

    @Test
    fun `GitHub's statuses through the fetcher, redirects never followed`() {
        assertThat(throughSafeFetcher(200))
            .isEqualTo(ReleaseCheck.Available("0.3.20", apk, isApk = true))
        // GitHub's limit on unauthenticated requests answers 403 (or 429).
        assertThat(throughSafeFetcher(403)).isEqualTo(ReleaseCheck.Failed(BUSY))
        assertThat(throughSafeFetcher(429)).isEqualTo(ReleaseCheck.Failed(BUSY))
        assertThat(throughSafeFetcher(503)).isEqualTo(ReleaseCheck.Failed(BUSY))
        // No release yet.
        assertThat(throughSafeFetcher(404)).isEqualTo(ReleaseCheck.Failed(UNREADABLE))
        assertThat(throughSafeFetcher(302)).isEqualTo(ReleaseCheck.Failed(UNREADABLE))
    }
}
