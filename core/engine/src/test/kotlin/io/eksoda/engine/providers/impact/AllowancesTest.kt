package io.eksoda.engine.providers.impact

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import io.eksoda.engine.canonical.Line
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** [withAllowances]: line discounts from the receipt's allowances on a page without a column. */
class AllowancesTest {
    private fun line(number: Int, quantity: String?, price: String?, gross: String) = Line(
        lineNumber = number,
        description = "item $number",
        gross = BigDecimal(gross),
        quantity = quantity?.let(::BigDecimal),
        unitPrice = price?.let(::BigDecimal),
    )

    /** 2 × 5.00 paid 8.00 (2.00 off); 1 × 3.00 paid 3.00; 0.622 kg × 7.21 = 4.4846, paid 4.48. */
    private val lines = listOf(
        line(1, "2", "5.00", "8.00"),
        line(2, "1", "3.00", "3.00"),
        line(3, "0.622", "7.21", "4.48"),
        // 3 × 0.335 = 1.005, to the cent 1.01: a cent of rounding, not a discount.
        line(4, "3", "0.335", "1.00"),
    )

    private fun discounts(lines: List<Line>) =
        lines.map { it.discount?.toPlainString() to it.grossBeforeDiscount?.toPlainString() }

    @Test
    fun `allowances that are exactly the discounted lines' shortfall are split among them`() {
        val split = withAllowances(lines + line(5, "4", "2.50", "7.00"), BigDecimal("5.00"))
        assertThat(discounts(split)).containsExactly(
            "2.00" to "10.00",
            null to null,
            null to null,
            null to null,
            "3.00" to "10.00",
        )
        // The rest of each line is as parsed.
        assertThat(split[0].gross.toPlainString()).isEqualTo("8.00")
        assertThat(split[1]).isSameInstanceAs(lines[1])
    }

    @Test
    fun `a line without a quantity or a unit price is left out of the shortfall`() {
        val unpriced = lines + line(5, null, null, "6.00") + line(6, "1", null, "1.00")
        val split = withAllowances(unpriced, BigDecimal("2.00"))
        assertThat(split.map { it.discount?.toPlainString() })
            .containsExactly("2.00", null, null, null, null, null)
    }

    @Test
    fun `allowances that do not match the shortfall leave the lines as printed`() {
        for (allowances in listOf("1.99", "2.01", "0.00", "-2.00")) {
            assertThat(withAllowances(lines, BigDecimal(allowances)), name = allowances)
                .isSameInstanceAs(lines)
        }
        assertThat(withAllowances(lines, null)).isSameInstanceAs(lines)
    }

    @Test
    fun `a line paid more than its quantity times unit price stops the split`() {
        // Prices before VAT (1 × 10.00 net, 12.40 paid) would read as a negative shortfall.
        val net = lines + line(5, "1", "10.00", "12.40")
        assertThat(withAllowances(net, BigDecimal("2.00"))).isSameInstanceAs(net)
    }
}
