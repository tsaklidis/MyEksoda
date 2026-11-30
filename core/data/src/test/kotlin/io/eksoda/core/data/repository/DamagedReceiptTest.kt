package io.eksoda.core.data.repository

import androidx.paging.testing.asSnapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
import io.eksoda.core.data.imports.ImportHarness.Companion.NOW
import io.eksoda.core.model.DocumentKind
import io.eksoda.core.model.ImportStatus
import io.eksoda.core.model.LineType
import io.eksoda.core.model.MatchStatus
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.model.ReceiptFilter
import io.eksoda.core.model.ReceiptWarning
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
 * A stored receipt whose row was damaged or left incomplete still opens through the repository:
 * its total and lines come from the table's columns, not from the JSON beside them.
 */
@RunWith(AndroidJUnit4::class)
class DamagedReceiptTest {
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
    }

    @After
    fun tearDown() {
        if (::app.isInitialized) app.close()
    }

    private suspend fun detail() = app.repository.getReceipt(receiptId).first()

    private val damage = ReceiptWarning(ReceiptWarning.STORED_DATA_UNREADABLE, null)

    /** Changes the row with SQL, then works its flag out the way every write path does. */
    private fun damage(sql: String) {
        db.execSQL(sql, arrayOf(receiptId))
        ReceiptWarningFlags.refreshAll(db)
    }

    /** The list's mark, the "has warnings" filter, Home's recent list and the detail agree. */
    private suspend fun assertWarnedEverywhere(expected: Boolean) {
        val listed = app.repository.getReceipts(ReceiptFilter()).asSnapshot().receipts().single()
        assertThat(listed.hasWarnings, name = "list mark").isEqualTo(expected)
        val filtered = app.repository.getReceipts(ReceiptFilter(hasWarnings = true)).asSnapshot()
        assertThat(filtered.map { it.id }, name = "filter")
            .isEqualTo(if (expected) listOf(receiptId) else emptyList())
        val recent = app.repository.getRecentReceipts(1).first().receipts().single()
        assertThat(recent.hasWarnings, name = "recent").isEqualTo(expected)
        val detail = checkNotNull(detail())
        assertThat(detail.receipt.hasWarnings, name = "detail mark").isEqualTo(expected)
        assertThat(detail.warnings.isNotEmpty(), name = "detail warnings").isEqualTo(expected)
    }

    @Test
    fun `damaged details without stored warnings are marked everywhere`() = runTest {
        assertWarnedEverywhere(false)
        damage("UPDATE receipt SET source_data = '{not json' WHERE id = ?")
        assertWarnedEverywhere(true)
        assertThat(checkNotNull(detail()).warnings).containsExactly(damage)
        // Damage inside valid JSON too: a payment without its amount.
        damage("UPDATE receipt SET source_data = '{\"payments\":[{}]}' WHERE id = ?")
        assertWarnedEverywhere(true)
    }

    @Test
    fun `garbled stored warnings show the damage notice, with the mark and in the filter`() =
        runTest {
            damage("UPDATE receipt SET validation_warnings = '{' WHERE id = ?")
            assertWarnedEverywhere(true)
            assertThat(checkNotNull(detail()).warnings).containsExactly(damage)
        }

    @Test
    fun `a stored flag that is out of date is set right on the next write`() = runTest {
        damage("UPDATE receipt SET has_warnings = 1 WHERE id = ?")
        assertWarnedEverywhere(false)
        // Changed behind the app's back (no write path ran): the detail still tells the truth.
        db.execSQL("UPDATE receipt SET source_data = '[' WHERE id = ?", arrayOf(receiptId))
        assertThat(checkNotNull(detail()).receipt.hasWarnings).isTrue()
        assertThat(app.repository.getRecentReceipts(1).first().receipts().single().hasWarnings)
            .isFalse()
    }

    @Test
    fun `a day that cannot be read shows the day of the receipt's time, then is stored so`() =
        runTest {
            for (day in listOf("", "2026-13-01", "2026-11-31")) {
                // Damaged behind the app's back: shown with the day of its time, and as damage.
                db.execSQL(
                    "UPDATE receipt SET issued_local_date = '$day' WHERE id = ?",
                    arrayOf(receiptId),
                )
                val listed =
                    app.repository.getReceipts(ReceiptFilter()).asSnapshot().receipts().single()
                assertThat(listed.issuedDate, name = day).isEqualTo(LocalDate.of(2026, 11, 21))
                val detail = checkNotNull(detail())
                assertThat(detail.receipt.issuedDate, name = day)
                    .isEqualTo(LocalDate.of(2026, 11, 21))
                assertThat(detail.warnings, name = day).containsExactly(damage)
                // Worked out again (a start, a restore, a sync): the day is derived from the
                // receipt's time, as the importer does, so nothing is missing any more.
                ReceiptWarningFlags.refreshAll(db)
                assertThat(app.text("SELECT issued_local_date FROM receipt"), name = day)
                    .isEqualTo("2026-11-21")
                assertWarnedEverywhere(false)
            }
        }

    @Test
    fun `codes this version does not know read as unknown, and are not damage`() = runTest {
        damage(
            "UPDATE receipt SET payment_method = 'crypto', document_kind = 'voucher', " +
                "status = 'paused' WHERE id = ?",
        )
        db.execSQL(
            "UPDATE receipt_item SET line_type = 'bundle', match_status = 'maybe' " +
                "WHERE receipt_id = ?",
            arrayOf(receiptId),
        )
        val detail = checkNotNull(detail())
        assertThat(detail.receipt.paymentMethod).isEqualTo(PaymentMethod.UNKNOWN)
        assertThat(detail.receipt.documentKind).isEqualTo(DocumentKind.OTHER)
        assertThat(detail.receipt.cancelled).isFalse()
        assertThat(detail.items.size).isEqualTo(7)
        assertThat(detail.items.all { it.lineType == LineType.OTHER }).isTrue()
        assertThat(detail.items.all { it.matchStatus == MatchStatus.NOT_A_PRODUCT }).isTrue()
        assertWarnedEverywhere(false)
    }

    @Test
    fun `an import job with a status this version does not know is left out of the imports`() =
        runTest {
            val known = app.repository.getImportJobs(null).asSnapshot().single().id
            // More than the first load of jobs a newer version wrote, all newer than the one this
            // version knows: left out before paging, so the known one still shows.
            repeat(UNKNOWN_JOBS) { i ->
                db.execSQL(
                    "INSERT INTO import_job (id, provider_code, url_identity, submitted_url, " +
                        "url_fingerprint, source_host, status, outcome, attempt_count, " +
                        "receipt_id, created_at, updated_at) VALUES (?, 'impact', ?, " +
                        "'https://x.invalid', 'fp', 'x.invalid', 'paused', 'merged', 1, " +
                        "NULL, ?, ?)",
                    arrayOf<Any>("new-$i", "new-$i", NOW + 1 + i, NOW + 1 + i),
                )
            }
            assertThat(app.repository.getImportJobs(null).asSnapshot().map { it.id })
                .containsExactly(known)
            val completed = app.repository.getImportJobs(ImportStatus.COMPLETED).asSnapshot()
            assertThat(completed.map { it.id }).containsExactly(known)
            db.execSQL("UPDATE import_job SET status = 'paused' WHERE id = ?", arrayOf(known))
            assertThat(app.repository.getImportJobs(null).asSnapshot()).isEqualTo(emptyList())
            // The receipt it made is not affected.
            assertThat(checkNotNull(detail()).receipt.id).isEqualTo(receiptId)
        }

    @Test
    fun `a receipt whose stored JSON is damaged opens with its total and lines, and says so`() =
        runTest {
            db.execSQL(
                "UPDATE receipt SET source_data = '{not json', validation_warnings = '[1' " +
                    "WHERE id = ?",
                arrayOf(receiptId),
            )
            val detail = checkNotNull(detail())
            assertThat(detail.receipt.totalAmount.amount).isEqualTo(BigDecimal("21.10"))
            assertThat(detail.items.size).isEqualTo(7)
            assertThat(detail.payments).isEqualTo(emptyList())
            assertThat(detail.warnings)
                .containsExactly(ReceiptWarning(ReceiptWarning.STORED_DATA_UNREADABLE, null))
            // The list still shows it.
            assertThat(app.repository.getRecentReceipts(1).first().single().id).isEqualTo(receiptId)
        }

    @Test
    fun `a receipt without lines opens empty`() = runTest {
        db.execSQL("DELETE FROM receipt_item WHERE receipt_id = ?", arrayOf(receiptId))
        val detail = checkNotNull(detail())
        assertThat(detail.items).isEqualTo(emptyList())
        assertThat(detail.receipt.totalAmount.amount).isEqualTo(BigDecimal("21.10"))
        assertThat(app.repository.getRecentReceipts(1).first().receipts().single().itemCount)
            .isEqualTo(0)
    }

    @Test
    fun `a receipt never points at a store or merchant that is gone`() = runTest {
        val storeId = checkNotNull(detail()?.receipt?.store).id
        // A store removed (by a sync merge, say) leaves the receipt without a store.
        db.execSQL("DELETE FROM store WHERE id = ?", arrayOf(storeId))
        assertThat(detail()?.receipt?.store).isNull()
        assertThat(detail()).isNotNull()
        // A merchant with receipts cannot be removed at all.
        val merchantId = checkNotNull(detail()).receipt.merchant.id
        assertFailure { db.execSQL("DELETE FROM merchant WHERE id = ?", arrayOf(merchantId)) }
        assertThat(app.count("SELECT COUNT(*) FROM merchant WHERE id = ?", merchantId) == 1L)
            .isTrue()
    }

    private companion object {
        /** More than the imports list's first load (two pages of 40). */
        const val UNKNOWN_JOBS = 150
    }
}
