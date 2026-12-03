package io.eksoda.feature.scan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.eksoda.feature.scan.share.SharedFileDecoder
import io.eksoda.feature.scan.share.SharedReceipt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.concurrent.thread

/**
 * Receipts shared as files (a shop's app shares its e-receipt as a PDF or a long picture),
 * through the real PDF renderer and zxing-cpp, which run on a device only. Each code is a
 * made-up link of a real link's length, printed at a receipt's size: 2 cm wide.
 */
@RunWith(AndroidJUnit4::class)
class SharedFileReadingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val pdfs = PdfQrDecoder(context, Dispatchers.IO, Dispatchers.Default)
    private val pictures = QrImageDecoder(context, Dispatchers.IO, Dispatchers.Default)
    private val files = mutableListOf<File>()

    @After
    fun deleteFiles() {
        files.forEach(File::delete)
    }

    @Test
    fun anA4InvoiceWithItsCodeAtTheBottomIsRead() = runBlocking {
        val pdf = pdf(Page(595, 842, codeAt = 0.8f))
        assertThat(pdfs.decode(pdf)).isEqualTo(QrSamples.LONG_LINK)
    }

    @Test
    fun aLongReceiptRollIsRead() = runBlocking {
        // 80 mm wide, 1.5 m long: drawn at about two pixels a point, the code still reads.
        val pdf = pdf(Page(227, 4250, codeAt = 0.95f))
        assertThat(pdfs.decode(pdf)).isEqualTo(QrSamples.LONG_LINK)
    }

    @Test
    fun theCodeOnALaterPageIsRead() = runBlocking {
        val pdf = pdf(Page(595, 842, codeAt = null), Page(595, 842, codeAt = 0.1f))
        assertThat(pdfs.decode(pdf)).isEqualTo(QrSamples.LONG_LINK)
    }

    @Test
    fun theCodeOnAMiddlePageIsRead() = runBlocking {
        // Page 3 of 5: after the first two and the last, the pages between them are read.
        val blank = Page(595, 842, codeAt = null)
        val pdf = pdf(blank, blank, Page(595, 842, codeAt = 0.5f), blank, blank)
        assertThat(pdfs.decode(pdf)).isEqualTo(QrSamples.LONG_LINK)
    }

    @Test
    fun aPdfThroughAPipeIsLeftToTheOtherReader() = runBlocking {
        // A descriptor the renderer cannot seek in: it says so, and the share falls back to the
        // photo reader rather than ending without an answer.
        val source = pdf(Page(595, 842, codeAt = 0.5f))
        val (read, write) = ParcelFileDescriptor.createPipe()
        val writer = thread {
            // The reader may close its end first: a broken pipe here is expected.
            runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    context.contentResolver.openInputStream(source)!!.use { it.copyTo(out) }
                }
            }
        }
        assertFailure { read.use { pdfs.decode(it) } }
        writer.join()
    }

    @Test
    fun aPdfWithNoCodeReadsAsNothing() = runBlocking {
        assertThat(pdfs.decode(pdf(Page(595, 842, codeAt = null)))).isNull()
    }

    @Test
    fun aShopsOtherCodeOnTheFirstPageIsPassedOver() = runBlocking {
        val pdf = pdf(
            Page(595, 842, codeAt = 0.5f, code = LOYALTY),
            Page(595, 842, codeAt = 0.5f),
        )
        assertThat(pdfs.decode(pdf)).isEqualTo(QrSamples.LONG_LINK)
    }

    @Test
    fun aPdfWithOnlyAnotherCodeGivesThatCode() = runBlocking {
        // Told apart from a PDF with no code: the user hears the code is not a receipt.
        val pdf = pdf(Page(595, 842, codeAt = 0.5f, code = LOYALTY))
        assertThat(pdfs.decode(pdf)).isEqualTo(LOYALTY)
    }

    @Test
    fun aLongScreenshotOfAReceiptIsRead() = runBlocking {
        // A receipt as a shop's app shows it, 1080 pixels wide and 6000 long, its code 300 wide,
        // with the shop's loyalty code above it.
        val file = screenshot(LOYALTY to 300f, QrSamples.LONG_LINK to 5500f)
        assertThat(pictures.decode(Uri.fromFile(file))).isEqualTo(QrSamples.LONG_LINK)
    }

    @Test
    fun aPictureSharedAsAPdfIsStillRead() = runBlocking {
        val decoder = SharedFileDecoder(pictures, pdfs)
        val file = screenshot(QrSamples.LONG_LINK to 5500f)
        val misnamed = SharedReceipt.File(Uri.fromFile(file), SharedReceipt.PDF)
        assertThat(decoder.decode(misnamed)).isEqualTo(QrSamples.LONG_LINK)
    }

    /** A 1080x6000 screenshot with each code 300 pixels wide, at its top. */
    private fun screenshot(vararg codes: Pair<String, Float>): File {
        val screenshot = Bitmap.createBitmap(1080, 6000, Bitmap.Config.ARGB_8888)
        screenshot.eraseColor(Color.WHITE)
        for ((text, top) in codes) {
            drawCode(Canvas(screenshot), text, left = 390f, top = top, side = 300f)
        }
        val file = newFile("screenshot.png")
        file.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screenshot.recycle()
        return file
    }

    /**
     * A page of [width] by [height] points, its [code] centered across at [codeAt] of its height.
     */
    private class Page(
        val width: Int,
        val height: Int,
        val codeAt: Float?,
        val code: String = QrSamples.LONG_LINK,
    )

    /**
     * Pages with lines of print and a code, drawn on nothing: a PDF's background is transparent,
     * as the shops' PDFs are, so the decoder must put the page on white itself.
     */
    private fun pdf(vararg pages: Page): Uri {
        val document = PdfDocument()
        pages.forEachIndexed { index, spec ->
            val info = PdfDocument.PageInfo.Builder(spec.width, spec.height, index + 1).create()
            val page = document.startPage(info)
            val top = spec.codeAt?.let { spec.height * it - CODE_POINTS / 2 }
            val ink = Paint().apply { color = Color.BLACK }
            var line = 20f
            while (line < spec.height - 20f) {
                // A receipt leaves room around its code; that room stays transparent here.
                val clear = top != null && line in (top - QUIET)..(top + CODE_POINTS + QUIET)
                if (!clear) page.canvas.drawRect(15f, line, spec.width * 0.7f, line + 4f, ink)
                line += 12f
            }
            if (top != null) {
                drawCode(page.canvas, spec.code, (spec.width - CODE_POINTS) / 2, top, CODE_POINTS)
            }
            document.finishPage(page)
        }
        val file = newFile("receipt.pdf")
        file.outputStream().use(document::writeTo)
        document.close()
        return Uri.fromFile(file)
    }

    /** The code of [text], its dark modules only, [side] wide. */
    private fun drawCode(canvas: Canvas, text: String, left: Float, top: Float, side: Float) {
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            0,
            0,
            mapOf(EncodeHintType.MARGIN to 0),
        )
        val module = side / matrix.width
        val ink = Paint().apply { color = Color.BLACK }
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (!matrix[x, y]) continue
                val l = left + x * module
                val t = top + y * module
                canvas.drawRect(l, t, l + module, t + module, ink)
            }
        }
    }

    private fun newFile(name: String) = File(context.cacheDir, name).also { files += it }

    private companion object {
        /** 2 cm. */
        const val CODE_POINTS = 57f

        /** The room left around the code: 8 modules. */
        const val QUIET = 8f

        /** A shop's own code printed on its receipts: not a receipt link. */
        const val LOYALTY = "LIDLPLUS:4012345678901"
    }
}
