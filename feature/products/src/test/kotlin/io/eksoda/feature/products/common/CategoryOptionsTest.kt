package io.eksoda.feature.products.common

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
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

        assertThat(dairy.key).isEqualTo("γαλακτοκομικα")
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
        assertThat(initialIndex(categoryOptions(all), null, noneRow = true)).isEqualTo(0)
    }

    @Test
    fun theSelectedCategoryOpensInViewWithRowsAboveIt() {
        // 0 none, 1 own title, 2 coffee, 3 built-in title, 4 bakery, 5 dairy, 6 beverages.
        val options = categoryOptions(all)

        assertThat(initialIndex(options, beverages.category.id, noneRow = true)).isEqualTo(4)
        assertThat(initialIndex(options, coffee.category.id, noneRow = true)).isEqualTo(0)
    }

    @Test
    fun withoutTheNoneRowEveryRowIsOneHigher() {
        val options = categoryOptions(all)

        assertThat(initialIndex(options, beverages.category.id, noneRow = false)).isEqualTo(3)
    }

    @Test
    fun anUnknownSelectionOpensAtTheTop() {
        assertThat(initialIndex(categoryOptions(all), "gone", noneRow = true)).isEqualTo(0)
    }

    @Test
    fun aKnownCategoryIdStays() {
        val categories = all.map { it.category }

        assertThat(knownCategoryId("dairy", categories)).isEqualTo("dairy")
        assertThat(knownCategoryId(null, categories)).isNull()
    }

    @Test
    fun aCategoryNoLongerLoadedIsDropped() {
        assertThat(knownCategoryId("gone", all.map { it.category })).isNull()
    }

    @Test
    fun theIdStaysWhileTheCategoriesAreStillLoading() {
        assertThat(knownCategoryId("dairy", emptyList())).isEqualTo("dairy")
    }

    private fun named(id: String, name: String, system: Boolean) =
        NamedCategory(Category(id = id, name = name, slug = id, isSystem = system), name)
}
