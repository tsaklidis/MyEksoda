package io.eksoda.feature.receipts.manual

import androidx.lifecycle.SavedStateHandle
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.ManualExpenseException
import io.eksoda.core.model.ManualExpenseLine
import io.eksoda.core.model.ManualLineDraft
import io.eksoda.core.model.Merchant
import io.eksoda.core.model.Money
import io.eksoda.core.model.Option
import io.eksoda.core.testing.FakeCatalogRepository
import io.eksoda.core.testing.FakeManualExpenseRepository
import io.eksoda.core.testing.FakeReceiptOptionsRepository
import io.eksoda.core.testing.MainDispatcherRule
import io.eksoda.core.testing.keepCollecting
import io.eksoda.core.testing.testManualExpense
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.math.BigDecimal
import kotlin.time.Duration.Companion.milliseconds

/** A paper receipt without a QR code in the form: its shop and its lines. */
@OptIn(ExperimentalCoroutinesApi::class)
class ManualExpenseLinesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val expenses = FakeManualExpenseRepository()
    private val catalog = FakeCatalogRepository()
    private val options = FakeReceiptOptionsRepository().apply {
        merchants.value = listOf(Option("m1", "Λαϊκή"))
        products = listOf(Option("p1", "Γάλα"), Option("p2", "Ψωμί"))
    }
    private val milk = ManualLineDraft("p1", "Γάλα", BigDecimal("2"), "piece", BigDecimal("2.40"))
    private val bread = ManualLineDraft(null, "Ψωμί", BigDecimal.ONE, "piece", BigDecimal("1.10"))

    private fun viewModel(id: String? = null, saved: Map<String, Any?> = emptyMap()) =
        ManualExpenseViewModel(
            SavedStateHandle(saved + if (id == null) emptyMap() else mapOf("expenseId" to id)),
            expenses,
            catalog,
            options,
        )

    @Test
    fun `a paper receipt's shop and lines are saved, and the lines are the amount`() = runTest {
        val viewModel = viewModel()
        keepCollecting(viewModel.state)
        assertThat(viewModel.state.value.merchants).containsExactly(Option("m1", "Λαϊκή"))
        assertThat(viewModel.state.value.linesTotal).isNull()
        viewModel.onEvent(ManualExpenseEvent.MerchantChanged("m1"))
        val cheese = ManualLineDraft(null, "Φέτα", BigDecimal("0.4"), "kg", BigDecimal("4.00"))
        viewModel.onEvent(ManualExpenseEvent.LineAdded(milk))
        viewModel.onEvent(ManualExpenseEvent.LineAdded(bread))
        viewModel.onEvent(ManualExpenseEvent.LineAdded(cheese))
        viewModel.onEvent(ManualExpenseEvent.LineRemoved(1))
        assertThat(viewModel.state.value.lines).containsExactly(milk, cheese)
        assertThat(viewModel.state.value.linesTotal).isEqualTo(BigDecimal("6.40"))

        // Nothing typed in the amount: the lines are it.
        viewModel.onEvent(ManualExpenseEvent.Save)
        val saved = expenses.saved.single().second
        assertThat(saved.merchantId).isEqualTo("m1")
        assertThat(saved.lines).containsExactly(milk, cheese)
        assertThat(saved.amount).isEqualTo(BigDecimal("6.40"))
    }

    @Test
    fun `the line dialog suggests products as they are typed, never for blank text`() = runTest {
        val viewModel = viewModel()
        keepCollecting(viewModel.state)
        viewModel.onEvent(ManualExpenseEvent.ProductSearched("γάλ"))
        advanceTimeBy(PRODUCT_PAUSE + 1.milliseconds)
        assertThat(viewModel.state.value.productSuggestions.map { it.id }).containsExactly("p1")
        viewModel.onEvent(ManualExpenseEvent.ProductSearched(" "))
        advanceTimeBy(1.milliseconds)
        assertThat(viewModel.state.value.productSuggestions).isEqualTo(emptyList())
        assertThat(options.searches).containsExactly("γάλ")
    }

    @Test
    fun `a line refusal is said under the lines, and changing them clears it`() = runTest {
        val viewModel = viewModel()
        keepCollecting(viewModel.state)
        viewModel.onEvent(
            ManualExpenseEvent.LineAdded(
                ManualLineDraft("gone", "X", BigDecimal.ONE, "piece", BigDecimal.ONE),
            ),
        )
        expenses.failNext("save", error = refusal(ManualExpenseError.PRODUCT_NOT_FOUND))
        viewModel.onEvent(ManualExpenseEvent.Save)
        assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.PRODUCT_NOT_FOUND)
        viewModel.onEvent(ManualExpenseEvent.LineRemoved(0))
        assertThat(viewModel.state.value.error).isNull()
        expenses.failNext("save", error = refusal(ManualExpenseError.MERCHANT_NOT_FOUND))
        viewModel.onEvent(ManualExpenseEvent.AmountChanged("3"))
        viewModel.onEvent(ManualExpenseEvent.Save)
        assertThat(viewModel.state.value.error).isEqualTo(ManualExpenseError.MERCHANT_NOT_FOUND)
        viewModel.onEvent(ManualExpenseEvent.MerchantChanged(null))
        assertThat(viewModel.state.value.error).isNull()
    }

    @Test
    fun `an expense's shop and lines fill the form, and the lines kept win after a restart`() =
        runTest {
            expenses.expenses.value = mapOf("e1" to withMilk())
            val handle = SavedStateHandle(mapOf("expenseId" to "e1"))
            val edited = ManualExpenseViewModel(handle, expenses, catalog, options)
            keepCollecting(edited.state)
            assertThat(edited.state.value.merchantId).isEqualTo("m1")
            assertThat(edited.state.value.lines).containsExactly(milk)

            edited.onEvent(ManualExpenseEvent.LineAdded(bread))
            edited.onEvent(ManualExpenseEvent.MerchantChanged(null))
            val kept = handle.keys().associateWith { handle.get<Any>(it) }
            val restored = viewModel("e1", saved = kept)
            keepCollecting(restored.state)
            assertThat(restored.state.value.lines).containsExactly(milk, bread)
            assertThat(restored.state.value.merchantId).isNull()

            // What was kept but cannot be read is not used.
            val unreadable = kept + ("chosenLineAmounts" to arrayListOf("x", "y"))
            val broken = viewModel("e1", saved = unreadable)
            keepCollecting(broken.state)
            assertThat(broken.state.value.lines).containsExactly(milk)
            val uneven = viewModel("e1", saved = kept + ("chosenLineNames" to arrayListOf("a")))
            keepCollecting(uneven.state)
            assertThat(uneven.state.value.lines).containsExactly(milk)
        }

    /** An expense at the shop m1 with two liters of milk. */
    private fun withMilk() = testManualExpense("e1").copy(
        merchant = Merchant("m1", "Λαϊκή"),
        lines = listOf(
            ManualExpenseLine(
                id = "l1",
                productId = "p1",
                productName = "Γάλα",
                quantity = BigDecimal("2"),
                unit = "piece",
                amount = Money(BigDecimal("2.40"), "EUR"),
            ),
        ),
    )

    private fun refusal(error: ManualExpenseError) = ManualExpenseException(error)

    private companion object {
        val PRODUCT_PAUSE = 200.milliseconds
    }
}
