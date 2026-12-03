package io.eksoda.feature.scan

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import org.junit.Test

/** Which of the codes in a picture or a page is the receipt's. */
class ReceiptLinksTest {
    @Test
    fun `a receipt link is picked over a shop's other codes printed before it`() {
        val codes = listOf("LIDLPLUS:4012345678901", "http://shop.example.gr/app", " $LINK\n")
        assertThat(ReceiptLinks.receiptCode(codes)).isEqualTo(LINK)
    }

    @Test
    fun `with no link the first code is kept, so it is told it is not a receipt`() {
        assertThat(ReceiptLinks.receiptCode(listOf("WIFI:S:home;;", "LIDLPLUS:1")))
            .isEqualTo("WIFI:S:home;;")
        assertThat(ReceiptLinks.receiptCode(emptyList())).isNull()
    }

    @Test
    fun `sources are read in order only until one gives a link`() {
        val read = mutableListOf<Int>()
        val codes = listOf(null, "  ", "LIDLPLUS:1", " $LINK", "https://other.example.gr/v/2")
        val code = ReceiptLinks.receiptCode(codes.indices) { index ->
            read += index
            codes[index]
        }
        assertThat(code).isEqualTo(LINK)
        assertThat(read).containsExactly(0, 1, 2, 3)
    }

    @Test
    fun `with no link from any source the first other code is kept, a blank one is none`() {
        val codes = listOf("\n", null, " LIDLPLUS:1 ", "WIFI:S:home;;")
        assertThat(ReceiptLinks.receiptCode(codes) { it }).isEqualTo("LIDLPLUS:1")
        assertThat(ReceiptLinks.receiptCode(listOf(" ", null)) { it }).isNull()
    }

    private companion object {
        const val LINK = "https://receipts.example.gr/v/1"
    }
}
