package io.eksoda.core.ui.text

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.startsWith
import io.eksoda.core.model.Money
import org.junit.Test
import java.math.BigDecimal
import java.util.Locale

class FormatAmountTest {
    private val greek = Locale.forLanguageTag("el-GR")

    @Test
    fun `a unit price with more places rounds half up to cents, as the statistics do`() {
        // Half-even would give 9,94 here, while Product detail shows 9,95.
        assertThat(formatAmount(BigDecimal("9.9450"), greek)).isEqualTo("9,95")
        assertThat(formatAmount(BigDecimal("9.9449"), greek)).isEqualTo("9,94")
        // The space before € depends on the JDK's locale data.
        assertThat(formatMoney(Money(BigDecimal("9.9450"), "EUR"), greek)).startsWith("9,95")
    }

    @Test
    fun `a rise of at least double reads as a multiple, never as thousands of percent`() {
        // 2632% would print as "2.632%" in Greek, a small decimal to a Greek reader.
        assertThat(formatMultiple(BigDecimal("2632.00"), greek)).isEqualTo("27,3")
        assertThat(formatMultiple(BigDecimal("100.00"), greek)).isEqualTo("2")
        assertThat(formatMultiple(BigDecimal("150.00"), Locale.US)).isEqualTo("2.5")
        // No thousands separator either, for the rare huge rise.
        assertThat(formatMultiple(BigDecimal("123400"), greek)).isEqualTo("1235")
    }

    @Test
    fun `below double, and for a fall, the percentage stays`() {
        assertThat(formatMultiple(BigDecimal("99.99"), greek)).isNull()
        assertThat(formatMultiple(BigDecimal("-60.00"), greek)).isNull()
        assertThat(formatPercent(BigDecimal("99.99"), greek, decimals = 0)).isEqualTo("100%")
    }

    @Test
    fun `a percentage in the thousands is never grouped into a decimal-looking number`() {
        // A budget used 2632% (€263 of €10), or a month far above the average.
        assertThat(formatPercent(BigDecimal("2632"), greek, decimals = 0)).isEqualTo("2632%")
        assertThat(formatPercent(BigDecimal("2632.04"), greek)).isEqualTo("2632,0%")
        assertThat(formatPercent(BigDecimal("2632.04"), Locale.US)).isEqualTo("2632.0%")
    }

    @Test
    fun `negative money has a true minus sign`() {
        assertThat(formatMoney(Money(BigDecimal("1.20"), "EUR"), greek, negative = true))
            .startsWith("−1,20")
    }
}
