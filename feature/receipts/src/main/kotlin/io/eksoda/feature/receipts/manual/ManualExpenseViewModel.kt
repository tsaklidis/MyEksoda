package io.eksoda.feature.receipts.manual

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.eksoda.core.data.repository.CatalogRepository
import io.eksoda.core.data.repository.ManualExpenseRepository
import io.eksoda.core.data.repository.ReceiptOptionsRepository
import io.eksoda.core.model.Category
import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.ManualExpenseDraft
import io.eksoda.core.model.ManualExpenseError
import io.eksoda.core.model.ManualExpenseException
import io.eksoda.core.model.ManualLineDraft
import io.eksoda.core.model.Option
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.ui.text.parseMoneyInput
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import javax.inject.Inject

/** What the text fields start with: the expense being edited, else empty. */
data class ManualExpenseText(
    val amount: String = "",
    val description: String = "",
    val note: String = "",
)

data class ManualExpenseUiState(
    val loading: Boolean = true,
    /** An expense that exists is being changed (else a new one is entered). */
    val editing: Boolean = false,
    /** The expense being edited is gone (deleted here or by another phone). */
    val missing: Boolean = false,
    val today: LocalDate? = null,
    val currency: String = DEFAULT_CURRENCY,
    /** Set once loaded; the screen keeps the texts from then on. */
    val text: ManualExpenseText? = null,
    val date: LocalDate? = null,
    val paymentMethod: PaymentMethod? = ManualExpense.DEFAULT_PAYMENT_METHOD,
    val categoryId: String? = null,
    val categories: List<Category> = emptyList(),
    /** One of the household's shops, or none. */
    val merchantId: String? = null,
    val merchants: List<Option> = emptyList(),
    /** The products bought (a paper receipt's lines); with any, the amount is their sum. */
    val lines: List<ManualLineDraft> = emptyList(),
    /** Products matching what is typed in the line dialog. */
    val productSuggestions: List<Option> = emptyList(),
    val saving: Boolean = false,
    /** Why the last Save was refused; cleared when the field it is about changes. */
    val error: ManualExpenseError? = null,
) {
    val paymentMethods: List<PaymentMethod> get() = ManualExpense.PAYMENT_METHODS

    /** The lines' sum, which the expense is when it has lines; null without lines. */
    val linesTotal: BigDecimal?
        get() = lines.takeIf { it.isNotEmpty() }
            ?.fold(BigDecimal.ZERO) { sum, line -> sum + line.amount }
}

sealed interface ManualExpenseEvent {
    data class AmountChanged(val text: String) : ManualExpenseEvent

    data class DescriptionChanged(val text: String) : ManualExpenseEvent

    data class NoteChanged(val text: String) : ManualExpenseEvent

    data class DateChanged(val date: LocalDate) : ManualExpenseEvent

    data class PaymentMethodChanged(val method: PaymentMethod) : ManualExpenseEvent

    data class CategoryChanged(val categoryId: String?) : ManualExpenseEvent

    data class MerchantChanged(val merchantId: String?) : ManualExpenseEvent

    /** The line dialog's text, for product suggestions. */
    data class ProductSearched(val query: String) : ManualExpenseEvent

    data class LineAdded(val line: ManualLineDraft) : ManualExpenseEvent

    data class LineRemoved(val index: Int) : ManualExpenseEvent

    data object Save : ManualExpenseEvent

    /** After the user confirmed. */
    data object Delete : ManualExpenseEvent
}

sealed interface ManualExpenseEffect {
    /** Saved: the screen closes. */
    data object Saved : ManualExpenseEffect

    data object Deleted : ManualExpenseEffect

    /** The database refused it (not a problem with what was typed): shown, the form stays. */
    data object Failed : ManualExpenseEffect
}

/**
 * Entering an expense without a receipt (or from a paper receipt without a QR code), or changing
 * one ([EXPENSE_ID] in the destination). The texts are typed in the screen and sent here (again
 * after the process was recreated: the screen restores them); the day, payment method,
 * category, shop and lines chosen are kept in [handle] (KeptChoices.kt), so they survive it too.
 * The rules are core:engine's, applied by the repository on Save, so a refusal comes back as a
 * [ManualExpenseError] next to its field.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class ManualExpenseViewModel @Inject constructor(
    private val handle: SavedStateHandle,
    private val expenses: ManualExpenseRepository,
    catalog: CatalogRepository,
    options: ReceiptOptionsRepository,
) : ViewModel() {
    private val expenseId: String? = handle[EXPENSE_ID]
    private val form = MutableStateFlow(ManualExpenseUiState(editing = expenseId != null))
    private val productQuery = MutableStateFlow("")

    // The texts as typed, sent by the screen; read on Save.
    private var amountText = ""
    private var descriptionText = ""
    private var noteText = ""

    private val _effects = Channel<ManualExpenseEffect>(Channel.BUFFERED)
    val effects: Flow<ManualExpenseEffect> = _effects.receiveAsFlow()

    /** A newer query cancels an older one; a blank one is never searched. */
    private val suggestions: Flow<List<Option>> = productQuery
        .debounce { if (it.isBlank()) 0L else PRODUCT_DEBOUNCE_MS }
        .distinctUntilChanged()
        .mapLatest { text ->
            if (text.isBlank()) {
                emptyList()
            } else {
                runCatching { options.searchProducts(text) }.getOrDefault(emptyList())
            }
        }

    val state: StateFlow<ManualExpenseUiState> = combine(
        form,
        catalog.getCategoryList().onStart { emit(emptyList()) }.catch { emit(emptyList()) },
        options.merchantOptions().onStart { emit(emptyList()) }.catch { emit(emptyList()) },
        suggestions.onStart { emit(emptyList()) },
    ) { current, categories, merchants, products ->
        current.copy(categories = categories, merchants = merchants, productSuggestions = products)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), form.value)

    init {
        viewModelScope.launch {
            val today = runCatching { expenses.today() }.getOrElse { LocalDate.now() }
            val currency = runCatching { expenses.currency() }.getOrDefault(DEFAULT_CURRENCY)
            form.update { it.copy(today = today, currency = currency) }
            if (expenseId == null) {
                form.update {
                    it.copy(loading = false, text = ManualExpenseText(), date = today).withChoices()
                }
            } else {
                expenses.getExpense(expenseId).catch { emit(null) }.collect(::onLoaded)
            }
        }
    }

    /** The first copy fills the form; a later one changes nothing but its disappearance. */
    private fun onLoaded(expense: ManualExpense?) {
        if (expense == null) {
            form.update { it.copy(loading = false, missing = true) }
            return
        }
        if (form.value.text != null) return
        amountText = expense.amount.amount.toPlainString()
        descriptionText = expense.description
        noteText = expense.note
        form.update {
            it.copy(
                loading = false,
                missing = false,
                text = ManualExpenseText(amountText, descriptionText, noteText),
                currency = expense.amount.currency,
                date = expense.date,
                paymentMethod = expense.paymentMethod.takeIf { method ->
                    method in ManualExpense.PAYMENT_METHODS
                },
                categoryId = expense.category?.id,
                merchantId = expense.merchant?.id,
                lines = expense.lines.map { line ->
                    ManualLineDraft(
                        productId = line.productId,
                        name = line.productName,
                        quantity = line.quantity,
                        unit = line.unit,
                        amount = line.amount.amount,
                    )
                },
            ).withChoices()
        }
    }

    /** What the user chose before the process was recreated, over the defaults or the copy. */
    private fun ManualExpenseUiState.withChoices(): ManualExpenseUiState = copy(
        date = handle.get<String>(CHOSEN_DATE)?.let(LocalDate::parse) ?: date,
        paymentMethod = handle.get<String>(CHOSEN_METHOD)?.let(PaymentMethod::fromCode)
            ?: paymentMethod,
        categoryId = handle.keptId(CHOSEN_CATEGORY, categoryId),
        merchantId = handle.keptId(CHOSEN_MERCHANT, merchantId),
        lines = handle.keptLines(lines),
    )

    fun onEvent(event: ManualExpenseEvent) {
        when (event) {
            is ManualExpenseEvent.AmountChanged -> {
                amountText = event.text
                clearError(AMOUNT_ERRORS)
            }

            is ManualExpenseEvent.DescriptionChanged -> descriptionText = event.text

            is ManualExpenseEvent.NoteChanged -> noteText = event.text

            is ManualExpenseEvent.DateChanged -> {
                handle[CHOSEN_DATE] = event.date.toString()
                form.update { it.copy(date = event.date) }
                clearError(setOf(ManualExpenseError.DATE_IN_FUTURE))
            }

            is ManualExpenseEvent.PaymentMethodChanged -> {
                handle[CHOSEN_METHOD] = event.method.code
                form.update { it.copy(paymentMethod = event.method) }
                clearError(setOf(ManualExpenseError.PAYMENT_METHOD))
            }

            is ManualExpenseEvent.CategoryChanged -> {
                handle[CHOSEN_CATEGORY] = event.categoryId.orEmpty()
                form.update { it.copy(categoryId = event.categoryId) }
                clearError(setOf(ManualExpenseError.CATEGORY_NOT_FOUND))
            }

            is ManualExpenseEvent.MerchantChanged -> {
                handle[CHOSEN_MERCHANT] = event.merchantId.orEmpty()
                form.update { it.copy(merchantId = event.merchantId) }
                clearError(setOf(ManualExpenseError.MERCHANT_NOT_FOUND))
            }

            is ManualExpenseEvent.ProductSearched -> productQuery.value = event.query

            is ManualExpenseEvent.LineAdded -> changeLines { it + event.line }

            is ManualExpenseEvent.LineRemoved ->
                changeLines { lines -> lines.filterIndexed { index, _ -> index != event.index } }

            ManualExpenseEvent.Save -> save()

            ManualExpenseEvent.Delete -> delete()
        }
    }

    private fun changeLines(change: (List<ManualLineDraft>) -> List<ManualLineDraft>) {
        val lines = change(form.value.lines)
        handle.keepLines(lines)
        form.update { it.copy(lines = lines) }
        clearError(LINE_ERRORS + AMOUNT_ERRORS)
    }

    private fun clearError(errors: Set<ManualExpenseError>) {
        form.update { if (it.error in errors) it.copy(error = null) else it }
    }

    private fun save() {
        val current = form.value
        val date = current.date
        if (current.saving || current.text == null || date == null) return
        // With lines, the amount is their sum (the repository works it out): nothing to read.
        val amount = current.linesTotal ?: parseMoneyInput(amountText) ?: return refuse(
            if (amountText.isBlank()) {
                ManualExpenseError.AMOUNT_MISSING
            } else {
                ManualExpenseError.AMOUNT_UNREADABLE
            },
        )
        val method = current.paymentMethod ?: return refuse(ManualExpenseError.PAYMENT_METHOD)
        form.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val draft = ManualExpenseDraft(
                amount = amount,
                date = date,
                paymentMethod = method,
                categoryId = current.categoryId,
                description = descriptionText,
                note = noteText,
                merchantId = current.merchantId,
                lines = current.lines,
            )
            expenses.save(expenseId, draft)
                .onSuccess {
                    form.update { state -> state.copy(saving = false) }
                    _effects.send(ManualExpenseEffect.Saved)
                }
                .onFailure { failure ->
                    val error = (failure as? ManualExpenseException)?.error
                    form.update {
                        it.copy(
                            saving = false,
                            error = error,
                            missing = error == ManualExpenseError.NOT_FOUND,
                        )
                    }
                    if (error == null) _effects.send(ManualExpenseEffect.Failed)
                }
        }
    }

    /** What was typed cannot be an expense: said next to its field, nothing is sent. */
    private fun refuse(error: ManualExpenseError) {
        form.update { it.copy(error = error) }
    }

    private fun delete() {
        val id = expenseId ?: return
        viewModelScope.launch {
            val result = expenses.delete(id)
            _effects.send(
                if (result.isSuccess) ManualExpenseEffect.Deleted else ManualExpenseEffect.Failed,
            )
        }
    }

    companion object {
        /** The destination's argument: the expense to change; absent for a new one. */
        const val EXPENSE_ID = "expenseId"
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val PRODUCT_DEBOUNCE_MS = 200L

        private val AMOUNT_ERRORS = setOf(
            ManualExpenseError.AMOUNT_MISSING,
            ManualExpenseError.AMOUNT_UNREADABLE,
            ManualExpenseError.AMOUNT_NOT_POSITIVE,
            ManualExpenseError.AMOUNT_TOO_PRECISE,
            ManualExpenseError.AMOUNT_TOO_LARGE,
        )

        /** Refusals about the lines, said under them. */
        val LINE_ERRORS = setOf(
            ManualExpenseError.TOO_MANY_LINES,
            ManualExpenseError.LINE_QUANTITY,
            ManualExpenseError.LINE_UNIT,
            ManualExpenseError.LINE_AMOUNT,
            ManualExpenseError.PRODUCT_NOT_FOUND,
        )
    }
}

private const val DEFAULT_CURRENCY = "EUR"
