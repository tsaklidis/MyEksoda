package io.eksoda.feature.scan

import kotlin.math.sqrt

/**
 * How large a picture or a PDF page is made for the QR reader, and which pages are read.
 *
 * A photo keeps the size it always had: its longest side within [MAX_SIDE]. A long picture (a
 * screenshot of a receipt as a shop's app shows it, twice as long as it is wide or more) is
 * limited by its pixels instead, [MAX_PIXELS]: its code keeps its size however long the receipt
 * is, where a 2048-pixel side would have read a 1080x6000 screenshot at a quarter, its code too
 * small. A PDF page is drawn within the same pixel budget.
 */
internal object QrBitmaps {
    /** A photo's longest side: large enough for a receipt's code in a photo of the receipt. */
    const val MAX_SIDE = 2048

    /** About 8 megapixels: 32 MB as ARGB_8888, the reader's format. */
    const val MAX_PIXELS = 8L * 1024 * 1024

    /** A picture this many times as long as it is wide, or more, is a long one. */
    const val LONG_ASPECT = 2

    /**
     * Pixels per PDF point (1/72 inch): 288 dpi, four pixels a module or more for a receipt's code
     * printed 2 cm wide. A whole A4 page at this scale fits [MAX_PIXELS].
     */
    const val PDF_SCALE = 4.0

    /** The pages read: an e-receipt's code is on its first page, an invoice's on its last. */
    const val FIRST_PAGES = 2

    /** The power-of-two `inSampleSize` that brings a picture within its limit. */
    fun sampleSize(width: Int, height: Int): Int {
        val long = maxOf(width, height).toLong() >= LONG_ASPECT.toLong() * minOf(width, height)
        var sample = 1
        while (
            if (long) {
                (width.toLong() / sample) * (height.toLong() / sample) > MAX_PIXELS
            } else {
                maxOf(width, height) / sample > MAX_SIDE
            }
        ) {
            sample *= 2
        }
        return sample
    }

    /** A PDF page of [width] by [height] points, at [PDF_SCALE] or less, within [MAX_PIXELS]. */
    fun pageSize(width: Int, height: Int): PixelSize {
        val points = width.toDouble() * height
        val scale = if (points <= 0) PDF_SCALE else minOf(PDF_SCALE, sqrt(MAX_PIXELS / points))
        return PixelSize(
            width = (width * scale).toInt().coerceAtLeast(1),
            height = (height * scale).toInt().coerceAtLeast(1),
        )
    }

    /** The pages of a [count]-page PDF that are read, in order: [FIRST_PAGES] and the last. */
    fun pagesToRead(count: Int): List<Int> =
        ((0 until minOf(count, FIRST_PAGES)) + (count - 1)).filter { it >= 0 }.distinct()

    data class PixelSize(val width: Int, val height: Int)
}
