package io.eksoda.core.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.data.imports.ImportHarness.Companion.MYMARKET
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
        assertThat(app.repository.getRecentReceipts(1).first().single().itemCount).isEqualTo(0)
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
}
