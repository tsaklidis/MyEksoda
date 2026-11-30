package io.eksoda.core.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.prop
import io.eksoda.core.data.imports.ImportHarness
import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.ManualExpenseException
import io.eksoda.core.model.PaymentMethod
import io.eksoda.engine.expenses.ManualExpenses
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
import java.time.LocalTime
import java.time.ZoneId

/** Expenses entered by hand: saved, checked, changed and deleted. */
@RunWith(AndroidJUnit4::class)
class ManualExpenseRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var harness: ManualExpenseHarness
    private val expenses get() = harness.expenses

    @Before
    fun setUp() = runTest { harness = ManualExpenseHarness.create(folder.root) }

    @After
    fun tearDown() {
        // A failed setUp keeps its own error.
        if (::harness.isInitialized) harness.close()
    }

    private fun assertRefused(result: Result<*>, error: ManualExpenseError) {
        assertFailure { result.getOrThrow() }
            .isInstanceOf(ManualExpenseException::class)
            .prop(ManualExpenseException::error)
            .isEqualTo(error)
    }

    @Test
    fun `a saved expense reads back cleaned, on its day at the time it was entered`() = runTest {
        val id = harness.save(
            draft(
                categoryId = harness.transport.id,
                description = "  Ταξί \n Πειραιάς ",
                note = "\n to the port \n",
            ),
        )
        val saved = harness.expense(id)
        assertThat(saved.amount.amount).isEqualTo(BigDecimal("12.50"))
        assertThat(saved.amount.currency).isEqualTo("EUR")
        assertThat(saved.date).isEqualTo(LocalDate.of(2026, 11, 21))
        assertThat(saved.spentAt.toLocalTime()).isEqualTo(LocalTime.NOON)
        assertThat(saved.spentAt.toLocalDate()).isEqualTo(LocalDate.of(2026, 11, 21))
        assertThat(saved.paymentMethod).isEqualTo(PaymentMethod.CARD)
        assertThat(saved.category).isEqualTo(harness.transport)
        assertThat(saved.description).isEqualTo("Ταξί Πειραιάς")
        assertThat(saved.note).isEqualTo("to the port")
        assertThat(saved.excludedFromAnalytics).isEqualTo(false)
        assertThat(expenses.today()).isEqualTo(LocalDate.of(2026, 11, 22))
        assertThat(expenses.currency()).isEqualTo("EUR")
    }

    @Test
    fun `a change keeps the time on the same day, and the time of day on another`() = runTest {
        val id = harness.save(draft())
        val first = harness.expense(id)
        // Entered at another time of day: the stored time stays.
        harness.execSQL(
            "UPDATE manual_expense SET spent_at = spent_at + 3600000, " +
                "excluded_from_analytics = 1 WHERE id = ?",
            id,
        )
        harness.save(draft(amount = "13"), id)
        val sameDay = harness.expense(id)
        assertThat(sameDay.spentAt).isEqualTo(first.spentAt.plusHours(1))
        assertThat(sameDay.amount.amount).isEqualTo(BigDecimal("13.00"))
        // What the form does not change, such as "not in stats", is kept.
        assertThat(sameDay.excludedFromAnalytics).isEqualTo(true)

        harness.save(draft(amount = "13", date = "2026-07-01"), id)
        val summer = harness.expense(id)
        assertThat(summer.date).isEqualTo(LocalDate.of(2026, 7, 1))
        assertThat(summer.spentAt.atZoneSameInstant(ATHENS).toLocalTime())
            .isEqualTo(LocalTime.of(13, 0))
    }

    @Test
    fun `a change keeps the expense's own currency, a new one is in the household's`() = runTest {
        val id = harness.save(draft())
        // Saved before the household changed its currency.
        harness.execSQL("UPDATE manual_expense SET currency = 'USD' WHERE id = ?", id)
        harness.save(draft(note = "a note only"), id)
        assertThat(harness.expense(id).amount.currency).isEqualTo("USD")
        assertThat(harness.expense(harness.save(draft())).amount.currency).isEqualTo("EUR")
    }

    @Test
    fun `what cannot be an expense is refused, and nothing is stored`() = runTest {
        val refusals = mapOf(
            draft(amount = "0") to ManualExpenseError.AMOUNT_NOT_POSITIVE,
            draft(amount = "1.234") to ManualExpenseError.AMOUNT_TOO_PRECISE,
            draft(amount = "2000000") to ManualExpenseError.AMOUNT_TOO_LARGE,
            draft(method = PaymentMethod.MIXED) to ManualExpenseError.PAYMENT_METHOD,
            draft(date = "2026-11-23") to ManualExpenseError.DATE_IN_FUTURE,
            draft(categoryId = "gone") to ManualExpenseError.CATEGORY_NOT_FOUND,
        )
        refusals.forEach { (draft, error) -> assertRefused(expenses.save(null, draft), error) }
        assertRefused(expenses.save("gone", draft()), ManualExpenseError.NOT_FOUND)
        assertRefused(expenses.delete("gone"), ManualExpenseError.NOT_FOUND)
        assertRefused(
            expenses.setExcludedFromAnalytics("gone", true),
            ManualExpenseError.NOT_FOUND,
        )
        assertThat(harness.list()).isEqualTo(emptyList())
    }

    @Test
    fun `a deleted expense leaves a tombstone for the household's other phones`() = runTest {
        val id = harness.save(draft())
        expenses.delete(id).getOrThrow()
        assertThat(expenses.getExpense(id).first()).isNull()
        val tombstone = harness.app.database.openHelper.readableDatabase
            .query("SELECT entity, deleted_at FROM tombstone WHERE id = ?", arrayOf(id))
            .use {
                it.moveToFirst()
                it.getString(0) to it.getLong(1)
            }
        assertThat(tombstone).isEqualTo("manual_expense" to ImportHarness.NOW)
    }

    @Test
    fun `the form offers the payment methods the rules accept`() {
        assertThat(ManualExpense.PAYMENT_METHODS.map { it.code })
            .isEqualTo(ManualExpenses.PAYMENT_METHODS)
    }

    private companion object {
        val ATHENS: ZoneId = ZoneId.of("Europe/Athens")
    }
}
