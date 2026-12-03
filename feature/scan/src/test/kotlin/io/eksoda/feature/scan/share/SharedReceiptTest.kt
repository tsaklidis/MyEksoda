package io.eksoda.feature.scan.share

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith

/** Which shares are read, as what, and by which reader. */
@RunWith(AndroidJUnit4::class)
class SharedReceiptTest {
    private val shared = Uri.parse("content://shop.app.files/receipts/42")

    /** The types the file's provider was asked for. */
    private val asked = mutableListOf<Uri>()

    private fun file(uri: Uri?, type: String?, providerType: String? = null) =
        SharedReceipt.file(uri, type, OWN_PACKAGE) {
            asked += it
            providerType
        }

    private fun share(type: String?, text: String? = null, stream: Uri? = null) =
        SharedReceipt.fromShare(type, text, listOfNotNull(stream), OWN_PACKAGE) { null }

    @Test
    fun `a picture or a PDF from another app's provider is read`() {
        for (type in listOf("application/pdf", "image/png", "image/jpeg", "image/*", "Image/PNG")) {
            assertThat(file(shared, type), name = type)
                .isEqualTo(SharedReceipt.File(shared, type.lowercase()))
        }
    }

    @Test
    fun `other files, or none, are not`() {
        assertThat(file(shared, "text/html")).isNull()
        assertThat(file(shared, "application/zip")).isNull()
        assertThat(file(shared, null)).isNull()
        assertThat(file(null, "application/pdf")).isNull()
    }

    @Test
    fun `the provider's type comes before the sender's`() {
        assertThat(file(shared, "image/*", providerType = "application/pdf"))
            .isEqualTo(SharedReceipt.File(shared, "application/pdf"))
        // A provider that answers with something unreadable leaves the sender's type.
        assertThat(file(shared, "image/png", providerType = "application/octet-stream"))
            .isEqualTo(SharedReceipt.File(shared, "image/png"))
        assertThat(file(shared, "application/octet-stream", providerType = "image/jpeg"))
            .isEqualTo(SharedReceipt.File(shared, "image/jpeg"))
    }

    @Test
    fun `a path, or a link into Eksoda's own providers, is never read`() {
        val own = listOf(
            "file:///data/data/io.eksoda/databases/eksoda.db",
            "content://$OWN_PACKAGE/files/key",
            "content://$OWN_PACKAGE.androidx-startup/x",
            // The system drops the user in front and opens Eksoda's own provider.
            "content://0@$OWN_PACKAGE.androidx-startup/x",
            "content://10@$OWN_PACKAGE/files/key",
            "content:///no-authority",
            "content://0@/no-authority",
        )
        for (uri in own) {
            assertThat(file(Uri.parse(uri), "application/pdf"), name = uri).isNull()
        }
        // Its provider is not even asked for the type.
        assertThat(asked).isEqualTo(emptyList())
        // A provider whose name only starts the same way is another app's.
        val other = Uri.parse("content://${OWN_PACKAGE}fan.files/r")
        assertThat(file(other, "image/png")).isEqualTo(SharedReceipt.File(other, "image/png"))
        assertThat(asked).containsExactly(other)
    }

    @Test
    fun `shared text is read as text, a file as a file, anything else is answered`() {
        assertThat(share("text/plain", text = "look https://r.example.gr/v/1"))
            .isEqualTo(SharedReceipt.Text("look https://r.example.gr/v/1"))
        assertThat(share("application/pdf", stream = shared))
            .isEqualTo(SharedReceipt.Files(listOf(SharedReceipt.File(shared, "application/pdf"))))
        assertThat(
            SharedReceipt.fromShare(
                type = "text/plain",
                text = null,
                streams = listOf(shared),
                ownPackage = OWN_PACKAGE,
                providerType = { "image/png" },
            ),
        ).isEqualTo(SharedReceipt.Files(listOf(SharedReceipt.File(shared, "image/png"))))
        assertThat(share("text/plain")).isEqualTo(SharedReceipt.Unreadable)
        assertThat(share("application/pdf")).isEqualTo(SharedReceipt.Unreadable)
        assertThat(share("image/png", stream = Uri.parse("file:///sdcard/r.png")))
            .isEqualTo(SharedReceipt.Unreadable)
        assertThat(share(null, stream = shared)).isEqualTo(SharedReceipt.Unreadable)
    }

    @Test
    fun `a link in shared text comes before a file shared beside it`() {
        // A picture beside the text, as its provider reports it.
        fun withPicture(type: String, text: String) =
            SharedReceipt.fromShare(type, text, listOf(shared), OWN_PACKAGE) { "image/png" }
        val picture = SharedReceipt.Files(listOf(SharedReceipt.File(shared, "image/png")))
        val link = "look https://r.example.gr/v/1"
        assertThat(withPicture("text/plain", link)).isEqualTo(SharedReceipt.Text(link))
        // Text without a link leaves the file to be read for its code.
        assertThat(withPicture("text/plain", "my receipt")).isEqualTo(picture)
        // With no file either, the text is answered (no receipt link).
        assertThat(share("text/plain", text = "my receipt"))
            .isEqualTo(SharedReceipt.Text("my receipt"))
        // Text beside a picture's type is only the sender's caption: the picture is read.
        assertThat(withPicture("image/png", link)).isEqualTo(picture)
    }

    @Test
    fun `multiple streams are filtered for readable files in order`() {
        val uri1 = Uri.parse("content://shop.app.files/1.png")
        val uri2 = Uri.parse("content://shop.app.files/2.pdf")
        val invalid = Uri.parse("file:///sdcard/3.pdf")
        val result = SharedReceipt.fromShare(
            type = "image/*",
            text = null,
            streams = listOf(invalid, uri1, uri2),
            ownPackage = OWN_PACKAGE,
            providerType = { if (it == uri2) "application/pdf" else "image/png" },
        )
        assertThat(result).isEqualTo(
            SharedReceipt.Files(
                listOf(
                    SharedReceipt.File(uri1, "image/png"),
                    SharedReceipt.File(uri2, "application/pdf"),
                ),
            ),
        )
    }

    @Test
    fun `a PDF goes to the PDF reader, a picture to the photo reader`() = runTest {
        val decoder = SharedFileDecoder(
            pictures = { "picture:$it" },
            pdfs = { "pdf:$it" },
        )
        assertThat(decoder.decode(SharedReceipt.File(shared, SharedReceipt.PDF)))
            .isEqualTo("pdf:$shared")
        assertThat(decoder.decode(SharedReceipt.File(shared, "image/webp")))
            .isEqualTo("picture:$shared")
    }

    @Test
    fun `a file its type misnames is read by the other reader`() = runTest {
        val calls = mutableListOf<String>()
        // A PDF shared as a picture: the photo reader cannot decode it.
        val pdfAsPicture = SharedFileDecoder(
            pictures = {
                calls += "picture"
                null
            },
            pdfs = {
                calls += "pdf"
                LINK
            },
        )
        assertThat(pdfAsPicture.decode(SharedReceipt.File(shared, "image/png"))).isEqualTo(LINK)
        assertThat(calls).containsExactly("picture", "pdf")
        // A picture shared as a PDF: the renderer throws on it.
        val pictureAsPdf = SharedFileDecoder(
            pictures = { LINK },
            pdfs = { throw java.io.IOException("not a PDF") },
        )
        assertThat(pictureAsPdf.decode(SharedReceipt.File(shared, SharedReceipt.PDF)))
            .isEqualTo(LINK)
        // Neither finds a code: no code.
        val neither = SharedFileDecoder(pictures = { null }, pdfs = { error("unreadable") })
        assertThat(neither.decode(SharedReceipt.File(shared, SharedReceipt.PDF))).isNull()
    }

    @Test
    fun `a link found by the first reader is not read again`() = runTest {
        val calls = mutableListOf<String>()
        val decoder = SharedFileDecoder(
            pictures = {
                calls += "picture"
                LINK
            },
            pdfs = {
                calls += "pdf"
                OTHER_LINK
            },
        )
        assertThat(decoder.decode(SharedReceipt.File(shared, "image/png"))).isEqualTo(LINK)
        assertThat(calls).containsExactly("picture")
    }

    @Test
    fun `a link from the other reader wins over another code from the first`() = runTest {
        // A PDF shared as a picture: the photo reader sees only the shop's loyalty code.
        val calls = mutableListOf<String>()
        val decoder = SharedFileDecoder(
            pictures = {
                calls += "picture"
                "LIDLPLUS:1"
            },
            pdfs = {
                calls += "pdf"
                LINK
            },
        )
        assertThat(decoder.decode(SharedReceipt.File(shared, "image/png"))).isEqualTo(LINK)
        assertThat(calls).containsExactly("picture", "pdf")
        // With no link from either, the first reader's code is kept: it is not a receipt.
        val noLink = SharedFileDecoder(pictures = { "LIDLPLUS:1" }, pdfs = { "WIFI:S:shop;;" })
        assertThat(noLink.decode(SharedReceipt.File(shared, "image/png"))).isEqualTo("LIDLPLUS:1")
        val laterCode = SharedFileDecoder(pictures = { null }, pdfs = { "LIDLPLUS:1" })
        assertThat(
            laterCode.decode(SharedReceipt.File(shared, "image/png")),
        ).isEqualTo("LIDLPLUS:1")
    }

    private companion object {
        const val OWN_PACKAGE = "io.eksoda"
        const val LINK = "https://receipts.example.gr/v/1"
        const val OTHER_LINK = "https://receipts.example.gr/v/2"
    }
}
