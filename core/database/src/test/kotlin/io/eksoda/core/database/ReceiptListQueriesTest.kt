package io.eksoda.core.database

import androidx.room.Room
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.database.dao.ReceiptDao
import io.eksoda.core.database.entity.CategoryEntity
import io.eksoda.core.database.entity.ManualExpenseEntity
import io.eksoda.core.database.entity.MerchantEntity
import io.eksoda.core.database.entity.ReceiptEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The list rows say which receipts came from another phone, without loading any link, and the
 * manual expenses' rows line up with the receipts' column for column.
 */
@RunWith(AndroidJUnit4::class)
class ReceiptListQueriesTest {
    private lateinit var database: EksodaDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            EksodaDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun recent(sql: String) = database.receiptDao().observeRows(
        SimpleSQLiteQuery("$sql ORDER BY issued_at DESC, id DESC"),
    )

    @Test
    fun `a receipt without a link on this phone is from another phone`() = runTest {
        insertMerchant()
        val receipts = database.receiptDao()
        receipts.insert(receipt("scanned", sourceUrl = "https://example.invalid/r"))
        receipts.insert(receipt("synced", sourceUrl = null))

        val rows = recent(ReceiptDao.LIST_SELECT).first()
        assertThat(rows.associate { it.id to it.fromOtherPhone })
            .isEqualTo(mapOf("scanned" to false, "synced" to true))
        assertThat(rows.map { it.manual }).isEqualTo(listOf(false, false))
    }

    @Test
    fun `a manual expense is a row like a receipt's, in one list with them`() = runTest {
        insertMerchant()
        database.receiptDao().insert(receipt("scanned", sourceUrl = "https://example.invalid/r"))
        database.categoryDao().insert(
            CategoryEntity("c1", "groceries", "Groceries", isSystem = true, NOW, NOW),
        )
        database.manualExpenseDao().insert(
            ManualExpenseEntity(
                id = "e1",
                spentAt = NOW + 1,
                spentLocalDate = "2026-11-10",
                currency = "EUR",
                amountMinor = 450,
                paymentMethod = "cash",
                categoryId = "c1",
                description = "Λαϊκή",
                normalizedDescription = "λαικη",
                note = "eggs",
                createdAt = NOW,
                updatedAt = NOW,
            ),
        )

        val rows = recent("${ReceiptDao.LIST_SELECT} UNION ALL ${ReceiptDao.MANUAL_LIST_SELECT}")
            .first()
        assertThat(rows.map { it.id }).isEqualTo(listOf("e1", "scanned"))
        val manual = rows.first()
        assertThat(manual.manual).isEqualTo(true)
        assertThat(manual.merchantName).isEqualTo("Λαϊκή")
        assertThat(manual.grossTotalMinor).isEqualTo(450L)
        assertThat(manual.paymentMethod).isEqualTo("cash")
        assertThat(manual.issuedLocalDate).isEqualTo("2026-11-10")
        assertThat(listOf(manual.categoryId, manual.categorySlug, manual.categoryName))
            .isEqualTo(listOf("c1", "groceries", "Groceries"))
        assertThat(manual.categoryIsSystem).isEqualTo(true)
        assertThat(manual.note).isEqualTo("eggs")
        assertThat(listOf(manual.itemCount, manual.needsReview, manual.hasWarnings))
            .isEqualTo(listOf(0, false, false))
        val receipt = rows.last()
        assertThat(listOf(receipt.categoryId, receipt.note)).isEqualTo(listOf(null, ""))
    }

    private suspend fun insertMerchant() {
        database.merchantDao().insert(
            MerchantEntity(
                id = MERCHANT,
                countryCode = "GR",
                vatNumber = "111111111",
                legalName = "Shop",
                displayName = "Shop",
                normalizedDisplayName = "shop",
                detailsAsOf = null,
                defaultCategoryId = null,
                createdAt = NOW,
                updatedAt = NOW,
            ),
        )
    }

    private fun receipt(id: String, sourceUrl: String?) = ReceiptEntity(
        id = id,
        merchantId = MERCHANT,
        storeId = null,
        providerCode = "impact",
        parserVersion = "1",
        issuerCountry = "GR",
        issuerVat = "111111111",
        uid = id,
        mark = null,
        cancellationMark = null,
        sourceKey = null,
        documentKind = "sale",
        documentTypeCode = null,
        documentNumber = id,
        issuedAt = NOW,
        issuedLocalDate = "2026-11-10",
        currency = "EUR",
        grossTotalMinor = 1_000,
        netTotalMinor = null,
        vatTotalMinor = null,
        discountTotalMinor = null,
        paymentMethod = "card",
        status = "active",
        validationWarnings = "[]",
        hasWarnings = false,
        sourceUrl = sourceUrl,
        sourceUrlFingerprint = id,
        sourceData = "{}",
        createdAt = NOW,
        updatedAt = NOW,
    )

    private companion object {
        const val NOW = 1_763_200_000_000
        const val MERCHANT = "m-shop"
    }
}
