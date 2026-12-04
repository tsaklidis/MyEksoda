package io.eksoda.core.data.repository

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.eksoda.core.model.AppUpdate
import io.eksoda.engine.FormatChanged
import io.eksoda.engine.ProviderRefused
import io.eksoda.engine.ProviderUnreachable
import io.eksoda.engine.ReceiptException
import io.eksoda.engine.fetch.FetchedDocument
import io.eksoda.engine.fetch.Fetcher
import io.eksoda.engine.update.ReleaseChecker
import io.eksoda.engine.url.ParsedUrl
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The update check as Settings asks it: the installed version and build, GitHub's answer. */
@RunWith(AndroidJUnit4::class)
class UpdateRepositoryImplTest {
    private val base: Context = ApplicationProvider.getApplicationContext()
    private val github = "https://github.com/tsaklidis/MyEksoda"
    private val apk = "$github/releases/download/v0.3.20/eksoda-0.3.20.apk"
    private val page = "$github/releases/tag/v0.3.20"
    private val latest = """{"tag_name": "v0.3.20", "html_url": "$page",
        "assets": [{"name": "eksoda-0.3.20.apk", "browser_download_url": "$apk"}]}"""

    private class FakeFetcher(var body: String, var error: ReceiptException? = null) : Fetcher {
        var requests = 0

        override suspend fun get(
            url: ParsedUrl,
            allowedHosts: Set<String>,
            acceptStatuses: Set<Int>,
            contentTypes: Set<String>,
        ): FetchedDocument {
            requests++
            error?.let { throw it }
            return FetchedDocument(body.toByteArray())
        }
    }

    private val fetcher = FakeFetcher(latest)

    @Before
    fun installedVersion() {
        shadowOf(base.packageManager).getInternalMutablePackageInfo(base.packageName)
            .versionName = "0.3.19"
    }

    /** The app as [flags] build it, installed as [packageName]. */
    private fun app(flags: Int = 0, packageName: String = base.packageName) =
        object : ContextWrapper(base) {
            override fun getPackageName(): String = packageName

            override fun getApplicationInfo(): ApplicationInfo =
                ApplicationInfo(base.applicationInfo).also { it.flags = flags }
        }

    private fun TestScope.updates(context: Context = app()): UpdateRepositoryImpl {
        val io: CoroutineDispatcher = StandardTestDispatcher(testScheduler)
        return UpdateRepositoryImpl(context, ReleaseChecker(fetcher), io)
    }

    @Test
    fun `a release build is offered the newer release's APK`() = runTest {
        val updates = updates()
        assertThat(updates.check().getOrThrow())
            .isEqualTo(AppUpdate("0.3.20", apk, isApk = true))
    }

    @Test
    fun `a debug build is sent to the release page, not the APK of another app`() = runTest {
        val updates = updates(app(ApplicationInfo.FLAG_DEBUGGABLE))
        assertThat(updates.check().getOrThrow())
            .isEqualTo(AppUpdate("0.3.20", page, isApk = false))
    }

    @Test
    fun `the latest version is no update`() = runTest {
        fetcher.body = latest.replace("v0.3.20", "v0.3.19")
        val updates = updates()
        assertThat(updates.check().getOrThrow()).isNull()
    }

    @Test
    fun `a failed check says why`() = runTest {
        val updates = updates()
        val cases = mapOf(
            ProviderUnreachable() to UpdateCheckError.OFFLINE,
            ProviderRefused("HTTP 403") to UpdateCheckError.BUSY,
            FormatChanged() to UpdateCheckError.UNREADABLE,
        )
        for ((error, expected) in cases) {
            fetcher.error = error
            val failure = updates.check().exceptionOrNull()
            assertThat(failure.updateCheckError()).isEqualTo(expected)
            assertThat((failure as UpdateCheckException).error).isEqualTo(expected)
        }
    }

    @Test
    fun `an unreadable installed version is never compared, and nothing is asked`() = runTest {
        val updates = updates(app(packageName = "io.eksoda.missing"))
        assertThat(updates.check().exceptionOrNull().updateCheckError())
            .isEqualTo(UpdateCheckError.UNREADABLE)
        assertThat(fetcher.requests).isEqualTo(0)
    }

    @Test
    fun `an unexpected failure, or none, counts as unreadable`() {
        assertThat(IllegalStateException("?").updateCheckError())
            .isEqualTo(UpdateCheckError.UNREADABLE)
        assertThat(null.updateCheckError()).isEqualTo(UpdateCheckError.UNREADABLE)
    }
}
