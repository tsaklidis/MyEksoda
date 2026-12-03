package io.eksoda.feature.scan

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import zxingcpp.BarcodeReader

/**
 * Reads every QR code in a picture or a PDF page with zxing-cpp's thorough options
 * ([QrReading.thoroughOptions]): a file is read once, so the slower options are worth it.
 * Shared by [QrImageDecoder] and [PdfQrDecoder]; each has its own, so no reader is used by two
 * threads at once.
 */
internal class BitmapQrReader(private val dispatcher: CoroutineDispatcher) {
    private val reader by lazy { BarcodeReader(QrReading.thoroughOptions()) }

    /** The text of every code in [bitmap], read on the dispatcher. The bitmap is recycled. */
    suspend fun texts(bitmap: Bitmap): List<String> = withContext(dispatcher) {
        try {
            reader.read(bitmap).mapNotNull { it.text }
        } finally {
            bitmap.recycle()
        }
    }
}
