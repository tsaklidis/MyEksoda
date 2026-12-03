package io.eksoda.feature.scan

import kotlin.math.sqrt

/**
 * How large a picture or a PDF page is made for the QR reader, and which pages are read.
 *
 * A photo keeps the size it always had: its longest side within [MAX_SIDE]. A long picture (a
 * screenshot of a receipt as a shop's app shows it, twice as long as it is wide or more) is
 * limited by its narrow side, [MAX_NARROW_SIDE], and its pixels, [MAX_PIXELS], instead: its code
 * keeps its size however long the receipt is, where a 2048-pixel side would have read a
 * 1080x6000 screenshot at a quarter, its code too small. A PDF page is drawn within the same
 * pixel budget.
 */
internal object QrBitmaps {
    /** A photo's longest side: large enough for a receipt's code in a photo of the receipt. */
    const val MAX_SIDE = 2048

    /**
     * A long picture's narrow side: a phone screenshot up to 1080 pixels wide is read whole, a
     * 1440-wide one at half (its code still hundreds of pixels wide), as a photo would be.
     */
    const val MAX_NARROW_SIDE = 1280

    /** About 8 megapixels: 32 MB as ARGB_8888, the reader's format. */
    const val MAX_PIXELS = 8L * 1024 * 1024

    /** A picture this many times as long as it is wide, or more, is a long one. */
    const val LONG_ASPECT = 2

    /**
     * Pixels per PDF point (1/72 inch): 288 dpi, four pixels a module or more for a receipt's code
     * printed 2 cm wide. A whole A4 page at this scale fits [MAX_PIXELS].
     */
    const val PDF_SCALE = 4.0

    /** An e-receipt's code is on its first page, an invoice's on its last: these come first. */
    const val FIRST_PAGES = 2

    /**
     * The most pages of a PDF read, one at a time: the first, the last, then those in between in
     * order. A receipt is a page or a few; a longer document's later middle pages are not read.
     */
    const val MAX_PAGES = 8

    /** The power-of-two `inSampleSize` that brings a picture within its limit. */
    fun sampleSize(width: Int, height: Int): Int {
        val narrow = minOf(width, height)
        val long = maxOf(width, height).toLong() >= LONG_ASPECT.toLong() * narrow
        var sample = 1
        while (
            if (long) {
                narrow / sample > MAX_NARROW_SIDE ||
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

    /**
     * The pages of a [count]-page PDF that are read, in order: [FIRST_PAGES], the last, then the
     * pages between them, [MAX_PAGES] in all.
     */
    fun pagesToRead(count: Int): List<Int> {
        if (count <= 0) return emptyList()
        val pages = buildList {
            addAll(0 until minOf(count, FIRST_PAGES))
            add(count - 1)
            addAll(FIRST_PAGES until count - 1)
        }
        return pages.distinct().take(MAX_PAGES)
    }

    data class PixelSize(val width: Int, val height: Int)
}
