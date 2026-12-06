package io.eksoda.core.data.imports

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Which runs are expedited. Below Android 12 an expedited run is a WorkManager foreground
 * service whose notification can outlive the import (MIUI on Android 11), so none is.
 */
@RunWith(AndroidJUnit4::class)
class ImportSchedulerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
    }

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    private class Run(val expedited: Boolean, val delayMillis: Long)

    /** The one queued run of [jobId], as WorkManager stored it. */
    @SuppressLint("RestrictedApi") // WorkInfo does not tell whether a run is expedited.
    private fun run(jobId: String): Run {
        val id = workManager.getWorkInfosForUniqueWork("import-$jobId").get().single().id
        val spec = checkNotNull(
            (workManager as WorkManagerImpl).workDatabase.workSpecDao().getWorkSpec(id.toString()),
        )
        return Run(spec.expedited, spec.initialDelay)
    }

    @Test
    fun `below Android 12 a run the user asked for starts at once, not expedited`() {
        val scheduler = ImportScheduler(workManager, Build.VERSION_CODES.R)
        scheduler.enqueue("scanned", userInitiated = true)
        scheduler.runNow("tried-now")
        listOf("scanned", "tried-now").map(::run).forEach {
            assertThat(it.expedited).isFalse()
            assertThat(it.delayMillis).isEqualTo(0)
        }
    }

    @Test
    fun `from Android 12 a run the user asked for is expedited`() {
        val scheduler = ImportScheduler(workManager, Build.VERSION_CODES.S)
        scheduler.enqueue("scanned", userInitiated = true)
        scheduler.runNow("tried-now")
        listOf("scanned", "tried-now").map(::run).forEach {
            assertThat(it.expedited).isTrue()
            assertThat(it.delayMillis).isEqualTo(0)
        }
    }

    @Test
    fun `a run the user did not ask for, or a retry, is never expedited`() {
        val scheduler = ImportScheduler(workManager, Build.VERSION_CODES.S)
        scheduler.enqueue("at-startup")
        scheduler.enqueueRetry("retry", delayMillis = 60_000)
        assertThat(run("at-startup").expedited).isFalse()
        assertThat(run("retry").expedited).isFalse()
        assertThat(run("retry").delayMillis).isEqualTo(60_000)
    }

    @Test
    fun `the app's scheduler follows the phone's Android version`() {
        ImportScheduler(workManager).enqueue("scanned", userInitiated = true)
        assertThat(run("scanned").expedited)
            .isEqualTo(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
    }
}
