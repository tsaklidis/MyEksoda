package io.eksoda.core.data.imports

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.util.ReflectionHelpers

/**
 * Which runs are expedited. Below Android 12 an expedited run is a WorkManager foreground
 * service whose notification can outlive the import (MIUI on Android 11), so none is.
 */
@RunWith(AndroidJUnit4::class)
class ImportSchedulerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness

    @Before
    fun setUp() {
        // The phone of the report: Android 11.
        app = ImportHarness(folder.root, Build.VERSION_CODES.R)
        app.fetcher.serve(MYMARKET)
    }

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::app.isInitialized) app.close()
    }

    /** The scheduler the app injects, made while the phone runs [sdkInt]. */
    private fun injectedOn(sdkInt: Int): ImportScheduler {
        val phone = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdkInt)
        return try {
            ImportScheduler(app.workManager)
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", phone)
        }
    }

    @Test
    fun `below Android 12 a scanned link's import starts at once, not expedited`() = runTest {
        val jobId = app.queue(MYMARKET)
        val run = app.queuedRun(jobId)
        assertThat(run.expedited).isFalse()
        assertThat(run.delayMillis).isEqualTo(0)
    }

    @Test
    fun `below Android 12 a run the user asked for starts at once, not expedited`() {
        val scheduler = ImportScheduler(app.workManager, Build.VERSION_CODES.R)
        scheduler.enqueue("scanned", userInitiated = true)
        scheduler.runNow("tried-now")
        listOf("scanned", "tried-now").map(app::queuedRun).forEach {
            assertThat(it.expedited).isFalse()
            assertThat(it.delayMillis).isEqualTo(0)
        }
    }

    @Test
    fun `from Android 12 a run the user asked for is expedited`() {
        val scheduler = ImportScheduler(app.workManager, Build.VERSION_CODES.S)
        scheduler.enqueue("scanned", userInitiated = true)
        scheduler.runNow("tried-now")
        listOf("scanned", "tried-now").map(app::queuedRun).forEach {
            assertThat(it.expedited).isTrue()
            assertThat(it.delayMillis).isEqualTo(0)
        }
    }

    @Test
    fun `a run the user did not ask for, or a retry, is never expedited`() {
        val scheduler = ImportScheduler(app.workManager, Build.VERSION_CODES.S)
        scheduler.enqueue("at-startup")
        scheduler.enqueueRetry("retry", delayMillis = 60_000)
        assertThat(app.queuedRun("at-startup").expedited).isFalse()
        assertThat(app.queuedRun("retry").expedited).isFalse()
        assertThat(app.queuedRun("retry").delayMillis).isEqualTo(60_000)
    }

    @Test
    fun `the injected scheduler reads the phone's Android version`() {
        injectedOn(Build.VERSION_CODES.R).enqueue("on-android-11", userInitiated = true)
        injectedOn(Build.VERSION_CODES.S).enqueue("on-android-12", userInitiated = true)
        assertThat(app.queuedRun("on-android-11").expedited).isFalse()
        assertThat(app.queuedRun("on-android-12").expedited).isTrue()
    }
}
