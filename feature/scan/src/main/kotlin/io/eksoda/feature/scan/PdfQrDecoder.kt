package io.eksoda.feature.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import io.eksoda.core.data.di.DefaultDispatcher
import io.eksoda.core.data.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Reads the QR code in a PDF: the receipt's link if one of its codes is one
 * ([ReceiptLinks.receiptCode]), else the first code's text, or null.
 */
fun interface PdfQrReader {
    suspend fun decode(uri: Uri): String?
}

/**
 * Reads the receipt QR code in a PDF shared from another app (a shop's app shares its e-receipt
 * as a PDF) with Android's own PDF renderer and zxing-cpp, on the device. The pages
 * [QrBitmaps.pagesToRead] picks are drawn on white (a PDF's background is transparent, which the
 * reader would see as black) at a size from [QrBitmaps], and read in turn until one holds a
 * receipt link.
 *
 * The renderer needs a file it can seek in. A PDF a provider hands out as a pipe is not read (it
 * would have to be saved first), so it reads as a PDF without a code.
 */
class PdfQrDecoder @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
) : PdfQrReader {
    private val reader = BitmapQrReader(defaultDispatcher)

    override suspend fun decode(uri: Uri): String? = withContext(ioDispatcher) {
        context.contentResolver.openFileDescriptor(uri, "r")?.use {
            // statSize is -1 for anything that is not a regular file, such as a pipe.
            if (it.statSize >= 0) withContext(defaultDispatcher) { receiptCode(it) } else null
        }
    }

    /** Drawing a page is work for the processor: this runs on the default dispatcher. */
    private suspend fun receiptCode(descriptor: ParcelFileDescriptor): String? =
        PdfRenderer(descriptor).use { renderer ->
            var other: String? = null
            for (index in QrBitmaps.pagesToRead(renderer.pageCount)) {
                val texts = reader.texts(renderer.openPage(index).use(::draw))
                val code = ReceiptLinks.receiptCode(texts) ?: continue
                if (ReceiptLinks.isHttpsLink(code)) return@use code
                other = other ?: code
            }
            other
        }

    private fun draw(page: PdfRenderer.Page): Bitmap {
        val size = QrBitmaps.pageSize(page.width, page.height)
        val bitmap = createBitmap(size.width, size.height)
        bitmap.eraseColor(Color.WHITE)
        val scale = Matrix().apply {
            setScale(size.width / page.width.toFloat(), size.height / page.height.toFloat())
        }
        page.render(bitmap, null, scale, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }
}
