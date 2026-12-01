package io.eksoda.feature.scan.share

import android.content.ContentResolver
import android.net.Uri

/** Something another app shared with Eksoda. Kept in memory only, never logged. */
sealed interface SharedReceipt {
    /** Text that may hold a receipt link (Google Lens, the camera, a browser). */
    data class Text(val text: String) : SharedReceipt

    /**
     * A picture or a PDF of a receipt (a shop's app shares its e-receipt as a file), read for its
     * QR code. [uri] stays readable while the app holds the share's grant.
     */
    data class File(val uri: Uri, val mimeType: String) : SharedReceipt

    /**
     * A share Eksoda does not read: no text, no file, or a file it does not take. The user is
     * told it holds no receipt link, rather than the app opening with no answer.
     */
    data object Unreadable : SharedReceipt

    companion object {
        const val PDF = "application/pdf"
        const val TEXT = "text/plain"

        /**
         * What a share (`ACTION_SEND`) holds: [text] when its [type] is text, else the file in
         * [stream] ([file]), else [Unreadable].
         */
        fun fromShare(
            type: String?,
            text: String?,
            stream: Uri?,
            ownPackage: String,
            providerType: (Uri) -> String?,
        ): SharedReceipt {
            val sharedFile = file(stream, type, ownPackage, providerType)
            if (sharedFile != null) return sharedFile
            if (type == TEXT && text != null) return Text(text)
            return Unreadable
        }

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
