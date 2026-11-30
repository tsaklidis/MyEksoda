package io.eksoda.core.data.repository

import androidx.paging.testing.asSnapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.eksoda.core.data.backup.BackupArchive
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.database.dao.ReceiptDao
import io.eksoda.core.model.ReceiptFilter
import io.eksoda.engine.persist.storedLocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate

/**
 * A receipt whose stored day cannot be read. Every write path derives the day again from the
 * receipt's time (ReceiptWarningFlags), as the importer does; until one runs (the row was damaged
 * behind the app's back), it lists with the day of its time but is in no range of days: SQL cannot
 * know its day, so it is never counted under a wrong one, and nothing that reads days back
 * (analytics, a backup's manifest) meets it.
 */
@RunWith(AndroidJUnit4::class)
class DamagedDayTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness
    private lateinit var receiptId: String
    private val db get() = app.database.openHelper.writableDatabase

    @Before
    fun setUp() = runTest {
        app = ImportHarness(folder.root)
        app.fetcher.serve(MYMARKET)
        receiptId = app.receiptOf(app.import(MYMARKET))
        // Between 2026-11-01 and the harness's today (2026-11-22) as text, but no day.
        db.execSQL(
            "UPDATE receipt SET issued_local_date = '2026-11-1x' WHERE id = ?",
            arrayOf(receiptId),
        )
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) app.close()
    }

    private fun analytics() = AnalyticsRepositoryImpl(
        app.database,
        app.database.analyticsDao(),
        app.database.categoryDao(),
        app.database.householdDao(),
        HouseholdZone(app.database.householdDao()),
        app.clock,
        app.dispatcher,
    )

    private val november = ReceiptFilter(
        issuedFrom = LocalDate.of(2026, 11, 1),
        issuedTo = LocalDate.of(2026, 11, 30),
    )

    @Test
    fun `it lists, and is in no range of days`() = runTest {
        val listed = app.repository.getReceipts(ReceiptFilter()).asSnapshot().receipts().single()
        assertThat(listed.issuedDate).isEqualTo(LocalDate.of(2026, 11, 21))
        assertThat(checkNotNull(app.repository.getReceipt(receiptId).first()).receipt.hasWarnings)
            .isTrue()
        assertThat(app.repository.getReceipts(november).asSnapshot()).isEqualTo(emptyList())
        val untilToday = ReceiptFilter(issuedTo = LocalDate.of(2026, 11, 22))
        assertThat(app.repository.getReceipts(untilToday).asSnapshot()).isEqualTo(emptyList())
    }

    @Test
    fun `once worked out again it is stored on the day of its time, and counted there`() = runTest {
        val version = app.count("SELECT updated_at FROM receipt")
        ReceiptWarningFlags.refreshAll(db)
        assertThat(app.text("SELECT issued_local_date FROM receipt")).isEqualTo("2026-11-21")
        // A new version of the row, just newer, so the repair wins over the damaged copy on
        // every phone, also one that has not updated yet.
        assertThat(app.count("SELECT updated_at FROM receipt")).isEqualTo(version + 1)
        // Repaired once: working it out again changes nothing.
        ReceiptWarningFlags.refreshAll(db)
        assertThat(app.count("SELECT updated_at FROM receipt")).isEqualTo(version + 1)
        assertThat(app.repository.getReceipts(november).asSnapshot().map { it.id })
            .isEqualTo(listOf(receiptId))
        val days = app.database.analyticsDao().dayTotals("2026-10-01", "2026-11-30", "EUR")
        assertThat(days.map { it.key }).isEqualTo(listOf("2026-11-21"))
        assertThat(app.repository.getRecentReceipts(1).first().receipts().single().hasWarnings)
            .isFalse()
    }

    @Test
    fun `analytics count it on no day, and do not fail`() = runTest {
        val pace = analytics().getMonthPace().getOrThrow()
        assertThat(pace.current.filterNotNull().all { it.compareTo(BigDecimal.ZERO) == 0 })
            .isTrue()
        val days = app.database.analyticsDao().dayTotals("2026-10-01", "2026-11-30", "EUR")
        assertThat(days).isEqualTo(emptyList())
    }

    @Test
    fun `a backup's manifest leaves it out of the date range`() {
        db.beginTransaction()
        val written = try {
            BackupArchive.write(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
        assertThat(written.manifest.firstIssued).isNull()
        assertThat(BackupArchive.inspect(written.bytes).counts["receipt"]).isEqualTo(1)
    }

    @Test
    fun `SQL and the app agree on what a day is`() {
        val samples = listOf(
            "2026-11-21", "2024-02-29", "0001-01-01", "9999-12-31",
            "", "x", "2026-11-1x", "2026-13-01", "2026-11-31", "2025-02-29", "2026-1-05",
            "+2026-11-21", " 2026-11-21", "2026-11-21 ", "2026-11-21T10:00", "21/11/2026",
            "12026-11-21",
        )
        for (day in samples) {
            val rule = ReceiptDao.READABLE_DAY.replace("receipt.issued_local_date", "?")
            val sql = db.query("SELECT $rule", arrayOf(day, day)).use {
                it.moveToFirst()
                it.getInt(0) == 1
            }
            assertThat(sql, name = day).isEqualTo(storedLocalDate(day) != null)
        }
    }
}
