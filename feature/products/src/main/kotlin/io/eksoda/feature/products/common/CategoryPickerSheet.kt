package io.eksoda.feature.products.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.Category
import io.eksoda.core.ui.text.categoryName
import io.eksoda.core.ui.text.searchKey
import io.eksoda.feature.products.R

/** A category with its shown (translated) name. */
internal data class NamedCategory(val category: Category, val name: String)

/** The picker's rows: the household's own categories, then the built-in ones, each by name. */
internal data class CategoryOptions(val own: List<NamedCategory>, val system: List<NamedCategory>) {
    val isEmpty: Boolean get() = own.isEmpty() && system.isEmpty()
}

/**
 * The categories whose name contains [query] (accents and case ignored, so "γαλα" finds
 * "Γαλακτοκομικά"), split into the household's own and the built-in ones, each sorted by name.
 */
internal fun categoryOptions(categories: List<NamedCategory>, query: String): CategoryOptions {
    val key = searchKey(query)
    val (system, own) = categories
        .filter { key.isEmpty() || searchKey(it.name).contains(key) }
        .sortedBy { searchKey(it.name) }
        .partition { it.category.isSystem }
    return CategoryOptions(own = own, system = system)
}

/**
 * The chosen category as a form field: its tile and name; a tap opens [CategoryPickerSheet].
 */
@Composable
internal fun CategoryField(label: String, category: Category?, onClick: () -> Unit) {
    val colors = EksodaTheme.colors
    val shape = RoundedCornerShape(12.dp)
    val change = stringResource(R.string.change)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.line, shape)
            .clickable(role = Role.Button, onClickLabel = change, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CategoryBadge(category?.slug)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.ink2,
            )
            Text(
                text = categoryLabel(category),
                style = MaterialTheme.typography.bodyLarge,
                color = if (category == null) colors.ink2 else colors.ink,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.ink2,
        )
    }
}

/**
 * Pick one category, or none: a search field over a list of the household's categories and the
 * built-in ones, each with its icon tile. The current one is marked and in view when it opens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategoryPickerSheet(
    title: String,
    categories: List<Category>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by rememberSaveable { mutableStateOf("") }
    val named = categories.map { NamedCategory(it, categoryName(it)) }
    val options = remember(named, query) { categoryOptions(named, query) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = remember { initialIndex(options, selectedId) },
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(SHEET_HEIGHT)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .semantics { heading() },
            )
            PickerSearchField(
                query = query,
                onChange = { query = it },
                placeholder = stringResource(R.string.categories_search),
            )
            LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                if (query.isBlank()) {
                    item(key = NONE_KEY) {
                        val none = stringResource(R.string.category_none)
                        CategoryOption(null, none, selectedId == null) { onSelect(null) }
                    }
                }
                section(R.string.categories_own, OWN_KEY, options.own, selectedId, onSelect)
                section(R.string.categories_system, SYSTEM_KEY, options.system, selectedId) {
                    onSelect(it)
                }
                if (options.isEmpty) {
                    item(key = EMPTY_KEY) {
                        Text(
                            text = stringResource(R.string.categories_no_match),
                            style = MaterialTheme.typography.bodyMedium,
                            color = EksodaTheme.colors.ink2,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun LazyListScope.section(
    title: Int,
    key: String,
    rows: List<NamedCategory>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = key) {
        Text(
            text = stringResource(title),
            style = MaterialTheme.typography.labelLarge,
            color = EksodaTheme.colors.ink2,
            modifier = Modifier
                .padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
        )
    }
    items(rows, key = { it.category.id }) { row ->
        val selected = row.category.id == selectedId
        CategoryOption(row.category, row.name, selected) { onSelect(row.category.id) }
    }
}

@Composable
private fun CategoryOption(
    category: Category?,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = EksodaTheme.colors
    ListItem(
        headlineContent = { Text(name) },
        leadingContent = { CategoryBadge(category?.slug) },
        trailingContent = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = null, tint = colors.compare) }
        } else {
            null
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .then(
                if (selected) {
                    Modifier.background(colors.compareTint, RoundedCornerShape(12.dp))
                } else {
                    Modifier
                },
            )
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick),
    )
}

/**
 * The list row to open at: a little above the selected category so the rows before it show
 * too (rows: "No category", then a title and the rows of each nonempty section).
 */
internal fun initialIndex(options: CategoryOptions, selectedId: String?): Int {
    if (selectedId == null) return 0
    var index = 1
    for (rows in listOf(options.own, options.system)) {
        if (rows.isEmpty()) continue
        index++
        val at = rows.indexOfFirst { it.category.id == selectedId }
        if (at >= 0) return (index + at - ROWS_ABOVE_SELECTED).coerceAtLeast(0)
        index += rows.size
    }
    return 0
}

private const val SHEET_HEIGHT = 0.9f
private const val ROWS_ABOVE_SELECTED = 2
private const val NONE_KEY = "none"
private const val OWN_KEY = "own"
private const val SYSTEM_KEY = "system"
private const val EMPTY_KEY = "empty"
