package io.eksoda.feature.scan

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import org.junit.Test

/** How large pictures and PDF pages are made for the QR reader, and which pages are read. */
class QrBitmapsTest {
    @Test
    fun `a photo is read at the size it was before`() {
        // The longest side within 2048 pixels, whatever the photo's pixel count.
        assertThat(QrBitmaps.sampleSize(3264, 2448)).isEqualTo(2)
        assertThat(QrBitmaps.sampleSize(4032, 3024)).isEqualTo(2)
        assertThat(QrBitmaps.sampleSize(8000, 6000)).isEqualTo(4)
        assertThat(QrBitmaps.sampleSize(3840, 2160)).isEqualTo(2)
        assertThat(QrBitmaps.sampleSize(2048, 1536)).isEqualTo(1)
        assertThat(QrBitmaps.sampleSize(1600, 1200)).isEqualTo(1)
    }

    @Test
    fun `a long screenshot of a receipt is read whole`() {
        assertThat(QrBitmaps.sampleSize(1080, 6000)).isEqualTo(1)
        assertThat(QrBitmaps.sampleSize(1080, 2400)).isEqualTo(1)
        assertThat(QrBitmaps.sampleSize(6000, 1080)).isEqualTo(1)
        // Only when it is longer than the budget is it scaled, and then within it.
        val sample = QrBitmaps.sampleSize(1440, 12000)
        assertThat(sample).isEqualTo(2)
        assertThat((1440L / sample) * (12000L / sample)).isLessThanOrEqualTo(QrBitmaps.MAX_PIXELS)
    }

    @Test
    fun `a PDF page is drawn at four pixels a point, within the budget`() {
        // A4 fits at the full scale.
        assertThat(QrBitmaps.pageSize(595, 842)).isEqualTo(QrBitmaps.PixelSize(2380, 3368))
        // An 80 mm receipt roll three meters long is drawn smaller, keeping its shape.
        val roll = QrBitmaps.pageSize(227, 8500)
        assertThat(roll.width.toLong() * roll.height).isLessThanOrEqualTo(QrBitmaps.MAX_PIXELS)
        assertThat(roll.height / roll.width).isEqualTo(8500 / 227)
        // A page with no size still gives a bitmap.
        assertThat(QrBitmaps.pageSize(0, 0)).isEqualTo(QrBitmaps.PixelSize(1, 1))
    }

    @Test
    fun `the first two pages and the last are read, each once`() {
        assertThat(QrBitmaps.pagesToRead(0)).isEqualTo(emptyList())
        assertThat(QrBitmaps.pagesToRead(1)).isEqualTo(listOf(0))
        assertThat(QrBitmaps.pagesToRead(2)).isEqualTo(listOf(0, 1))
        assertThat(QrBitmaps.pagesToRead(3)).isEqualTo(listOf(0, 1, 2))
        assertThat(QrBitmaps.pagesToRead(40)).isEqualTo(listOf(0, 1, 39))
    }
}
