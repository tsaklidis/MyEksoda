package io.eksoda.feature.scan

import assertk.assertThat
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

    private companion object {
        const val LINK = "https://receipts.example.gr/v/1"
    }
}
