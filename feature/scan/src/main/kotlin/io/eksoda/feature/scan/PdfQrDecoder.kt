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
 * reader would see as black) at a size from [QrBitmaps], one at a time, and read in turn until
 * one holds a receipt link ([ReceiptLinks.receiptCode]).
 *
 * Whether the descriptor can be read is the renderer's to tell: a provider may not report a
 * file's size, which says nothing about whether it can seek in it. A descriptor it cannot seek
 * in (a pipe) or a file that is no PDF makes it throw, and the caller treats the file as one
 * this reader cannot read ([io.eksoda.feature.scan.share.SharedFileDecoder] then tries it as a
 * picture).
 */
class PdfQrDecoder @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
) : PdfQrReader {
    private val reader = BitmapQrReader(defaultDispatcher)

    override suspend fun decode(uri: Uri): String? = withContext(ioDispatcher) {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { decode(it) }
    }

    /**
     * The code in the PDF behind [descriptor]. Drawing a page is work for the processor: this
     * runs on the default dispatcher.
     */
    internal suspend fun decode(descriptor: ParcelFileDescriptor): String? =
        withContext(defaultDispatcher) {
            PdfRenderer(descriptor).use { renderer ->
                ReceiptLinks.receiptCode(QrBitmaps.pagesToRead(renderer.pageCount)) { index ->
                    ReceiptLinks.receiptCode(reader.texts(renderer.openPage(index).use(::draw)))
                }
            }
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
