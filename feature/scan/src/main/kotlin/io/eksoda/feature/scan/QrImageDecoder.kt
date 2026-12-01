package io.eksoda.feature.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import io.eksoda.core.data.di.DefaultDispatcher
import io.eksoda.core.data.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Reads the QR code in a photo the user picked: the receipt's link if one of its codes is one
 * ([ReceiptLinks.receiptCode]), else the first code's text, or null.
 */
fun interface PhotoQrReader {
    suspend fun decode(uri: Uri): String?
}

/**
 * Reads a receipt QR code from a gallery photo or a picture shared from another app with
 * zxing-cpp, on the device. A large picture is scaled down while decoding ([QrBitmaps]), so it
 * does not exhaust memory.
 */
class QrImageDecoder @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @DefaultDispatcher defaultDispatcher: CoroutineDispatcher,
) : PhotoQrReader {
    private val reader = BitmapQrReader(defaultDispatcher)

    override suspend fun decode(uri: Uri): String? {
        val bitmap = withContext(ioDispatcher) { load(uri) } ?: return null
        return ReceiptLinks.receiptCode(reader.texts(bitmap))
    }

    private fun load(uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = QrBitmaps.sampleSize(bounds.outWidth, bounds.outHeight)
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }
}
