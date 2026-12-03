package io.eksoda.engine.fetch

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import io.eksoda.engine.BlockedDestination
import io.eksoda.engine.UnexpectedContentType
import io.eksoda.engine.url.ParsedUrl
import io.eksoda.engine.url.parseSubmittedUrl
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.Executors

/** A JSON POST (a source read from its API, Primer) under the fetcher's rules: no network. */
class SafeFetcherPostTest {
    private val host = "api.example.gr"
    private val url = parseSubmittedUrl("https://$host/api/search")
    private val requests = mutableListOf<Request>()
    private val io: ExecutorCoroutineDispatcher =
        Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    @AfterEach
    fun closeDispatcher() {
        io.close()
    }

    private fun fetcher(contentType: String) = SafeFetcher(
        limits = FetchLimits(),
        dns = Dns.SYSTEM,
        clock = System::nanoTime,
        ioDispatcher = io,
        interceptor = { chain ->
            requests += chain.request()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", contentType)
                .body("{}".toResponseBody())
                .build()
        },
    )

    @Test
    fun `a JSON body is posted under the same rules`() {
        val api = fetcher("application/json; charset=utf-8")
        val document = runBlocking { api.postJson(url, """{"identifier":"A1"}""", setOf(host)) }
        assertThat(document.text()).isEqualTo("{}")
        val request = requests.single()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.body?.contentType().toString())
            .isEqualTo("application/json; charset=utf-8")
        val body = Buffer().also { checkNotNull(request.body).writeTo(it) }.readUtf8()
        assertThat(body).isEqualTo("""{"identifier":"A1"}""")
        assertThat(request.header("Accept")).isEqualTo("application/json")
        assertThat(request.header("User-Agent")).isEqualTo(USER_AGENT)
        assertThat(request.header("Cookie")).isNull()
    }

    @Test
    fun `only to an allowed host, and the answer must be of a type asked for`() {
        assertFailure {
            runBlocking { fetcher("application/json").postJson(url, "{}", setOf("other.gr")) }
        }.isInstanceOf<BlockedDestination>()
        assertFailure { runBlocking { fetcher("text/html").postJson(url, "{}", setOf(host)) } }
            .isInstanceOf<UnexpectedContentType>()
    }

    @Test
    fun `a fetcher that only serves pages does not post`() {
        val pages = object : Fetcher {
            override suspend fun get(
                url: ParsedUrl,
                allowedHosts: Set<String>,
                acceptStatuses: Set<Int>,
                contentTypes: Set<String>,
            ): FetchedDocument = FetchedDocument(ByteArray(0))
        }
        assertFailure { runBlocking { pages.postJson(url, "{}", setOf(host)) } }
            .isInstanceOf<UnsupportedOperationException>()
    }
}
