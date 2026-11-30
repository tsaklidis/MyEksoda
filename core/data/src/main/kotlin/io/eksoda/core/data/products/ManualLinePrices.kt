package io.eksoda.core.data.products

import io.eksoda.core.data.imports.unitOf
import io.eksoda.core.data.util.Fixed
import io.eksoda.core.database.entity.ManualExpenseItemEntity
import io.eksoda.core.database.entity.ProductEntity
import io.eksoda.engine.classification.LineType
import io.eksoda.engine.products.PricedLine
import io.eksoda.engine.products.ProductPackage
import io.eksoda.engine.products.normalize

/**
 * A manual expense's line with its normalized quantity, unit and unit price for [product],
 * worked out like a receipt line's (`ReceiptItemEntity.withPrices`): the same rule, so its price
 * is comparable in the product's history. Worked out again whenever the line's product or its
 * package changes.
 */
internal fun ManualExpenseItemEntity.withPrices(product: ProductEntity): ManualExpenseItemEntity {
    val price = normalize(
        PricedLine(
            lineType = LineType.PRODUCT,
            quantity = Fixed.toDecimal(quantityE4, Fixed.E4),
            unit = unitOf(unit),
            grossAmount = Fixed.toDecimal(amountMinor, Fixed.MINOR),
        ),
        ProductPackage(
            Fixed.toDecimalOrNull(product.packageQuantityE4, Fixed.E4),
            product.packageUnit,
        ),
    )
    return copy(
        normalizedQuantityE6 = price?.let { Fixed.toLong(it.quantity, Fixed.E6) },
        normalizedUnit = price?.unit?.code,
        normalizedUnitPriceE4 = price?.unitPrice?.let { Fixed.toLong(it, Fixed.E4) },
    )
}
