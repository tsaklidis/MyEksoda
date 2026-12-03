package io.eksoda.feature.scan.share

import io.eksoda.feature.scan.PdfQrReader
import io.eksoda.feature.scan.PhotoQrReader
import io.eksoda.feature.scan.ReceiptLinks
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/** Reads the receipt QR code in a shared picture or PDF: its text, or null. */
fun interface SharedFileQrReader {
    suspend fun decode(file: SharedReceipt.File): String?
}

/**
 * A PDF through [PdfQrReader], a picture through [PhotoQrReader] as the gallery's photos. A
 * file's type can be wrong (a PDF shared as a picture), so when the reader its type names finds
 * no receipt link (no code, another code, or a file it cannot read), the other one tries; a
 * link from either wins over another code ([ReceiptLinks.receiptCode]).
 */
class SharedFileDecoder @Inject constructor(
    private val pictures: PhotoQrReader,
    private val pdfs: PdfQrReader,
) : SharedFileQrReader {
    override suspend fun decode(file: SharedReceipt.File): String? {
        val pdf = file.mimeType == SharedReceipt.PDF
        return ReceiptLinks.receiptCode(listOf(pdf, !pdf)) { asPdf -> read(file, asPdf) }
    }

    private suspend fun read(file: SharedReceipt.File, asPdf: Boolean): String? = try {
        if (asPdf) pdfs.decode(file.uri) else pictures.decode(file.uri)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
