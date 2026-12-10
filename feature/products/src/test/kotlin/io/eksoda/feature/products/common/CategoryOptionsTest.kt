package io.eksoda.feature.products.common

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.eksoda.core.model.Category
import org.junit.Test

class CategoryOptionsTest {
    private val dairy = named("dairy", "Γαλακτοκομικά", system = true)
    private val bakery = named("bakery", "Αρτοποιείο", system = true)
    private val beverages = named("beverages", "Ποτά", system = true)
    private val coffee = named("own-coffee", "Καφές γραφείου", system = false)
    private val all = listOf(dairy, coffee, beverages, bakery)

    @Test
    fun noQuerySplitsOwnFromBuiltInEachByName() {
        val options = categoryOptions(all, "")

        assertThat(options.own).containsExactly(coffee)
        assertThat(options.system).containsExactly(bakery, dairy, beverages)
        assertThat(options.isEmpty).isFalse()
    }

    @Test
    fun theQueryIgnoresAccentsAndCase() {
        val options = categoryOptions(all, "ΓΑΛΑ")

        assertThat(options.own).isEmpty()
        assertThat(options.system).containsExactly(dairy)
    }

    @Test
    fun theQueryMatchesInsideTheName() {
        assertThat(categoryOptions(all, "γραφει").own).containsExactly(coffee)
    }

    @Test
    fun aQueryWithNoMatchIsEmpty() {
        assertThat(categoryOptions(all, "zzz").isEmpty).isTrue()
    }

    @Test
    fun noSelectionOpensAtTheTop() {
        assertThat(initialIndex(categoryOptions(all, ""), null)).isEqualTo(0)
    }

    @Test
    fun theSelectedCategoryOpensInViewWithRowsAboveIt() {
        // 0 none, 1 own title, 2 coffee, 3 built-in title, 4 bakery, 5 dairy, 6 beverages.
        val options = categoryOptions(all, "")

        assertThat(initialIndex(options, beverages.category.id)).isEqualTo(4)
        assertThat(initialIndex(options, coffee.category.id)).isEqualTo(0)
    }

    @Test
    fun anUnknownSelectionOpensAtTheTop() {
        assertThat(initialIndex(categoryOptions(all, ""), "gone")).isEqualTo(0)
    }

    private fun named(id: String, name: String, system: Boolean) =
        NamedCategory(Category(id = id, name = name, slug = id, isSystem = system), name)
}
