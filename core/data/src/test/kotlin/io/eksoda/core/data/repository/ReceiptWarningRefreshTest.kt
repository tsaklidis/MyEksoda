package io.eksoda.core.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.data.imports.ImportHarness.Companion.KOGIMOU
import io.eksoda.core.data.imports.ImportHarness.Companion.METRO_SAMPLE
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * `receipt.has_warnings` stays the receipt screen's answer: as an import stores it, at the first
 * start under each version of the rules, and for a row that cannot be read at all.
 */
@RunWith(AndroidJUnit4::class)
class ReceiptWarningRefreshTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness
    private lateinit var scope: CoroutineScope
    private lateinit var ids: List<String>
    private val db get() = app.database.openHelper.writableDatabase

    @Before
    fun setUp() = runTest {
        app = ImportHarness(folder.root)
        listOf(MYMARKET, METRO_SAMPLE, KOGIMOU).forEach(app.fetcher::serve)
        ids = listOf(MYMARKET, METRO_SAMPLE, KOGIMOU).map { app.receiptOf(app.import(it)) }
        scope = CoroutineScope(SupervisorJob() + app.dispatcher)
    }

    @After
    fun tearDown() {
        if (::scope.isInitialized) scope.cancel()
        if (::app.isInitialized) app.close()
    }

    /** A refresh with its own preferences: one per phone. */
    private fun refresh(file: String = "warnings") = ReceiptWarningRefresh(
        app.database,
        app.coordinator,
        PreferenceDataStoreFactory.create(scope = scope) {
            folder.root.resolve("$file.preferences_pb")
        },
    )

    private fun flag(id: String): Long =
        app.count("SELECT has_warnings FROM receipt WHERE id = ?", id)

    @Test
    fun `an import stores the flag the rule gives for what it stored`() {
        for (id in ids) {
            val expected = db.query(
                "SELECT source_data, validation_warnings, issued_local_date FROM receipt " +
                    "WHERE id = ?",
                arrayOf(id),
            ).use {
                it.moveToFirst()
                ReceiptWarningFlags.of(it.getString(0), it.getString(1), it.getString(2))
            }
            assertThat(flag(id) == 1L, name = id).isEqualTo(expected)
        }
    }

    @Test
    fun `the first start under a version of the rules works every flag out, once`() = runTest {
        // As after the 7 to 8 migration, which only seeds the flag from the stored warnings.
        db.execSQL("UPDATE receipt SET source_data = '{' WHERE id = ?", arrayOf(ids[0]))
        assertThat(flag(ids[0])).isEqualTo(0L)

        val refresh = refresh()
        refresh.run()
        assertThat(flag(ids[0])).isEqualTo(1L)
        assertThat(flag(ids[1])).isEqualTo(0L)

        // Done for this version: the next start does not read every receipt again.
        db.execSQL("UPDATE receipt SET source_data = '{' WHERE id = ?", arrayOf(ids[1]))
        refresh.run()
        assertThat(flag(ids[1])).isEqualTo(0L)
        // A phone that has not run it yet does.
        refresh(file = "other").run()
        assertThat(flag(ids[1])).isEqualTo(1L)
    }

    @Test
    fun `the start works receipts out a batch at a time, in id order, to the end`() {
        ids.forEach { id ->
            db.execSQL("UPDATE receipt SET validation_warnings = '[' WHERE id = ?", arrayOf(id))
        }
        val sorted = ids.sorted()
        val read = generateSequence("") { after -> ReceiptWarningFlags.refreshBatch(db, after, 2) }
            .drop(1)
            .toList()
        // Two batches of up to two, then none left.
        assertThat(read).isEqualTo(listOf(sorted[1], sorted[2]))
        assertThat(ids.map(::flag)).isEqualTo(listOf(1L, 1L, 1L))
    }

    @Test
    fun `a household zone this phone does not know reads as the default`() {
        assertThat(HouseholdZone.of("Mars/Base")).isEqualTo(HouseholdZone.DEFAULT)
        assertThat(HouseholdZone.of(null)).isEqualTo(HouseholdZone.DEFAULT)
        assertThat(HouseholdZone.of("UTC")).isEqualTo(java.time.ZoneId.of("UTC"))
    }

    @Test
    fun `a receipt that cannot be read does not stop the others`() {
        db.execSQL("UPDATE receipt SET source_data = X'00FF7B' WHERE id = ?", arrayOf(ids[0]))
        db.execSQL("UPDATE receipt SET validation_warnings = '[' WHERE id = ?", arrayOf(ids[1]))

        ReceiptWarningFlags.refreshAll(db)

        assertThat(flag(ids[0])).isEqualTo(1L)
        assertThat(flag(ids[1])).isEqualTo(1L)
        assertThat(flag(ids[2])).isEqualTo(0L)
    }
}
