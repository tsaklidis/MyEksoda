package io.eksoda.feature.scan.share

import android.content.ContentResolver
import android.net.Uri
import io.eksoda.feature.scan.ReceiptLinks

/** Something another app shared with Eksoda. Kept in memory only, never logged. */
sealed interface SharedReceipt {
    /** Text that may hold a receipt link (Google Lens, the camera, a browser). */
    data class Text(val text: String) : SharedReceipt

    /**
     * A picture or a PDF of a receipt (a shop's app shares its e-receipt as a file), read for its
     * QR code. [uri] stays readable while the app holds the share's grant. Shared only within
     * [Files], one file or more.
     */
    data class File(val uri: Uri, val mimeType: String)

    /** Pictures or PDFs shared with Eksoda, read in order for their QR code. */
    data class Files(val files: List<File>) : SharedReceipt

    /**
     * A share Eksoda does not read: no text, no file, or a file it does not take. The user is
     * told it holds no receipt link, rather than the app opening with no answer.
     */
    data object Unreadable : SharedReceipt

    companion object {
        const val PDF = "application/pdf"
        const val TEXT = "text/plain"

        /**
         * What a share (`ACTION_SEND` or `ACTION_SEND_MULTIPLE`) holds: [text] when its [type] is
         * text and it holds a link, else the files in [streams] ([files]), else the text without
         * a link (answered "no receipt link"), else [Unreadable]. A file shared beside a link (a
         * preview) does not hide the link.
         */
        fun fromShare(
            type: String?,
            text: String?,
            streams: List<Uri>,
            ownPackage: String,
            providerType: (Uri) -> String?,
        ): SharedReceipt {
            val sharedText = text?.takeIf { type == TEXT }
            if (sharedText != null && ReceiptLinks.extract(sharedText) != null) {
                return Text(sharedText)
            }
            val validFiles = files(streams, type, ownPackage, providerType)
            if (validFiles.isNotEmpty()) return Files(validFiles)
            return sharedText?.let(::Text) ?: Unreadable
        }

        /** Shared pictures or PDFs from another app's content provider. */
        fun files(
            uris: List<Uri>,
            type: String?,
            ownPackage: String,
            providerType: (Uri) -> String?,
        ): List<File> = uris.mapNotNull { file(it, type, ownPackage, providerType) }

        /**
         * A shared picture or PDF, or null for anything else. Only another app's file through its
         * content provider: a `file://` path, or a link into one of Eksoda's own providers
         * ([ownPackage]; also with a user in front, `0@io.eksoda…`, which the system strips),
         * could make the app read its own private files. The type the file's provider reports
         * ([providerType], asked only once the link passes) comes before the sender's [type],
         * which is only a claim.
         */
        fun file(
            uri: Uri?,
            type: String?,
            ownPackage: String,
            providerType: (Uri) -> String?,
        ): File? {
            if (uri == null || uri.scheme != ContentResolver.SCHEME_CONTENT) return null
            val authority = uri.authority?.substringAfterLast('@')
            if (authority.isNullOrEmpty()) return null
            if (authority == ownPackage || authority.startsWith("$ownPackage.")) return null
            val readable = listOfNotNull(providerType(uri), type)
                .map(String::lowercase)
                .firstOrNull { it == PDF || it.startsWith("image/") }
                ?: return null
            return File(uri, readable)
        }
    }
}
