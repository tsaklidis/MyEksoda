package io.eksoda.core.data.products

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.eksoda.core.database.entity.ManualExpenseItemEntity
import io.eksoda.core.database.entity.ProductEntity
import org.junit.Test

class ManualLinePricesTest {
    private fun line(quantityE4: Long, unit: String) = ManualExpenseItemEntity(
        id = "line",
        expenseId = "expense",
        lineNumber = 1,
        productId = "product",
        quantityE4 = quantityE4,
        unit = unit,
        amountMinor = 1_000,
        normalizedQuantityE6 = null,
        normalizedUnit = null,
        normalizedUnitPriceE4 = null,
        createdAt = 0,
        updatedAt = 0,
    )

    private fun product(packageQuantityE4: Long? = null, packageUnit: String? = null) =
        ProductEntity(
            id = "product",
            name = "Product",
            normalizedName = "product",
            packageQuantityE4 = packageQuantityE4,
            packageUnit = packageUnit,
            createdAt = 0,
            updatedAt = 0,
        )

    @Test
    fun `piece lines use the product package to normalize to a base unit`() {
        val priced = line(quantityE4 = 20_000, unit = "piece")
            .withPrices(product(packageQuantityE4 = 5_000_000, packageUnit = "g"))

        assertThat(priced.normalizedQuantityE6).isEqualTo(1_000_000L)
        assertThat(priced.normalizedUnit).isEqualTo("kg")
        assertThat(priced.normalizedUnitPriceE4).isEqualTo(100_000L)
    }

    @Test
    fun `missing packages and unknown units remain comparable without guessing a unit`() {
        val piece = line(quantityE4 = 20_000, unit = "piece").withPrices(product())
        assertThat(piece.normalizedQuantityE6).isEqualTo(2_000_000L)
        assertThat(piece.normalizedUnit).isEqualTo("piece")
        assertThat(piece.normalizedUnitPriceE4).isEqualTo(50_000L)

        val unknown = line(quantityE4 = 20_000, unit = "legacy-unit").withPrices(product())
        assertThat(unknown.normalizedQuantityE6).isEqualTo(2_000_000L)
        assertThat(unknown.normalizedUnit).isEqualTo("other")
        assertThat(unknown.normalizedUnitPriceE4).isEqualTo(50_000L)
    }

    @Test
    fun `zero normalized quantity has no unit price`() {
        val priced = line(quantityE4 = 0, unit = "kg").withPrices(product())

        assertThat(priced.normalizedQuantityE6).isEqualTo(0L)
        assertThat(priced.normalizedUnit).isEqualTo("kg")
        assertThat(priced.normalizedUnitPriceE4).isEqualTo(null)
    }
}
