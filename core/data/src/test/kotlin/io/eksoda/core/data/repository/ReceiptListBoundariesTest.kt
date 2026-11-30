package io.eksoda.core.data.repository

import androidx.paging.testing.asSnapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.model.Option
import io.eksoda.core.model.Receipt
import io.eksoda.core.model.ReceiptFilter
import io.eksoda.core.model.ReceiptOrdering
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
 * The receipt list's filters at their edges: a filter can't quietly change which receipts it
 * includes. A receipt's day is the household's local day of its issue (Athens: UTC+2, UTC+3 in
 * summer), so a day around midnight and the DST changes holds exactly the receipts issued in it.
 */
@RunWith(AndroidJUnit4::class)
class ReceiptListBoundariesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var app: ImportHarness
    private lateinit var made: MadeReceipts

    @Before
    fun setUp() = runTest {
        app = ImportHarness(folder.root)
        made = MadeReceipts.of(app)
    }

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::app.isInitialized) app.close()
    }

    /** The whole list, every page of it. */
    private suspend fun list(filter: ReceiptFilter = ReceiptFilter()): List<Receipt> =
        app.repository.getReceipts(filter).asSnapshot { appendScrollWhile { true } }.receipts()

    private suspend fun ids(filter: ReceiptFilter = ReceiptFilter()): Set<String> =
        list(filter).map { it.id }.toSet()

    private fun days(from: String, to: String = from) =
        ReceiptFilter(issuedFrom = LocalDate.parse(from), issuedTo = LocalDate.parse(to))

    private fun column(sql: String, id: String) = checkNotNull(app.text(sql, id))

    private fun merchantOf(receipt: String) =
        Option(column("SELECT merchant_id FROM receipt WHERE id = ?", receipt), "")

    private fun storeOf(receipt: String) =
        Option(column("SELECT store_id FROM receipt WHERE id = ?", receipt), "")

    @Test
    fun `the spring-forward day holds what was issued in its 23 hours`() = runTest {
        val lateOn28 = made.store("2026-03-28T21:59:59Z") // 23:59:59, UTC+2
        val startOf29 = made.store("2026-03-28T22:00:00Z") // 00:00
        val endOf29 = made.store("2026-03-29T20:59:59Z") // 23:59:59, now UTC+3
        val startOf30 = made.store("2026-03-29T21:00:00Z") // 00:00

        assertThat(ids(days("2026-03-29"))).isEqualTo(setOf(startOf29, endOf29))
        assertThat(list().associate { it.id to it.issuedDate.toString() }).isEqualTo(
            mapOf(
                lateOn28 to "2026-03-28",
                startOf29 to "2026-03-29",
                endOf29 to "2026-03-29",
                startOf30 to "2026-03-30",
            ),
        )
    }

    @Test
    fun `the fall-back day holds what was issued in its 25 hours, the repeated hour twice`() =
        runTest {
            val lateOn24 = made.store("2026-10-24T20:59:59Z") // 23:59:59, UTC+3
            val startOf25 = made.store("2026-10-24T21:00:00Z") // 00:00
            val firstThree = made.store("2026-10-25T00:30:00Z") // 03:30, UTC+3
            val secondThree = made.store("2026-10-25T01:30:00Z") // 03:30 again, UTC+2
            val endOf25 = made.store("2026-10-25T21:59:59Z") // 23:59:59, UTC+2
            val startOf26 = made.store("2026-10-25T22:00:00Z") // 00:00

            assertThat(ids(days("2026-10-25")))
                .isEqualTo(setOf(startOf25, firstThree, secondThree, endOf25))
            assertThat(ids(days("2026-10-24"))).isEqualTo(setOf(lateOn24))
            assertThat(ids(days("2026-10-26"))).isEqualTo(setOf(startOf26))
        }

    @Test
    fun `a range includes its first and last days, and not the days just outside`() = runTest {
        val lastOfOctober = made.store("2026-10-31T21:59:59Z")
        val firstOfNovember = made.store("2026-10-31T22:00:00Z")
        val lastOfNovember = made.store("2026-11-30T21:59:59Z")
        val firstOfDecember = made.store("2026-11-30T22:00:00Z")

        assertThat(ids(days("2026-11-01", "2026-11-30")))
            .isEqualTo(setOf(firstOfNovember, lastOfNovember))
        assertThat(ids(ReceiptFilter(issuedFrom = LocalDate.parse("2026-11-01"))))
            .isEqualTo(setOf(firstOfNovember, lastOfNovember, firstOfDecember))
        assertThat(ids(ReceiptFilter(issuedTo = LocalDate.parse("2026-11-30"))))
            .isEqualTo(setOf(lastOfOctober, firstOfNovember, lastOfNovember))
        // A range of one day that has no receipts, and a range backwards, hold none.
        assertThat(ids(days("2026-11-15"))).isEqualTo(emptySet())
        assertThat(ids(days("2026-11-30", "2026-11-01"))).isEqualTo(emptySet())
    }

    @Test
    fun `merchant, store, category and warning filters combine, down to an empty list`() = runTest {
        val atFirstShop = made.store("2026-11-10T10:00:00Z", branch = "1", warning = true)
        val atSecondShop = made.store("2026-11-11T10:00:00Z", branch = "2")
        val bakery = made.store(
            "2026-11-12T10:00:00Z",
            vat = "999999999",
            name = "ΦΟΥΡΝΟΣ ΔΟΚΙΜΗ",
            warning = true,
        )
        val metro = merchantOf(atFirstShop)
        val category = Option(checkNotNull(app.text("SELECT id FROM category LIMIT 1")), "")
        app.database.openHelper.writableDatabase.execSQL(
            "UPDATE merchant SET default_category_id = ? WHERE id = ?",
            arrayOf(category.id, merchantOf(bakery).id),
        )

        assertThat(ids(ReceiptFilter(merchant = metro)))
            .isEqualTo(setOf(atFirstShop, atSecondShop))
        assertThat(ids(ReceiptFilter(merchant = metro, store = storeOf(atFirstShop))))
            .isEqualTo(setOf(atFirstShop))
        assertThat(ids(ReceiptFilter(merchant = metro, hasWarnings = true)))
            .isEqualTo(setOf(atFirstShop))
        assertThat(ids(ReceiptFilter(hasWarnings = true)))
            .isEqualTo(setOf(atFirstShop, bakery))
        assertThat(ids(ReceiptFilter(category = category, hasWarnings = true)))
            .isEqualTo(setOf(bakery))
        // Filters that exclude each other leave nothing, rather than ignoring one.
        assertThat(ids(ReceiptFilter(category = category, merchant = metro)))
            .isEqualTo(emptySet())
        val secondShop = storeOf(atSecondShop)
        assertThat(ids(ReceiptFilter(store = secondShop, hasWarnings = true)))
            .isEqualTo(emptySet())
        assertThat(ids(ReceiptFilter(merchant = merchantOf(bakery), store = secondShop)))
            .isEqualTo(emptySet())
        assertThat(
            ids(ReceiptFilter(merchant = metro, minTotal = BigDecimal("10.01"))),
        ).isEqualTo(emptySet())
    }

    @Test
    fun `cancelled and excluded receipts stay in the list, marked, unless hidden`() = runTest {
        val active = made.store("2026-11-10T10:00:00Z")
        val cancelled = made.store("2026-11-11T10:00:00Z", cancelled = true)
        val excluded = made.store("2026-11-12T10:00:00Z")
        app.repository.setExcludedFromAnalytics(excluded, true).getOrThrow()

        val all = list().associateBy { it.id }
        assertThat(all.keys).isEqualTo(setOf(active, cancelled, excluded))
        assertThat(all.mapValues { it.value.cancelled to it.value.excludedFromAnalytics })
            .isEqualTo(
                mapOf(
                    active to (false to false),
                    cancelled to (true to false),
                    excluded to (false to true),
                ),
            )
        // Hiding cancelled receipts keeps the excluded one: it is a receipt, just not counted.
        assertThat(ids(ReceiptFilter(hideCancelled = true))).isEqualTo(setOf(active, excluded))
    }

    @Test
    fun `paging walks receipts with equal times and totals by id, none skipped or repeated`() =
        runTest {
            // More than two pages (40 a page), at two instants, with three totals.
            // (id, instant, total)
            val stored = List(RECEIPTS) { index ->
                val at = if (index % 2 == 0) "2026-11-10T10:00:00Z" else "2026-11-10T10:00:01Z"
                val total = TOTALS[index % TOTALS.size]
                Triple(made.store(at, total = total), at, total)
            }
            val newest = compareByDescending<Triple<String, String, String>> { it.second }
                .thenByDescending { it.first }
            val highest = compareByDescending<Triple<String, String, String>> {
                BigDecimal(it.third)
            }.thenByDescending { it.first }
            val expected = mapOf(
                ReceiptOrdering.NEWEST to stored.sortedWith(newest),
                ReceiptOrdering.OLDEST to stored.sortedWith(newest).reversed(),
                ReceiptOrdering.HIGHEST_TOTAL to stored.sortedWith(highest),
                ReceiptOrdering.LOWEST_TOTAL to stored.sortedWith(highest).reversed(),
            )

            for ((ordering, receipts) in expected) {
                val walked = list(ReceiptFilter(ordering = ordering)).map { it.id }
                assertThat(walked, name = ordering.name).isEqualTo(receipts.map { it.first })
                assertThat(walked.toSet().size, name = ordering.name).isEqualTo(RECEIPTS)
            }
        }

    @Test
    fun `search ignores Greek accents and case, and a query that matches nothing finds none`() =
        runTest {
            val cafe = made.store("2026-11-10T10:00:00Z", vat = "888888888", name = "ΚΑΦΕ ΓΕΎΣΕΙΣ")
            val pies = made.store("2026-11-11T10:00:00Z", lines = listOf("Τυρόπιτα σπιτική"))
            made.store("2026-11-12T10:00:00Z", lines = listOf("Γάλα φρέσκο"))

            for (query in listOf("γεύσεις", "ΓΕΥΣΕΙΣ", "Γευσεις", "  γεύσεις ", "ΓΕΎΣΕΙΣ")) {
                assertThat(ids(ReceiptFilter(query = query)), name = query).isEqualTo(setOf(cafe))
            }
            for (query in listOf("τυρόπιτα", "ΤΥΡΟΠΙΤΑ", "Τυροπιτα σπιτικη", "ΣΠΙΤΙΚΉ")) {
                assertThat(ids(ReceiptFilter(query = query)), name = query).isEqualTo(setOf(pies))
            }
            for (query in listOf("σουβλάκι", "xyz", "γεύσεις τυρόπιτα")) {
                assertThat(ids(ReceiptFilter(query = query)), name = query).isEqualTo(emptySet())
            }
            // Nothing found, with another filter too: still nothing, not everything.
            assertThat(ids(ReceiptFilter(query = "σουβλάκι", hasWarnings = false)))
                .isEqualTo(emptySet())
            assertThat(list().size).isEqualTo(3)
        }

    private companion object {
        const val RECEIPTS = 90
        val TOTALS = listOf("1.00", "2.00", "3.00")
    }
}
