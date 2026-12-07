package io.eksoda.feature.scan.imports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import io.eksoda.core.data.repository.ImportRepository
import io.eksoda.core.model.ImportJob
import io.eksoda.core.model.ImportStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** All · Importing · Failed · Done. */
enum class ImportFilter(val status: ImportStatus?) {
    ALL(null),
    IMPORTING(ImportStatus.PENDING),
    FAILED(ImportStatus.FAILED),
    DONE(ImportStatus.COMPLETED),
}

sealed interface ImportListEvent {
    data class FilterChanged(val filter: ImportFilter) : ImportListEvent

    data class Retry(val jobId: String) : ImportListEvent

    /** Remove a failed import (the screen has asked the user to confirm). */
    data class Dismiss(val jobId: String) : ImportListEvent

    /** Open an import not done yet in the browser, to see which receipt it is (confirmed). */
    data class OpenLink(val jobId: String) : ImportListEvent
}

sealed interface ImportListEffect {
    data object RetryFailed : ImportListEffect

    data object DismissFailed : ImportListEffect

    /** Open the receipt link in a Custom Tab. The link is a credential: never log or share it. */
    class OpenLink(val link: String) : ImportListEffect {
        override fun toString(): String = "OpenLink(<link>)"
    }

    /** Imported (its receipt is in the list) or removed while the user confirmed: no link now. */
    data object LinkGone : ImportListEffect

    /** The link could not be read from the database. */
    data object OpenFailed : ImportListEffect
}

/**
 * The local import jobs, paged and filtered by status in the query. Room updates the list when
 * a job changes, so nothing polls.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ImportListViewModel @Inject constructor(private val receipts: ImportRepository) :
    ViewModel() {
    private val _filter = MutableStateFlow(ImportFilter.ALL)
    val filter: StateFlow<ImportFilter> = _filter.asStateFlow()

    val items: Flow<PagingData<ImportJob>> = _filter
        .flatMapLatest { receipts.getImportJobs(it.status) }
        .cachedIn(viewModelScope)

    private val _effects = Channel<ImportListEffect>(Channel.BUFFERED)
    val effects: Flow<ImportListEffect> = _effects.receiveAsFlow()

    fun onEvent(event: ImportListEvent) {
        when (event) {
            is ImportListEvent.FilterChanged -> _filter.value = event.filter

            is ImportListEvent.Retry -> viewModelScope.launch {
                if (receipts.retryImport(event.jobId).isFailure) {
                    _effects.send(ImportListEffect.RetryFailed)
                }
            }

            is ImportListEvent.Dismiss -> viewModelScope.launch {
                if (receipts.dismissImport(event.jobId).isFailure) {
                    _effects.send(ImportListEffect.DismissFailed)
                }
            }

            is ImportListEvent.OpenLink -> viewModelScope.launch {
                val effect = runCatching { receipts.pendingImportLink(event.jobId) }.fold(
                    onSuccess = { link ->
                        link?.let(ImportListEffect::OpenLink) ?: ImportListEffect.LinkGone
                    },
                    onFailure = { ImportListEffect.OpenFailed },
                )
                _effects.send(effect)
            }
        }
    }
}
