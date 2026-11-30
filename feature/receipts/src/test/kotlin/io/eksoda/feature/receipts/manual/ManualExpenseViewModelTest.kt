package io.eksoda.feature.receipts.manual

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.eksoda.core.model.ManualExpenseDraft
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.ManualExpenseException
import io.eksoda.core.model.Option
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.testing.FakeCatalogRepository
import io.eksoda.core.testing.FakeManualExpenseRepository
import io.eksoda.core.testing.FakeReceiptOptionsRepository
import io.eksoda.core.testing.MainDispatcherRule
import io.eksoda.core.testing.keepCollecting
import io.eksoda.core.testing.testCategory
import io.eksoda.core.testing.testCategorySummary
import io.eksoda.core.testing.testManualExpense
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class ManualExpenseViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val expenses = FakeManualExpenseRepository()
    private val catalog = FakeCatalogRepository().apply {
        categories.value = listOf(testCategorySummary("groceries"))
    }
    private val options = FakeReceiptOptionsRepository().apply {
        merchants.value = listOf(Option("m1", "Λαϊκή"))
        products = listOf(Option("p1", "Γάλα"), Option("p2", "Ψωμί"))
    }

    private fun viewModel(id: String? = null, saved: Map<String, Any?> = emptyMap()) =
        ManualExpenseViewModel(
            SavedStateHandle(saved + if (id == null) emptyMap() else mapOf("expenseId" to id)),
            expenses,
            catalog,
            options,
        )

    @Test
    fun `a new expense starts today, in cash, without a category, with the categories offered`() =
        runTest {
            val viewModel = viewModel()
            keepCollecting(viewModel.state)
            val state = viewModel.state.value
            assertThat(state.loading).isFalse()
            assertThat(state.editing).isFalse()
            assertThat(state.date).isEqualTo(expenses.today)
            assertThat(state.today).isEqualTo(expenses.today)
            assertThat(state.paymentMethod).isEqualTo(PaymentMethod.CASH)
            assertThat(state.categoryId).isNull()
            assertThat(state.text).isEqualTo(ManualExpenseText())
            assertThat(state.currency).isEqualTo("EUR")
            assertThat(state.categories.map { it.id }).containsExactly("groceries")
            // Never mixed or unknown.
            assertThat(state.paymentMethods).containsExactly(
                PaymentMethod.CASH,
                PaymentMethod.CARD,
                PaymentMethod.BANK,
                PaymentMethod.OTHER,
            )
        }

    @Test
    fun `what was entered is saved, and the screen closes`() = runTest {
        val viewModel = viewModel()
        keepCollecting(viewModel.state)
        viewModel.effects.test {
            viewModel.onEvent(ManualExpenseEvent.AmountChanged("12,50"))
            viewModel.onEvent(ManualExpenseEvent.PaymentMethodChanged(PaymentMethod.CARD))
            viewModel.onEvent(ManualExpenseEvent.CategoryChanged("groceries"))
            viewModel.onEvent(ManualExpenseEvent.DateChanged(LocalDate.of(2026, 11, 27)))
            viewModel.onEvent(ManualExpenseEvent.DescriptionChanged("Λαϊκή"))
            viewModel.onEvent(ManualExpenseEvent.NoteChanged("eggs"))
            viewModel.onEvent(ManualExpenseEvent.Save)
            assertThat(awaitItem()).isEqualTo(ManualExpenseEffect.Saved)
        }
        assertThat(expenses.saved).containsExactly(
            "manual-1" to ManualExpenseDraft(
                amount = BigDecimal("12.50"),
                date = LocalDate.of(2026, 11, 27),
                paymentMethod = PaymentMethod.CARD,
                categoryId = "groceries",
                description = "Λαϊκή",
                note = "eggs",
            ),
        )
        assertThat(expenses.calls).containsExactly("save(null)")
        assertThat(viewModel.state.value.saving).isFalse()
    }

    @Test
    fun `an amount that is not one is refused here, and typing again clears it`() = runTest {
        val viewModel = viewModel()
        keepCollecting(viewModel.state)
        viewModel.onEvent(ManualExpenseEvent.Save)
        assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.AMOUNT_MISSING)
        viewModel.onEvent(ManualExpenseEvent.AmountChanged("-3"))
        assertThat(viewModel.state.value.error).isNull()
        viewModel.onEvent(ManualExpenseEvent.Save)
        assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.AMOUNT_UNREADABLE)
        // Too many decimals is not "enter the amount": something was typed.
        viewModel.onEvent(ManualExpenseEvent.AmountChanged("4,5055"))
        assertThat(viewModel.state.value.error).isNull()
        viewModel.onEvent(ManualExpenseEvent.Save)
        assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.AMOUNT_UNREADABLE)
        // Nothing reached the repository.
        assertThat(expenses.calls).isEqualTo(emptyList())
    }

    @Test
    fun `the repository's refusal is shown next to its field, and cleared by changing it`() =
        runTest {
            val viewModel = viewModel()
            keepCollecting(viewModel.state)
            viewModel.onEvent(ManualExpenseEvent.AmountChanged("5"))

            expenses.failNext("save", error = refusal(ManualExpenseError.DATE_IN_FUTURE))
            viewModel.onEvent(ManualExpenseEvent.Save)
            assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.DATE_IN_FUTURE)
            // A change elsewhere keeps it.
            viewModel.onEvent(ManualExpenseEvent.DescriptionChanged("x"))
            assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.DATE_IN_FUTURE)
            viewModel.onEvent(ManualExpenseEvent.DateChanged(expenses.today))
            assertThat(viewModel.state.value.error).isNull()

            expenses.failNext("save", error = refusal(ManualExpenseError.CATEGORY_NOT_FOUND))
            viewModel.onEvent(ManualExpenseEvent.Save)
            assertThat(viewModel.state.value.error)
                .isEqualTo(ManualExpenseError.CATEGORY_NOT_FOUND)
            viewModel.onEvent(ManualExpenseEvent.CategoryChanged(null))
            assertThat(viewModel.state.value.error).isNull()

            expenses.failNext("save", error = refusal(ManualExpenseError.PAYMENT_METHOD))
            viewModel.onEvent(ManualExpenseEvent.Save)
            viewModel.onEvent(ManualExpenseEvent.PaymentMethodChanged(PaymentMethod.BANK))
            assertThat(viewModel.state.value.error).isNull()

            expenses.failNext("save", error = refusal(ManualExpenseError.AMOUNT_TOO_LARGE))
            viewModel.onEvent(ManualExpenseEvent.Save)
            assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.AMOUNT_TOO_LARGE)
            viewModel.onEvent(ManualExpenseEvent.AmountChanged("6"))
            assertThat(viewModel.state.value.error).isNull()
            assertThat(viewModel.state.value.saving).isFalse()
        }

    @Test
    fun `a failure that is not a refusal is said, and the form stays`() = runTest {
        val viewModel = viewModel()
        keepCollecting(viewModel.state)
        viewModel.onEvent(ManualExpenseEvent.AmountChanged("5"))
        expenses.failNext("save")
        viewModel.effects.test {
            viewModel.onEvent(ManualExpenseEvent.Save)
            assertThat(awaitItem()).isEqualTo(ManualExpenseEffect.Failed)
        }
        assertThat(viewModel.state.value.error).isNull()
        assertThat(viewModel.state.value.missing).isFalse()
    }

    @Test
    fun `an expense opened to change fills the form, and Save keeps its id`() = runTest {
        expenses.expenses.value = mapOf(
            "e1" to testManualExpense(
                "e1",
                date = "2026-11-20",
                amount = "4.50",
                description = "Kiosk",
                category = testCategory("groceries", system = true),
                paymentMethod = PaymentMethod.CARD,
                note = "gum",
            ),
        )
        val viewModel = viewModel("e1")
        keepCollecting(viewModel.state)
        val state = viewModel.state.value
        assertThat(state.editing).isTrue()
        assertThat(state.text).isEqualTo(ManualExpenseText("4.50", "Kiosk", "gum"))
        assertThat(state.date).isEqualTo(LocalDate.of(2026, 11, 20))
        assertThat(state.paymentMethod).isEqualTo(PaymentMethod.CARD)
        assertThat(state.categoryId).isEqualTo("groceries")

        // A later copy (an edit on another phone) does not overwrite what is being typed.
        viewModel.onEvent(ManualExpenseEvent.AmountChanged("5"))
        expenses.expenses.value = mapOf("e1" to testManualExpense("e1", amount = "9.00"))
        assertThat(viewModel.state.value.text?.amount).isEqualTo("4.50")

        viewModel.onEvent(ManualExpenseEvent.Save)
        assertThat(expenses.saved.single().first).isEqualTo("e1")
        assertThat(expenses.saved.single().second.amount).isEqualTo(BigDecimal("5"))
        assertThat(expenses.saved.single().second.note).isEqualTo("gum")
    }

    @Test
    fun `an expense paid a way the form does not offer must be told how it was paid`() = runTest {
        expenses.expenses.value = mapOf(
            "e1" to testManualExpense("e1", paymentMethod = PaymentMethod.UNKNOWN),
        )
        val viewModel = viewModel("e1")
        keepCollecting(viewModel.state)
        assertThat(viewModel.state.value.paymentMethod).isNull()
        viewModel.onEvent(ManualExpenseEvent.Save)
        assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.PAYMENT_METHOD)
        assertThat(expenses.calls).isEqualTo(emptyList())
    }

    @Test
    fun `an expense that is gone, or cannot be read, is missing`() = runTest {
        val gone = viewModel("nope")
        keepCollecting(gone.state)
        assertThat(gone.state.value.missing).isTrue()
        // Save does nothing without a form.
        gone.onEvent(ManualExpenseEvent.Save)
        assertThat(expenses.calls).isEqualTo(emptyList())

        expenses.readFailure = IllegalStateException("unreadable")
        val broken = viewModel("e1")
        keepCollecting(broken.state)
        assertThat(broken.state.value.missing).isTrue()
        assertThat(broken.state.value.currency).isEqualTo("EUR")
    }

    @Test
    fun `an expense deleted while being changed is missing when saved`() = runTest {
        expenses.expenses.value = mapOf("e1" to testManualExpense("e1"))
        val viewModel = viewModel("e1")
        keepCollecting(viewModel.state)
        expenses.failNext("save", error = refusal(ManualExpenseError.NOT_FOUND))
        viewModel.onEvent(ManualExpenseEvent.Save)
        assertThat(viewModel.state.value.missing).isTrue()

        // Deleted elsewhere while open.
        expenses.expenses.value = emptyMap()
        assertThat(viewModel.state.value.missing).isTrue()
    }

    @Test
    fun `delete removes the expense being changed, and says when it could not`() = runTest {
        expenses.expenses.value = mapOf("e1" to testManualExpense("e1"))
        val viewModel = viewModel("e1")
        keepCollecting(viewModel.state)
        viewModel.effects.test {
            expenses.failNext("delete")
            viewModel.onEvent(ManualExpenseEvent.Delete)
            assertThat(awaitItem()).isEqualTo(ManualExpenseEffect.Failed)
            viewModel.onEvent(ManualExpenseEvent.Delete)
            assertThat(awaitItem()).isEqualTo(ManualExpenseEffect.Deleted)
        }
        assertThat(expenses.calls).containsExactly("delete(e1)", "delete(e1)")

        // A new expense has nothing to delete.
        val fresh = viewModel()
        fresh.onEvent(ManualExpenseEvent.Delete)
        assertThat(expenses.calls.size).isEqualTo(2)
    }

    @Test
    fun `the choices made survive a recreated process, over the defaults and the copy`() = runTest {
        val handle = SavedStateHandle()
        val fresh = ManualExpenseViewModel(handle, expenses, catalog, options)
        fresh.onEvent(ManualExpenseEvent.DateChanged(LocalDate.of(2026, 11, 2)))
        fresh.onEvent(ManualExpenseEvent.PaymentMethodChanged(PaymentMethod.BANK))
        fresh.onEvent(ManualExpenseEvent.CategoryChanged("groceries"))
        // What the process keeps (the screen sends its texts again when it starts).
        val kept = handle.keys().associateWith { handle.get<Any>(it) }
        val restored = viewModel(saved = kept)
        keepCollecting(restored.state)
        assertThat(restored.state.value.date).isEqualTo(LocalDate.of(2026, 11, 2))
        assertThat(restored.state.value.paymentMethod).isEqualTo(PaymentMethod.BANK)
        assertThat(restored.state.value.categoryId).isEqualTo("groceries")

        // Over the stored copy too; "" is "no category".
        expenses.expenses.value = mapOf(
            "e1" to testManualExpense("e1", category = testCategory("groceries")),
        )
        val edited = viewModel("e1", saved = mapOf("chosenCategory" to ""))
        keepCollecting(edited.state)
        assertThat(edited.state.value.categoryId).isNull()
        assertThat(edited.state.value.paymentMethod).isEqualTo(PaymentMethod.CASH)
        edited.onEvent(ManualExpenseEvent.AmountChanged("7"))
        edited.onEvent(ManualExpenseEvent.Save)
        assertThat(expenses.saved.single().second.categoryId).isNull()
    }

    private fun refusal(error: ManualExpenseError) = ManualExpenseException(error)
}
