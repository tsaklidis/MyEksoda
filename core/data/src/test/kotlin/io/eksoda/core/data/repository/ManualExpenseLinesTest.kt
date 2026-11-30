package io.eksoda.core.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotEqualTo
import assertk.assertions.isTrue
import assertk.assertions.prop
import io.eksoda.core.database.CategorySeed
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.ManualExpenseException
import io.eksoda.core.model.Option
import io.eksoda.core.model.Period
import io.eksoda.core.model.ProductDraft
import io.eksoda.core.model.ReceiptFilter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.YearMonth

/**
 * A paper receipt without a QR code, entered by hand: its shop and its lines, which are products
 * with prices. Today is 2026-11-22.
 */
@RunWith(AndroidJUnit4::class)
class ManualExpenseLinesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var harness: ManualExpenseHarness
    private lateinit var milk: String
    private val november = Period.Month(YearMonth.of(2026, 11))
    private val dairy = CategorySeed.categoryId("dairy-and-eggs")
    private val fruit = CategorySeed.categoryId("fruits-and-vegetables")

    @Before
    fun setUp() = runTest {
        harness = ManualExpenseHarness.create(folder.root)
        // A liter of milk: two pieces are 2 l, at 1.20 a liter.
        milk = harness.products.createProduct(
            ProductDraft(
                name = "Γάλα 1L",
                categoryId = dairy,
                packageQuantity = BigDecimal.ONE,
                packageUnit = "l",
            ),
        ).getOrThrow()
    }

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::harness.isInitialized) harness.close()
    }

    private suspend fun prices(productId: String) =
        harness.products.getPrices(productId, flowOf(null)).first()

    private fun assertRefused(result: Result<*>, error: ManualExpenseError) {
        assertFailure { result.getOrThrow() }
            .isInstanceOf(ManualExpenseException::class)
            .prop(ManualExpenseException::error)
            .isEqualTo(error)
    }

    @Test
    fun `lines are the total, and each is a product with a price in its history`() = runTest {
        val id = harness.save(
            draft(
                amount = "1",
                categoryId = fruit,
                lines = listOf(
                    line("Γάλα 1L", "2.40", quantity = "2", productId = milk),
                    line("Καρπούζι", "3.15", quantity = "4.5", unit = "kg"),
                ),
            ),
        )
        val saved = harness.expense(id)
        // The typed amount is not read: the expense is its lines.
        assertThat(saved.amount.amount).isEqualTo(BigDecimal("5.55"))
        assertThat(saved.itemCount).isEqualTo(2)
        assertThat(saved.lines.map { Triple(it.productName, it.quantity.toPlainString(), it.unit) })
            .containsExactly(Triple("Γάλα 1L", "2", "piece"), Triple("Καρπούζι", "4.5", "kg"))

        // The milk's history has the line, per liter, and says it was entered by hand.
        val entry = prices(milk).history.entries.single()
        assertThat(entry.manual).isTrue()
        assertThat(entry.receiptId).isEqualTo(id)
        assertThat(entry.normalizedUnit).isEqualTo("l")
        assertThat(entry.normalizedUnitPrice?.toPlainString()).isEqualTo("1.20")
        // Without a shop, there is no shop to compare.
        assertThat(prices(milk).comparison.merchants).isEqualTo(emptyList())

        // A new name is a new product, in the expense's category; the same name again is it.
        val watermelon = saved.lines.last().productId
        val product = checkNotNull(harness.products.getProduct(watermelon).first())
        assertThat(product.category?.id).isEqualTo(fruit)
        assertThat(product.lineCount).isEqualTo(1)
        val again = harness.save(draft(lines = listOf(line("καρπουζι", "2.00"))))
        assertThat(harness.expense(again).lines.single().productId).isEqualTo(watermelon)
    }

    @Test
    fun `an edit keeps each place's line and deletes the lines past the end`() = runTest {
        val id = harness.save(
            draft(lines = listOf(line("A", "1.00"), line("B", "2.00"), line("C", "3.00"))),
        )
        val before = harness.expense(id).lines
        harness.save(draft(lines = listOf(line("B", "2.50"), line("A", "1.00"))), id)
        val after = harness.expense(id).lines
        // The same ids in the same places, with the new values: an edit, as sync sees it.
        assertThat(after.map { it.id }).containsExactly(before[0].id, before[1].id)
        assertThat(after.map { it.productName }).containsExactly("B", "A")
        assertThat(harness.expense(id).amount.amount).isEqualTo(BigDecimal("3.50"))
        val tombstone = harness.app.database.openHelper.readableDatabase
            .query("SELECT entity FROM tombstone WHERE id = ?", arrayOf(before[2].id))
            .use {
                it.moveToFirst()
                it.getString(0)
            }
        assertThat(tombstone).isEqualTo("manual_expense_item")

        // No lines at all: the typed amount again.
        harness.save(draft(amount = "7.00"), id)
        assertThat(harness.expense(id).lines).isEqualTo(emptyList())
        assertThat(harness.expense(id).amount.amount).isEqualTo(BigDecimal("7.00"))
    }

    @Test
    fun `at a shop it counts there, and by its lines' categories, else the shop's default`() =
        runTest {
            harness.made.store("2026-11-20T10:00:00Z", total = "10.00")
            val shop = harness.list().receipts().single().merchant
            harness.execSQL(
                "UPDATE merchant SET default_category_id = ? WHERE id = ?",
                fruit,
                shop.id,
            )
            harness.save(
                draft(
                    merchantId = shop.id,
                    lines = listOf(
                        line("Γάλα 1L", "2.40", quantity = "2", productId = milk),
                        line("Κεράσια", "5.00"),
                    ),
                ),
            )
            // Without a category or lines: the shop's default.
            harness.save(draft(amount = "1.00", merchantId = shop.id))

            val shops = harness.analytics.getSpendingByMerchant(november).getOrThrow()
            assertThat(shops.single().total.toPlainString()).isEqualTo("18.40")
            assertThat(shops.single().receipts).isEqualTo(3)
            val buckets = harness.analytics.getSpendingByCategory(november).getOrThrow().buckets
                .associate { it.category?.id to it.total.toPlainString() }
            // The milk in dairy; the cherries (new, no category) and the plain expense under the
            // shop's default, with the receipt (no lines: also the shop's default).
            assertThat(buckets[dairy]).isEqualTo("2.40")
            assertThat(buckets[fruit]).isEqualTo("16.00")
            val detail = harness.analytics.getCategoryDetail(fruit, november).getOrThrow()
            assertThat(detail.manual.toPlainString()).isEqualTo("6.00")
            assertThat(detail.manualCount).isEqualTo(2)
            val top = harness.analytics.getTopProducts(november, byCount = false, limit = 5)
                .getOrThrow()
            assertThat(top.map { it.name }).containsExactly("Κεράσια", "Γάλα 1L")

            // The milk's price is at the shop now.
            assertThat(prices(milk).history.entries.single().merchant.id).isEqualTo(shop.id)
            val listed = harness.list(ReceiptFilter(merchant = Option(shop.id, shop.name)))
            assertThat(listed.manual().size).isEqualTo(2)
            assertThat(listed.manual().first { it.itemCount == 2 }.merchant?.id).isEqualTo(shop.id)
        }

    @Test
    fun `the list finds a manual expense by its products, their names and categories`() = runTest {
        val id = harness.save(draft(lines = listOf(line("Γάλα 1L", "1.20", productId = milk))))
        harness.save(draft(amount = "3.00"))
        assertThat(harness.ids(ReceiptFilter(product = Option(milk, "Γάλα"))))
            .containsExactly(id)
        assertThat(harness.ids(ReceiptFilter(query = "γαλα"))).containsExactly(id)
        assertThat(harness.ids(ReceiptFilter(category = Option(dairy, "dairy"))))
            .containsExactly(id)
    }

    @Test
    fun `the category filter finds the most particular category, never a default under it`() =
        runTest {
            harness.made.store("2026-11-20T10:00:00Z", total = "10.00")
            val shop = harness.list().receipts().single().merchant.id
            harness.execSQL(
                "UPDATE merchant SET default_category_id = ? WHERE id = ?",
                fruit,
                shop,
            )
            val transport = harness.transport.id
            val screws = harness.products.createProduct(ProductDraft(name = "Βίδες")).getOrThrow()
            // Its own category wins over the shop's default.
            val own = harness.save(draft(merchantId = shop, categoryId = transport))
            // Without one, the shop's default.
            val fallback = harness.save(draft(merchantId = shop))
            // A line's product category wins over the expense's and the shop's.
            val lined = harness.save(
                draft(
                    merchantId = shop,
                    categoryId = transport,
                    lines = listOf(line("Γάλα 1L", "1.20", productId = milk)),
                ),
            )
            // A line whose product has none: the expense's, else the shop's default.
            val plainLine = harness.save(
                draft(
                    merchantId = shop,
                    categoryId = transport,
                    lines = listOf(line("Βίδες", "2.00", productId = screws)),
                ),
            )
            val shopLine = harness.save(
                draft(
                    merchantId = shop,
                    lines = listOf(line("Βίδες", "3.00", productId = screws)),
                ),
            )

            suspend fun manualIn(category: String) =
                harness.list(ReceiptFilter(category = Option(category, category))).manual()
                    .map { it.id }.toSet()
            // The expense's own category, as its row shows it, even when its lines are others'.
            assertThat(manualIn(transport)).isEqualTo(setOf(own, lined, plainLine))
            // The shop's default only where nothing more particular is set.
            assertThat(manualIn(fruit)).isEqualTo(setOf(fallback, shopLine))
            assertThat(manualIn(dairy)).isEqualTo(setOf(lined))
            // The statistics count each part once, in its most particular category.
            val buckets = harness.analytics.getSpendingByCategory(november).getOrThrow().buckets
                .associate { it.category?.id to it.total.toPlainString() }
            assertThat(buckets[transport]).isEqualTo("14.50")
            assertThat(buckets[dairy]).isEqualTo("1.20")
            assertThat(buckets[fruit]).isEqualTo("25.50")
        }

    @Test
    fun `a merge moves the lines, and a package change prices them again`() = runTest {
        val bottle = harness.products.createProduct(ProductDraft(name = "Γάλα φιάλη"))
            .getOrThrow()
        val id = harness.save(draft(lines = listOf(line("x", "3.00", "2", productId = bottle))))
        assertThat(prices(bottle).history.entries.single().normalizedUnit).isEqualTo("piece")

        // A product with manual lines is in use: merging keeps its lines on the target.
        harness.products.mergeProducts(milk, setOf(bottle)).getOrThrow()
        val moved = harness.expense(id).lines.single()
        assertThat(moved.productId).isEqualTo(milk)
        assertThat(prices(milk).history.entries.single().normalizedUnitPrice?.toPlainString())
            .isEqualTo("1.50")

        harness.products.updateProduct(
            milk,
            ProductDraft(
                name = "Γάλα 2L",
                categoryId = dairy,
                packageQuantity = BigDecimal("2"),
                packageUnit = "l",
            ),
        ).getOrThrow()
        assertThat(prices(milk).history.entries.single().normalizedUnitPrice?.toPlainString())
            .isEqualTo("0.75")
        assertThat(harness.products.getProduct(bottle).first() == null).isTrue()
        assertThat(checkNotNull(harness.products.getProduct(milk).first()).lineCount)
            .isNotEqualTo(0)
    }

    @Test
    fun `lines and shops that cannot be saved are refused, and nothing is stored`() = runTest {
        val refusals = mapOf(
            draft(lines = listOf(line("x", "1", productId = "gone"))) to
                ManualExpenseError.PRODUCT_NOT_FOUND,
            draft(lines = listOf(line(" ", "1"))) to ManualExpenseError.PRODUCT_NOT_FOUND,
            draft(lines = listOf(line("x", "1", quantity = "0"))) to
                ManualExpenseError.LINE_QUANTITY,
            draft(lines = listOf(line("x", "1", unit = "box"))) to ManualExpenseError.LINE_UNIT,
            draft(lines = listOf(line("x", "0"))) to ManualExpenseError.LINE_AMOUNT,
            draft(merchantId = "gone") to ManualExpenseError.MERCHANT_NOT_FOUND,
        )
        refusals.forEach { (draft, error) ->
            assertRefused(harness.expenses.save(null, draft), error)
        }
        assertThat(harness.list()).isEqualTo(emptyList())
        // No product was created for the refused new line.
        assertThat(harness.products.getProduct(milk).first()?.lineCount).isEqualTo(0)
        assertThat(
            harness.app.database.productDao().findByNormalizedName("x") == null,
        ).isTrue()
    }
}
